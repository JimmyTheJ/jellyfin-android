package org.jellyfin.mobile.player.audio

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import org.jellyfin.mobile.utils.AndroidVersion
import timber.log.Timber

/**
 * Real-time dynamic-range processing when the server has no [NormalizationGain] metadata.
 * Profiles approximate the desktop mpv loudnorm / acompressor presets.
 */
object AudioRealtimeDynamics {
    fun create(audioSessionId: Int, mode: String): AudioEffect? {
        if (!AudioNormalizationMode.isEnabled(mode)) return null

        return runCatching {
            when {
                AndroidVersion.isAtLeastP -> createDynamicsProcessing(audioSessionId, mode)
                else -> createEqualizer(audioSessionId, mode)
            }
        }.onFailure { Timber.w(it, "Failed to create realtime normalization effect for mode=$mode") }
            .getOrNull()
            ?.also { it.enabled = true }
    }

    private fun createDynamicsProcessing(audioSessionId: Int, mode: String): DynamicsProcessing =
        DynamicsProcessing(0, audioSessionId, null).apply {
            when (mode) {
                AudioNormalizationMode.LIGHT -> applyLightProfile()
                AudioNormalizationMode.TV_MOVIES -> applyTvMoviesProfile()
                AudioNormalizationMode.NIGHT_MODE -> applyNightModeProfile()
                else -> applyTvMoviesProfile()
            }
        }

    private fun DynamicsProcessing.applyLightProfile() {
        setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                /* inUse = */ true,
                /* enabled = */ true,
                /* linkGroup = */ 0,
                /* attackTime = */ 5f,
                /* releaseTime = */ 100f,
                /* ratio = */ 2f,
                /* threshold = */ -12f,
                /* postGain = */ 0f,
            ),
        )
    }

    private fun DynamicsProcessing.applyTvMoviesProfile() {
        setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true,
                true,
                0,
                20f,
                200f,
                4f,
                -18f,
                2f,
            ),
        )
        setPreEqAllChannelsTo(
            DynamicsProcessing.Eq(true, true, 5).apply {
                getBand(0).gain = 0f
                getBand(1).gain = 0.01f
                getBand(2).gain = 0.02f
                getBand(3).gain = 0.01f
                getBand(4).gain = 0f
            },
        )
    }

    private fun DynamicsProcessing.applyNightModeProfile() {
        setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true,
                true,
                1,
                30f,
                300f,
                10f,
                -24f,
                3f,
            ),
        )
        setPreEqAllChannelsTo(
            DynamicsProcessing.Eq(true, true, 5).apply {
                getBand(0).gain = 0f
                getBand(1).gain = 0.02f
                getBand(2).gain = 0.03f
                getBand(3).gain = 0.02f
                getBand(4).gain = 0f
            },
        )
    }

    private fun createEqualizer(audioSessionId: Int, mode: String): Equalizer =
        Equalizer(0, audioSessionId).apply {
            val (b1, b2, b3) = when (mode) {
                AudioNormalizationMode.LIGHT -> Triple(1, 2, 1)
                AudioNormalizationMode.NIGHT_MODE -> Triple(3, 4, 3)
                else -> Triple(2, 3, 2)
            }
            setBandLevel(0, 0)
            setBandLevel(1, b1.toShort())
            setBandLevel(2, b2.toShort())
            setBandLevel(3, b3.toShort())
            setBandLevel(4, 0)
        }
}
