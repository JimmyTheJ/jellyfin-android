package org.jellyfin.mobile.remote

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.junit.jupiter.api.Test

class RemoteSessionTest {
    @Test
    fun `unknown session capabilities and playback metadata leave the remote usable`() {
        val response = Json.decodeFromString<JsonArray>(
            """[{
                "Id":"desktop",
                "DeviceId":"desktop-device",
                "DeviceName":"Living room",
                "SupportsRemoteControl":true,
                "IsActive":true,
                "Capabilities":{"SupportedCommands":["SetAudioNormalizationMode"]},
                "SupportedCommands":["SetVolume","SetAudioNormalizationMode","ToggleMute"],
                "PlayState":{"PositionTicks":420000000,"VolumeLevel":36,"IsPaused":true,
                    "AudioNormalizationMode":"Night","PlayMethod":"NewPlayMethod"},
                "NowPlayingItem":{"Id":"00000000-0000-0000-0000-000000000001","Name":"Example",
                    "Type":"Movie","RunTimeTicks":600000000,"PremiereDate":{"unsupported":"format"}},
                "NowPlayingQueue":[{"Id":"not-a-uuid"},{"Id":"00000000-0000-0000-0000-000000000001","PlaylistItemId":"1"}]
            }]""",
        )

        val target = decodeRemoteSessions(response) { false }.single()
        target.deviceName shouldBe "Living room"
        target.nowPlayingItem?.name shouldBe "Example"
        target.nowPlayingItem?.runTimeTicks shouldBe 600000000L
        target.playState?.isPaused shouldBe true
        target.playState?.volumeLevel shouldBe 36
        target.playState?.audioNormalizationMode shouldBe "Night"
        target.supportedCommands shouldBe listOf(GeneralCommandType.SET_VOLUME, GeneralCommandType.TOGGLE_MUTE)
        target.nowPlayingQueue.single().playlistItemId shouldBe "1"
    }

    @Test
    fun `invalid and ineligible rows do not hide valid sessions`() {
        val response = Json.decodeFromString<JsonArray>(
            """[
                null, {"Id":{},"SupportsRemoteControl":true,"IsActive":true},
                {"Id":"local","DeviceId":"phone","SupportsRemoteControl":true,"IsActive":true},
                {"Id":"idle","SupportsRemoteControl":true,"IsActive":false},
                {"Id":"uncontrollable","SupportsRemoteControl":false,"IsActive":true},
                {"Id":"other","SupportsRemoteControl":true,"IsActive":true}
            ]""",
        )

        decodeRemoteSessions(response) { it == "phone" }.map { it.id } shouldBe listOf("other")
    }
}
