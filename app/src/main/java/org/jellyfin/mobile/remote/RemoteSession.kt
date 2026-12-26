package org.jellyfin.mobile.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.QueueItem

/** Only the session fields used by the remote. Other session data varies by server and player. */
data class RemoteSession(
    val id: String,
    val deviceName: String?,
    val client: String?,
    val playState: RemotePlayState?,
    val nowPlayingItem: BaseItemDto?,
    val supportedCommands: List<GeneralCommandType>,
    val nowPlayingQueue: List<QueueItem>,
    val playlistItemId: String?,
)

data class RemotePlayState(
    val positionTicks: Long?,
    val canSeek: Boolean,
    val isPaused: Boolean,
    val isMuted: Boolean,
    val volumeLevel: Int?,
    val supportsVolumeAdjustment: Boolean,
    val audioStreamIndex: Int?,
    val subtitleStreamIndex: Int?,
    val mediaSourceId: String?,
    val audioNormalizationMode: String?,
)

internal fun decodeRemoteSessions(response: JsonArray, isLocalDevice: (String?) -> Boolean): List<RemoteSession> =
    response.mapNotNull { element ->
        val session = element as? JsonObject ?: return@mapNotNull null
        val id = session.field("Id")?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (session.field("SupportsRemoteControl")?.booleanOrNull != true ||
            session.field("IsActive")?.booleanOrNull != true ||
            isLocalDevice(session.field("DeviceId")?.contentOrNull)
        ) return@mapNotNull null

        RemoteSession(
            id = id,
            deviceName = session.field("DeviceName")?.contentOrNull,
            client = session.field("Client")?.contentOrNull,
            playState = (session["PlayState"] as? JsonObject)?.let(::decodePlayState),
            nowPlayingItem = (session["NowPlayingItem"] as? JsonObject)?.let(::decodePlayingItem),
            supportedCommands = (session["SupportedCommands"] as? JsonArray).orEmpty().mapNotNull {
                decodeOptional<GeneralCommandType>(it)
            },
            nowPlayingQueue = (session["NowPlayingQueue"] as? JsonArray).orEmpty().mapNotNull {
                decodeOptional<QueueItem>(it)
            },
            playlistItemId = session.field("PlaylistItemId")?.contentOrNull,
        )
    }.sortedWith(compareByDescending<RemoteSession> { it.nowPlayingItem != null }.thenBy { it.deviceName })

private fun decodePlayState(state: JsonObject) = RemotePlayState(
    positionTicks = state.field("PositionTicks")?.longOrNull,
    canSeek = state.field("CanSeek")?.booleanOrNull == true,
    isPaused = state.field("IsPaused")?.booleanOrNull == true,
    isMuted = state.field("IsMuted")?.booleanOrNull == true,
    supportsVolumeAdjustment = state.field("SupportsVolumeAdjustment")?.booleanOrNull == true,
    volumeLevel = state.field("VolumeLevel")?.intOrNull,
    audioStreamIndex = state.field("AudioStreamIndex")?.intOrNull,
    subtitleStreamIndex = state.field("SubtitleStreamIndex")?.intOrNull,
    mediaSourceId = state.field("MediaSourceId")?.contentOrNull,
    audioNormalizationMode = state.field("AudioNormalizationMode")?.contentOrNull,
)

private val remoteJson = Json(ApiSerializer.json) { coerceInputValues = true }

private val basicItemFields = setOf("Id", "Name", "SeriesName", "RunTimeTicks")

private fun decodePlayingItem(item: JsonObject): BaseItemDto? {
    decodeOptional<BaseItemDto>(item)?.let { return it }
    // Keep the title and transport controls if optional media metadata uses a newer schema.
    return decodeOptional(JsonObject(item.filterKeys { it in basicItemFields } + ("Type" to JsonPrimitive("Video"))))
}

private fun JsonObject.field(name: String): JsonPrimitive? = this[name] as? JsonPrimitive

// DTO serializers may throw on unknown enums, invalid UUIDs or unexpected field types.
// Decoding is synchronous and isolated to this optional part of the session response.
private inline fun <reified T> decodeOptional(element: JsonElement): T? = try {
    remoteJson.decodeFromJsonElement<T>(element)
} catch (_: IllegalArgumentException) {
    null
}

internal fun RemoteSession.volumeCommand(direction: Int, step: Int): JsonObject? {
    val native = when (direction) {
        1 -> GeneralCommandType.VOLUME_UP
        -1 -> GeneralCommandType.VOLUME_DOWN
        else -> return null
    }
    if (playState?.supportsVolumeAdjustment == true && step in 1..100) {
        return buildJsonObject {
            put("Name", "AdjustVolume")
            put("Arguments", buildJsonObject { put("Delta", (direction * step).toString()) })
        }
    }
    if (native !in supportedCommands) return null
    return buildJsonObject { put("Name", if (direction > 0) "VolumeUp" else "VolumeDown") }
}
