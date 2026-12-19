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
            val sessions = api.sessionApi.getSessions(controllableByUserId = user.userId).content
                .filter { it.supportsRemoteControl && it.isActive && it.deviceId != api.deviceInfo.id && it.id != null }
                .sortedWith(compareByDescending<SessionInfoDto> { it.nowPlayingItem != null }.thenBy { it.deviceName })
            mutableState.value = mutableState.value.copy(sessions = sessions, connected = true, loading = false, error = false)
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
