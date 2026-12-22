package org.jellyfin.mobile.remote

import android.os.SystemClock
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
    data class VolumeRequest(val percent: Int, val expiresAt: Long) {
        fun awaitingReport(reported: Int?, now: Long): Boolean =
            reported != null && reported != percent && now < expiresAt
    }

    data class State(
        val sessions: List<SessionInfoDto> = emptyList(),
        val selectedId: String? = null,
        val audioModes: Map<String, String> = emptyMap(),
        val needsLogin: Boolean = false,
        val connected: Boolean = false,
        val loading: Boolean = true,
        val error: Boolean = false,
        val volumeRequest: VolumeRequest? = null,
    ) {
        val target: SessionInfoDto? get() = sessions.find { it.id == selectedId }
        val reportedVolume: Int? get() = target?.takeIf { GeneralCommandType.SET_VOLUME in it.supportedCommands.orEmpty() }
            ?.playState?.volumeLevel?.coerceIn(0, 100)
        val volumeLevel: Int? get() = reportedVolume?.let { volumeRequest?.percent ?: it }
    }

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val mutex = Mutex()
    private var client: ApiClient? = null
    private var account: Pair<Long, Long>? = null
    private var generation = 0L
    var serviceRunning = false
        internal set
    val volumeStep: Int get() = preferences.remoteVolumeStep

    private suspend fun getClient(restoreSelection: Boolean = false): ApiClient {
        val server = preferences.currentServerId ?: error("No server selected")
        val user = preferences.currentUserId ?: error("No user selected")
        val key = server to user
        val currentGeneration = generation
        val entity = apiClientController.loadSavedUser()?.takeIf { it.id == user && it.serverId == server && it.accessToken != null }
            ?: error("No signed-in user")
        if (generation != currentGeneration || preferences.currentServerId != server || preferences.currentUserId != user) error("Account changed")
        if (account != key || client?.accessToken != entity.accessToken) {
            val newClient = withContext(Dispatchers.IO) { apiClientController.getApiClient(server, user) }
            if (generation != currentGeneration || preferences.currentServerId != server || preferences.currentUserId != user) error("Account changed")
            client = newClient
            account = key
            mutableState.value = State(selectedId = if (restoreSelection) preferences.preferredRemoteSession(server, user) else null)
        }
        return requireNotNull(client)
    }

    suspend fun refresh(restoreSelection: Boolean = true) = mutex.withLock {
        val currentGeneration = generation
        if (preferences.currentServerId == null || preferences.currentUserId == null) {
            mutableState.value = State(loading = false, needsLogin = true)
            return@withLock
        }
        try {
            val api = getClient(restoreSelection)
            val user = apiClientController.loadSavedUser()?.takeIf { it.id == account?.second && it.serverId == account?.first }
                ?: error("No user selected")
            val response = withContext(Dispatchers.IO) {
                api.get<List<JsonObject>>(
                    pathTemplate = "/Sessions", queryParameters = mapOf("controllableByUserId" to user.userId),
                ).content
            }
            if (generation != currentGeneration || account != (preferences.currentServerId to preferences.currentUserId)) return@withLock
            val sessions = response.map { ApiSerializer.json.decodeFromJsonElement(SessionInfoDto.serializer(), it) }
                .filter { it.supportsRemoteControl && it.isActive && !apiClientController.isLocalDevice(it.deviceId, user.userId) && it.id != null }
                .sortedWith(compareByDescending<SessionInfoDto> { it.nowPlayingItem != null }.thenBy { it.deviceName })
            val modes = response.mapNotNull { session ->
                val id = session["Id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val mode = (session["PlayState"] as? JsonObject)?.get("AudioNormalizationMode")?.jsonPrimitive?.contentOrNull
                mode?.let { id to it }
            }.toMap()
            val updated = mutableState.value.copy(sessions = sessions, audioModes = modes, connected = true, loading = false, error = false, needsLogin = false)
            // A successful command can precede the target's next playback report.
            // Keep the requested value briefly so repeated taps accumulate even
            // when the server still reports the old (or quantized) volume.
            mutableState.value = updated.copy(volumeRequest = updated.volumeRequest?.takeIf {
                it.awaitingReport(updated.reportedVolume, SystemClock.elapsedRealtime())
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Unable to refresh remote sessions")
            if (generation != currentGeneration) return@withLock
            val accountChanged = account != (preferences.currentServerId to preferences.currentUserId)
            mutableState.value = if (accountChanged) State(loading = false, error = true)
                else mutableState.value.copy(connected = false, loading = false, error = true, volumeRequest = null)
        }
    }

    fun select(sessionId: String?) {
        val key = account ?: return
        if (key != (preferences.currentServerId to preferences.currentUserId)) return
        if (sessionId != null && (!state.value.connected || state.value.sessions.none { it.id == sessionId })) return
        preferences.setPreferredRemoteSession(key.first, key.second, sessionId)
        if (state.value.selectedId != sessionId) {
            mutableState.value = mutableState.value.copy(selectedId = sessionId, volumeRequest = null)
        }
    }

    fun deactivate() {
        generation++
        mutableState.value = State()
        account = null
        client = null
    }

    suspend fun playback(command: PlaystateCommand, ticks: Long? = null) = send { api, id ->
        api.sessionApi.sendPlaystateCommand(id, command, seekPositionTicks = ticks)
    }

    suspend fun general(command: GeneralCommandType, arguments: Map<String, String> = emptyMap()) = send { api, id ->
        sendGeneralCommand(api, id, command, arguments)
    }

    suspend fun setVolume(percent: Int) = changeVolume { percent }

    suspend fun adjustVolume(direction: Int) {
        if (direction != -1 && direction != 1) return
        changeVolume { it + direction * volumeStep }
    }

    private suspend fun changeVolume(change: (Int) -> Int) = withTarget { api, id ->
        val current = state.value
        val volume = current.volumeLevel ?: return@withTarget
        val percent = change(volume).coerceIn(0, 100)
        val request = VolumeRequest(percent, SystemClock.elapsedRealtime() + VOLUME_REPORT_TIMEOUT_MS)
        mutableState.value = current.copy(volumeRequest = request)
        var sent = false
        try {
            withContext(Dispatchers.IO) {
                sendGeneralCommand(api, id, GeneralCommandType.SET_VOLUME, mapOf("Volume" to percent.toString()))
            }
            sent = true
        } finally {
            val latest = state.value
            if (latest.selectedId == id && latest.volumeRequest == request) {
                mutableState.value = latest.copy(volumeRequest = if (sent) {
                    request.copy(expiresAt = SystemClock.elapsedRealtime() + VOLUME_REPORT_TIMEOUT_MS)
                } else null)
            }
        }
    }

    private suspend fun sendGeneralCommand(api: ApiClient, id: String, command: GeneralCommandType, arguments: Map<String, String>) {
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
        val byId = withContext(Dispatchers.IO) {
            ids.distinct().chunked(100).flatMap { api.itemsApi.getItems(ids = it).content.items }.associateBy { it.id }
        }
        return ids.mapNotNull(byId::get)
    }

    suspend fun browse(parent: UUID?, search: String, offset: Int): List<BaseItemDto> {
        val api = client ?: return emptyList()
        return withContext(Dispatchers.IO) {
            if (parent == null && search.isBlank()) return@withContext if (offset == 0) api.userViewsApi.getUserViews().content.items else emptyList()
            api.itemsApi.getItems(
                parentId = parent.takeIf { search.isBlank() },
                searchTerm = search.takeIf { it.isNotBlank() },
                recursive = search.isNotBlank(),
                includeItemTypes = if (search.isNotBlank()) listOf(
                    BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.EPISODE,
                    BaseItemKind.AUDIO, BaseItemKind.MUSIC_ALBUM,
                ) else null,
                sortBy = listOf(ItemSortBy.SORT_NAME),
                sortOrder = listOf(SortOrder.ASCENDING),
                startIndex = offset,
                limit = 50,
            ).content.items
        }
    }

    private suspend fun send(action: suspend (ApiClient, String) -> Unit) = withTarget { api, id ->
        withContext(Dispatchers.IO) { action(api, id) }
    }

    private suspend fun withTarget(action: suspend (ApiClient, String) -> Unit) {
        val requested = state.value.target?.id ?: return
        val currentGeneration = generation
        mutex.withLock {
            try {
                val api = getClient()
                if (generation != currentGeneration || !state.value.connected || state.value.target?.id != requested) return@withLock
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

    private companion object {
        const val VOLUME_REPORT_TIMEOUT_MS = 6_000L
    }
}
