package org.jellyfin.mobile.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.get
import org.jellyfin.sdk.api.client.extensions.post
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.userViewsApi
import org.jellyfin.sdk.api.client.util.ApiSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jellyfin.sdk.model.api.PlayCommand
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.GeneralCommand
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.jellyfin.sdk.model.api.SessionInfoDto
import timber.log.Timber
import java.util.UUID

/** Controls a single server session using the signed-in user's own credentials. */
class RemoteSessionController(
    private val apiClientController: ApiClientController,
    private val preferences: AppPreferences,
) {
    data class State(
        val sessions: List<SessionInfoDto> = emptyList(),
        val selectedId: String? = null,
        val audioModes: Map<String, String> = emptyMap(),
        val connected: Boolean = false,
        val loading: Boolean = true,
        val error: Boolean = false,
    ) {
        val target: SessionInfoDto? get() = sessions.find { it.id == selectedId }
    }

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val mutex = Mutex()
    private var client: ApiClient? = null
    private var account: Pair<Long, Long>? = null

    private suspend fun getClient(): ApiClient {
        val server = preferences.currentServerId ?: error("No server selected")
        val user = preferences.currentUserId ?: error("No user selected")
        val key = server to user
        if (account != key || client == null) {
            val newClient = withContext(Dispatchers.IO) { apiClientController.getApiClient(server, user) }
            client = newClient
            account = key
            mutableState.value = State()
        }
        return requireNotNull(client)
    }

    suspend fun refresh() = mutex.withLock {
        try {
            val api = getClient()
            val user = apiClientController.loadSavedUser() ?: error("No user selected")
            val response = api.get<List<JsonObject>>(
                pathTemplate = "/Sessions", queryParameters = mapOf("controllableByUserId" to user.userId),
            ).content
            val sessions = response.map { ApiSerializer.json.decodeFromJsonElement(SessionInfoDto.serializer(), it) }
                .filter { it.supportsRemoteControl && it.isActive && it.deviceId != api.deviceInfo.id && it.id != null }
                .sortedWith(compareByDescending<SessionInfoDto> { it.nowPlayingItem != null }.thenBy { it.deviceName })
            val modes = response.mapNotNull { session ->
                val id = session["Id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val mode = (session["PlayState"] as? JsonObject)?.get("AudioNormalizationMode")?.jsonPrimitive?.contentOrNull
                mode?.let { id to it }
            }.toMap()
            mutableState.value = mutableState.value.copy(sessions = sessions, audioModes = modes, connected = true, loading = false, error = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Unable to refresh remote sessions")
            mutableState.value = mutableState.value.copy(connected = false, loading = false, error = true)
        }
    }

    fun select(sessionId: String?) {
        mutableState.value = mutableState.value.copy(selectedId = sessionId)
    }

    suspend fun playback(command: PlaystateCommand, ticks: Long? = null) = send { api, id ->
        api.sessionApi.sendPlaystateCommand(id, command, seekPositionTicks = ticks)
    }

    suspend fun general(command: GeneralCommandType, arguments: Map<String, String> = emptyMap()) = send { api, id ->
        api.sessionApi.sendFullGeneralCommand(id, GeneralCommand(name = command, controllingUserId = UUID(0, 0), arguments = arguments))
    }

    suspend fun play(items: List<UUID>, command: PlayCommand = PlayCommand.PLAY_NOW, startIndex: Int? = null) = send { api, id ->
        api.sessionApi.play(sessionId = id, playCommand = command, itemIds = items, startIndex = startIndex)
    }

    suspend fun audioNormalization(mode: String) = send { api, id ->
        api.post<Unit>(pathTemplate = "/Sessions/{sessionId}/Command", pathParameters = mapOf("sessionId" to id), requestBody = buildJsonObject {
            put("Name", "SetAudioNormalizationMode")
            put("Arguments", buildJsonObject { put("Mode", mode) })
        })
    }

    suspend fun queueItems(ids: List<UUID>): List<BaseItemDto> {
        val api = client ?: return emptyList()
        val byId = ids.distinct().chunked(100).flatMap { api.itemsApi.getItems(ids = it).content.items }.associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    suspend fun browse(parent: UUID?, search: String, offset: Int): List<BaseItemDto> {
        val api = client ?: return emptyList()
        if (parent == null && search.isBlank()) return if (offset == 0) api.userViewsApi.getUserViews().content.items else emptyList()
        return api.itemsApi.getItems(
            parentId = parent.takeIf { search.isBlank() }, searchTerm = search.takeIf { it.isNotBlank() },
            recursive = search.isNotBlank(),
            includeItemTypes = if (search.isNotBlank()) listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.EPISODE, BaseItemKind.AUDIO, BaseItemKind.MUSIC_ALBUM) else null,
            sortBy = listOf(ItemSortBy.SORT_NAME), sortOrder = listOf(SortOrder.ASCENDING),
            startIndex = offset, limit = 50,
        ).content.items
    }

    private suspend fun send(action: suspend (ApiClient, String) -> Unit) {
        val requested = state.value.target?.id ?: return
        mutex.withLock {
            try {
                val api = getClient()
                if (!state.value.connected || state.value.target?.id != requested) return@withLock
                action(api, requested)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Remote command failed")
                mutableState.value = mutableState.value.copy(error = true)
            }
        }
    }

    fun imageUrl(item: BaseItemDto): String? = client?.let {
        org.jellyfin.mobile.sessionbrowser.LibraryPageElement.baseItem(it, item).image?.toString()
    }
}
