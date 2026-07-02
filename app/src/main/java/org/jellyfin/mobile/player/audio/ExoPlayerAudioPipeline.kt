package org.jellyfin.mobile.player.audio

import android.media.audiofx.LoudnessEnhancer
import timber.log.Timber

/**
 * Applies server-measured loudness normalization gain to ExoPlayer's audio session.
 */
class ExoPlayerAudioPipeline {
    private var loudnessEnhancer: LoudnessEnhancer? = null
    var normalizationGain: Float? = null
        set(value) {
            Timber.d("Normalization gain changed to $value")
            field = value
            applyGain()
        }

    fun setAudioSessionId(audioSessionId: Int) {
        Timber.d("Audio session id changed to $audioSessionId")

        loudnessEnhancer?.release()
        loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }
            .onFailure { Timber.w(it, "Failed to create LoudnessEnhancer") }
            .getOrNull()

        applyGain()
    }

    fun release() {
        loudnessEnhancer?.release()
        loudnessEnhancer = null
        normalizationGain = null
    }

    private fun applyGain() {
        val enhancer = loudnessEnhancer
        if (enhancer == null) {
            Timber.d("LoudnessEnhancer is not initialized")
            return
        }

        val targetGain = normalizationGain
            ?.let(NormalizationGain::toTargetMillibels)
            ?.takeIf { it != 0 }

        Timber.d("Applying gain (targetGain=$targetGain)")
        runCatching {
            enhancer.setTargetGain(targetGain ?: 0)
        }.onSuccess {
            enhancer.enabled = targetGain != null
        }.onFailure { error ->
            Timber.e(error, "Failed to apply gain of $targetGain")
            enhancer.enabled = false
        }
    }
}
