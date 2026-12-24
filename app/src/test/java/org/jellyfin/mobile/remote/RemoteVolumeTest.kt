package org.jellyfin.mobile.remote

import io.kotest.matchers.shouldBe
import org.jellyfin.mobile.utils.extensions.scaleInRange
import org.jellyfin.sdk.api.client.util.ApiSerializer
import kotlinx.serialization.json.JsonArray
import org.junit.jupiter.api.Test

class RemoteVolumeTest {
    private fun state(reported: Int, supported: Boolean = true) = RemoteSessionController.State(
        sessions = decodeRemoteSessions(ApiSerializer.json.decodeFromString<JsonArray>(
            """[{
                "Id":"target", "UserId":"00000000-0000-0000-0000-000000000001",
                "LastActivityDate":"2026-01-01T00:00:00", "LastPlaybackCheckIn":"2026-01-01T00:00:00",
                "IsActive":true, "SupportsMediaControl":true, "SupportsRemoteControl":true,
                "HasCustomDeviceName":false, "PlayableMediaTypes":["Video"],
                "SupportedCommands":${if (supported) "[\"SetVolume\"]" else "[]"},
                "PlayState":{"PositionTicks":0,"CanSeek":true,"IsPaused":false,"IsMuted":false,
                    "VolumeLevel":$reported,"PlayMethod":"DirectPlay","RepeatMode":"RepeatNone","PlaybackOrder":"Default"}
            }]""",
        )) { false },
        selectedId = "target",
        connected = true,
    )

    @Test
    fun `requested volume is used for subsequent changes while server report is stale`() {
        val request = RemoteSessionController.VolumeRequest(43, 6_000)
        val pending = state(40).copy(volumeRequest = request)
        pending.reportedVolume shouldBe 40
        pending.volumeLevel shouldBe 43
        request.awaitingReport(40, 2_000) shouldBe true
        pending.copy(volumeRequest = RemoteSessionController.VolumeRequest(46, 6_000)).volumeLevel shouldBe 46
    }

    @Test
    fun `volume request clears when acknowledged unavailable or expired`() {
        val request = RemoteSessionController.VolumeRequest(43, 6_000)
        request.awaitingReport(43, 2_000) shouldBe false
        request.awaitingReport(null, 2_000) shouldBe false
        request.awaitingReport(40, 6_000) shouldBe false
        state(40, supported = false).copy(volumeRequest = request).volumeLevel shouldBe null
    }

    @Test
    fun `native volume scales to the nearest hardware step and clamps percentages`() {
        (0..15).scaleInRange(47) shouldBe 7
        (0..15).scaleInRange(46) shouldBe 7
        (0..15).scaleInRange(53) shouldBe 8
        (2..17).scaleInRange(-1) shouldBe 2
        (2..17).scaleInRange(101) shouldBe 17
    }
}
