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
    fun `effectiveGain returns null when disabled`() {
        NormalizationGain.effectiveGain(enabled = false, gainDb = -3.5f) shouldBe null
    }

    @Test
    fun `effectiveGain returns gain when enabled and metadata exists`() {
        NormalizationGain.effectiveGain(enabled = true, gainDb = -3.5f) shouldBe -3.5f
    }

    @Test
    fun `toTargetMillibels converts decibels to millibels`() {
        NormalizationGain.toTargetMillibels(-3.5f) shouldBe -350
        NormalizationGain.toTargetMillibels(0f) shouldBe 0
    }
}
