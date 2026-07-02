package org.jellyfin.mobile.player.audio

import io.kotest.matchers.shouldBe
import org.jellyfin.sdk.model.api.BaseItemDto
import org.junit.jupiter.api.Test

class NormalizationGainTest {
    @Test
    fun `fromItem returns normalization gain when present`() {
        val item = BaseItemDto(normalizationGain = -3.5f)
        NormalizationGain.fromItem(item) shouldBe -3.5f
    }

    @Test
    fun `fromItem returns null when item or gain is missing`() {
        NormalizationGain.fromItem(null) shouldBe null
        NormalizationGain.fromItem(BaseItemDto()) shouldBe null
    }

    @Test
    fun `clampGainDb limits extreme values`() {
        NormalizationGain.clampGainDb(-30f) shouldBe -15f
        NormalizationGain.clampGainDb(30f) shouldBe 15f
        NormalizationGain.clampGainDb(-2f) shouldBe -2f
    }

    @Test
    fun `effectiveGain returns null when disabled`() {
        val item = BaseItemDto(normalizationGain = -3.5f)
        NormalizationGain.effectiveGain(enabled = false, item) shouldBe null
    }

    @Test
    fun `effectiveGain returns gain when enabled and metadata exists`() {
        val item = BaseItemDto(normalizationGain = -3.5f)
        NormalizationGain.effectiveGain(enabled = true, item) shouldBe -3.5f
    }

    @Test
    fun `toTargetMillibels converts decibels to millibels`() {
        NormalizationGain.toTargetMillibels(-3.5f) shouldBe -350
        NormalizationGain.toTargetMillibels(0f) shouldBe 0
    }
}
