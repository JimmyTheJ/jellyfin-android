package org.jellyfin.mobile.player.audio

import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import timber.log.Timber

/**
 * Applies audio normalization for ExoPlayer playback.
 *
 * Light and TV & movies use a static [LoudnessEnhancer] gain when the server provides
 * [NormalizationGain], and real-time compression otherwise.
 * Night mode uses the server's audio compressor when the stream was encoded with it,
 * and otherwise uses [NightAudioProcessor] before audio reaches the device.
 */
class AudioNormalizationPipeline {
    @Volatile
    internal var localNight = false
        private set

    @Volatile
    internal var encodedOutput = false

    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var realtimeEffect: AudioEffect? = null
    private var audioSessionId: Int = 0
    private var mode: String = AudioNormalizationMode.OFF
    private var serverGainDb: Float? = null
    private var serverNightCompression: Boolean = false

    fun configure(mode: String, serverGainDb: Float?, serverNightCompression: Boolean = false) {
        this.mode = mode
        this.serverGainDb = serverGainDb
        this.serverNightCompression = serverNightCompression
        apply()
    }

    fun setAudioSessionId(audioSessionId: Int) {
        Timber.d("Audio session id changed to $audioSessionId")
        this.audioSessionId = audioSessionId
        releaseEffects()
        loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }
            .onFailure { Timber.w(it, "Failed to create LoudnessEnhancer") }
            .getOrNull()
        apply()
    }

    fun release() {
        releaseEffects()
        localNight = false
        encodedOutput = false
        audioSessionId = 0
        mode = AudioNormalizationMode.OFF
        serverGainDb = null
        serverNightCompression = false
    }

    private fun releaseEffects() {
        loudnessEnhancer?.release()
        loudnessEnhancer = null
        realtimeEffect?.release()
        realtimeEffect = null
    }

    private fun apply() {
        realtimeEffect?.release()
        realtimeEffect = null
        disableLoudnessEnhancer()
        localNight = mode == AudioNormalizationMode.NIGHT_MODE && !serverNightCompression
        if (localNight) return

        if (!AudioNormalizationMode.isEnabled(mode)) {
            Timber.d("Audio normalization disabled")
            return
        }

        if (NormalizationGain.suppressesLocalProcessing(mode, serverNightCompression)) {
            Timber.i("Using server night audio compression")
            return
        }

        val staticGain = NormalizationGain.effectiveGain(mode, serverGainDb)
        if (staticGain != null) {
            Timber.i("Applying server normalization gain ${staticGain}dB (mode=$mode)")
            applyStaticGain(staticGain)
            return
        }

        if (audioSessionId == 0) {
            Timber.d("Realtime normalization pending audio session (mode=$mode)")
            return
        }

        Timber.i("Applying realtime normalization (mode=$mode)")
        realtimeEffect = AudioRealtimeDynamics.create(audioSessionId, mode)
    }

    private fun applyStaticGain(gainDb: Float) {
        val enhancer = loudnessEnhancer
        if (enhancer == null) {
            Timber.d("LoudnessEnhancer is not initialized")
            return
        }

        val targetGain = NormalizationGain.toTargetMillibels(gainDb).takeIf { it != 0 }
        runCatching {
            enhancer.setTargetGain(targetGain ?: 0)
        }.onSuccess {
            enhancer.enabled = targetGain != null
        }.onFailure { error ->
            Timber.e(error, "Failed to apply gain of $targetGain")
            enhancer.enabled = false
        }
    }

    private fun disableLoudnessEnhancer() {
        loudnessEnhancer?.let { enhancer ->
            runCatching {
                enhancer.setTargetGain(0)
                enhancer.enabled = false
            }
        }
    }
}
