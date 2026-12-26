package org.jellyfin.mobile.remote

import io.kotest.matchers.shouldBe
import org.jellyfin.mobile.player.VolumeSteps
import org.jellyfin.mobile.utils.extensions.scaleInRange
import org.jellyfin.sdk.api.client.util.ApiSerializer
import kotlinx.serialization.json.JsonArray
import org.junit.jupiter.api.Test

class RemoteVolumeTest {
    private fun state(reported: Int, stepped: Boolean = true) = RemoteSessionController.State(
        sessions = decodeRemoteSessions(ApiSerializer.json.decodeFromString<JsonArray>(
            """[{
                "Id":"target", "UserId":"00000000-0000-0000-0000-000000000001",
                "LastActivityDate":"2026-01-01T00:00:00", "LastPlaybackCheckIn":"2026-01-01T00:00:00",
                "IsActive":true, "SupportsMediaControl":true, "SupportsRemoteControl":true,
                "HasCustomDeviceName":false, "PlayableMediaTypes":["Video"],
                "SupportedCommands":["SetVolume","VolumeUp","VolumeDown"],
                "PlayState":{"PositionTicks":0,"CanSeek":true,"IsPaused":false,"IsMuted":false,
                    "SupportsVolumeAdjustment":$stepped,"VolumeLevel":$reported,"PlayMethod":"DirectPlay","RepeatMode":"RepeatNone","PlaybackOrder":"Default"}
            }]""",
        )) { false },
        selectedId = "target",
        connected = true,
    )

    @Test
    fun `stale reports cannot change a delta or predict the display`() {
        for (reported in listOf(23, 39, 100)) {
            val remote = state(reported)
            remote.volumeLevel shouldBe reported
            val target = requireNotNull(remote.target)
            target.volumeCommand(1, 3).toString() shouldBe """{"Name":"AdjustVolume","Arguments":{"Delta":"3"}}"""
            target.volumeCommand(-1, 3).toString() shouldBe """{"Name":"AdjustVolume","Arguments":{"Delta":"-3"}}"""
            target.volumeCommand(0, 3) shouldBe null
            remote.copy(connected = false).volumeLevel shouldBe null
        }
    }

    @Test
    fun `legacy players receive native relative commands`() {
        val target = requireNotNull(state(39, stepped = false).target)
        target.volumeCommand(1, 3).toString() shouldBe """{"Name":"VolumeUp"}"""
        target.volumeCommand(-1, 3).toString() shouldBe """{"Name":"VolumeDown"}"""
        target.copy(supportedCommands = emptyList()).volumeCommand(1, 3) shouldBe null
    }

    @Test
    fun `small adjustments accumulate and external changes reset the base`() {
        val steps = VolumeSteps()
        steps.resolve(0..15, 6, 3, true) shouldBe 6
        steps.resolve(0..15, 6, 3, true) shouldBe 7
        steps.resolve(0..15, 12, -3, true) shouldBe 12
        steps.resolve(0..15, 12, -3, true) shouldBe 11
        steps.resolve(0..100, 39, 3, true) shouldBe 42
        steps.resolve(0..100, 42, 26, false) shouldBe 26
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
