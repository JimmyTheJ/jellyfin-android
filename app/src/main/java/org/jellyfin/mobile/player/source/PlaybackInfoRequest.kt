package org.jellyfin.mobile.player.source

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.api.PlaybackInfoDto

/**
 * PlaybackInfo body helper.
 *
 * The published SDK model does not yet include AudioCompression, so night mode adds that
 * field to the serialized body. The server then stamps `AudioCompression=Night` onto the
 * transcode URL when it actually compresses the audio.
 */
internal object PlaybackInfoRequest {
    const val NIGHT = "Night"
    private const val NIGHT_QUERY = "AudioCompression=$NIGHT"

    fun body(data: PlaybackInfoDto, audioCompression: String?): Any {
        if (audioCompression.isNullOrEmpty()) return data

        val encoded = ApiSerializer.json.encodeToJsonElement(PlaybackInfoDto.serializer(), data).jsonObject
        return JsonObject(encoded + ("AudioCompression" to JsonPrimitive(audioCompression)))
    }

    fun serverAppliedNightCompression(transcodingUrl: String?): Boolean =
        transcodingUrl?.substringAfter('?', "")?.substringBefore('#')?.split('&')
            ?.any { it.equals(NIGHT_QUERY, ignoreCase = true) } == true
}
