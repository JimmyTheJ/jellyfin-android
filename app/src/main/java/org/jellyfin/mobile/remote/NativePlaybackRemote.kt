package org.jellyfin.mobile.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.MediaType
import timber.log.Timber

/** A native player's command socket, registered independently of the web player's session. */
class NativePlaybackRemote(private val api: ApiClient, private val http: OkHttpClient) {
    suspend fun listen(onMessage: suspend (JsonObject) -> Unit) {
        while (true) {
            try {
                withContext(Dispatchers.IO) {
                    api.sessionApi.postCapabilities(
                        playableMediaTypes = listOf(MediaType.VIDEO),
                        supportedCommands = listOf(
                            GeneralCommandType.SET_VOLUME, GeneralCommandType.MUTE, GeneralCommandType.UNMUTE,
                            GeneralCommandType.TOGGLE_MUTE, GeneralCommandType.VOLUME_UP, GeneralCommandType.VOLUME_DOWN,
                            GeneralCommandType.SET_AUDIO_STREAM_INDEX, GeneralCommandType.SET_SUBTITLE_STREAM_INDEX,
                        ),
                        supportsMediaControl = true,
                    )
                }
                messages().collect { message ->
                    try {
                        onMessage(message)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Unable to apply native playback command")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Native remote connection interrupted")
            }
            delay(2_000)
        }
    }

    private fun messages() = callbackFlow {
        val url = requireNotNull(api.baseUrl).trimEnd('/') + "/socket"
        val authorization = AuthorizationHeaderBuilder.buildHeader(
            clientName = api.clientInfo.name, clientVersion = api.clientInfo.version,
            deviceId = api.deviceInfo.id, deviceName = api.deviceInfo.name, accessToken = api.accessToken,
        )
        val request = Request.Builder().url(url).header("Authorization", authorization).build()
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { ApiSerializer.json.parseToJsonElement(text).jsonObject }
                    .onSuccess { trySend(it) }
                    .onFailure { Timber.w(it, "Invalid remote command") }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                close(t)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                close()
            }
        })
        val keepAlive = launch {
            while (true) {
                delay(15_000)
                socket.send("""{"MessageType":"KeepAlive"}""")
            }
        }
        awaitClose {
            keepAlive.cancel()
            socket.cancel()
        }
    }
}
