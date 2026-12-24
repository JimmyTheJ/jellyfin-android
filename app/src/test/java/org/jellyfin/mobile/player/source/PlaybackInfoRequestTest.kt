package org.jellyfin.mobile.player.source

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.jellyfin.sdk.api.client.util.ApiSerializer
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.junit.jupiter.api.Test

class PlaybackInfoRequestTest {
    @Test
    fun `night compression is added to the playback info body`() {
        val body = PlaybackInfoRequest.body(
            PlaybackInfoDto(maxStreamingBitrate = 1_000, enableDirectPlay = true),
            PlaybackInfoRequest.NIGHT,
        )

        val json = requireNotNull(ApiSerializer.encodeRequestBody(body))
        json shouldContain """"AudioCompression":"Night""""
        json shouldContain """"MaxStreamingBitrate":1000"""
        json shouldContain """"EnableDirectPlay":true"""
    }

    @Test
    fun `playback info body is unchanged when compression is not requested`() {
        val data = PlaybackInfoDto(maxStreamingBitrate = 1_000)
        PlaybackInfoRequest.body(data, null) shouldBe data

        val json = requireNotNull(ApiSerializer.encodeRequestBody(data))
        json shouldNotContain "AudioCompression"
    }

    @Test
    fun `server night compression is detected from the transcode url`() {
        PlaybackInfoRequest.serverAppliedNightCompression(
            "/Videos/id/master.m3u8?AudioCodec=aac&AudioCompression=Night",
        ) shouldBe true
        PlaybackInfoRequest.serverAppliedNightCompression(
            "/Videos/id/master.m3u8?AudioCodec=aac",
        ) shouldBe false
        PlaybackInfoRequest.serverAppliedNightCompression("/stream?audiocompression=night&other=1") shouldBe true
        PlaybackInfoRequest.serverAppliedNightCompression("/stream?AudioCompression=NightExtra") shouldBe false
        PlaybackInfoRequest.serverAppliedNightCompression(null) shouldBe false
    }
}
