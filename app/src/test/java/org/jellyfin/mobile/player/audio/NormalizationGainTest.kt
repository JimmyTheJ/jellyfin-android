package org.jellyfin.mobile.player.audio

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.model.api.BaseItemDto
import org.junit.jupiter.api.Test

class NormalizationGainTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun decodeItem(normalizationGain: Float? = null): BaseItemDto {
        val gainField = normalizationGain?.let { ""","NormalizationGain":$it""" } ?: ""
        return json.decodeFromString(
            """{"Id":"00000000-0000-0000-0000-000000000001","Type":"Movie","Name":"Test"$gainField}""",
        )
    }

    @Test
    fun `fromItem returns normalization gain when present`() {
        val item = decodeItem(normalizationGain = -3.5f)
        NormalizationGain.fromItem(item) shouldBe -3.5f
    }

    @Test
    fun `fromItem returns null when item or gain is missing`() {
        NormalizationGain.fromItem(null) shouldBe null
        NormalizationGain.fromItem(decodeItem()) shouldBe null
    }

    @Test
    fun `clampGainDb limits extreme values`() {
        NormalizationGain.clampGainDb(-30f) shouldBe -15f
        NormalizationGain.clampGainDb(30f) shouldBe 15f
        NormalizationGain.clampGainDb(-2f) shouldBe -2f
    }

    @Test
    fun `effectiveGain returns null when mode is off`() {
        NormalizationGain.effectiveGain(AudioNormalizationMode.OFF, -3.5f) shouldBe null
    }

    @Test
    fun `effectiveGain returns gain when mode enabled and metadata exists`() {
        NormalizationGain.effectiveGain(AudioNormalizationMode.TV_MOVIES, -3.5f) shouldBe -3.5f
    }

    @Test
    fun `effectiveGain ignores metadata for night mode`() {
        NormalizationGain.effectiveGain(AudioNormalizationMode.NIGHT_MODE, -3.5f) shouldBe null
    }

    @Test
    fun `usesRealtimeFallback when mode enabled but no server gain`() {
        NormalizationGain.usesRealtimeFallback(AudioNormalizationMode.NIGHT_MODE, null) shouldBe true
        NormalizationGain.usesRealtimeFallback(AudioNormalizationMode.OFF, null) shouldBe false
        NormalizationGain.usesRealtimeFallback(AudioNormalizationMode.TV_MOVIES, -2f) shouldBe false
    }

    @Test
    fun `night mode compresses locally even when loudness metadata exists`() {
        NormalizationGain.usesRealtimeFallback(AudioNormalizationMode.NIGHT_MODE, -3.5f) shouldBe true
        NormalizationGain.suppressesLocalProcessing(AudioNormalizationMode.NIGHT_MODE, serverNightCompression = false) shouldBe false
    }

    @Test
    fun `night mode skips local processing when the server compressed the stream`() {
        NormalizationGain.usesRealtimeFallback(
            AudioNormalizationMode.NIGHT_MODE,
            -3.5f,
            serverNightCompression = true,
        ) shouldBe false
        NormalizationGain.suppressesLocalProcessing(AudioNormalizationMode.NIGHT_MODE, serverNightCompression = true) shouldBe true
        NormalizationGain.suppressesLocalProcessing(AudioNormalizationMode.TV_MOVIES, serverNightCompression = true) shouldBe false
    }

    @Test
    fun `toTargetMillibels converts decibels to millibels`() {
        NormalizationGain.toTargetMillibels(-3.5f) shouldBe -350
        NormalizationGain.toTargetMillibels(0f) shouldBe 0
    }
}
