package org.jellyfin.mobile.player.audio

import org.jellyfin.sdk.model.api.BaseItemDto

/**
 * Helpers for server-provided loudness normalization gain (EBU R128 / ReplayGain, in dB).
 */
object NormalizationGain {
    const val MIN_GAIN_DB = -15f
    const val MAX_GAIN_DB = 15f

    /**
     * Read track-level normalization gain from item metadata, when the server has measured loudness.
     */
    fun fromItem(item: BaseItemDto?): Float? = item?.normalizationGain

    /**
     * Static server gain to apply, or null when normalization is off, night mode is selected,
     * or realtime fallback should be used.
     *
     * Night mode never uses a static offset. A constant gain keeps gunshots as far above dialogue
     * as they were in the mix.
     */
    fun effectiveGain(mode: String, gainDb: Float?): Float? =
        if (AudioNormalizationMode.isEnabled(mode) && mode != AudioNormalizationMode.NIGHT_MODE) gainDb else null

    /**
     * The server already compressed this stream, so a second local pass would pump dialogue.
     */
    fun suppressesLocalProcessing(mode: String, serverNightCompression: Boolean): Boolean =
        mode == AudioNormalizationMode.NIGHT_MODE && serverNightCompression

    fun usesRealtimeFallback(mode: String, gainDb: Float?, serverNightCompression: Boolean = false): Boolean {
        if (!AudioNormalizationMode.isEnabled(mode) || suppressesLocalProcessing(mode, serverNightCompression)) {
            return false
        }
        // Night mode compresses on the device whenever the server did not.
        if (mode == AudioNormalizationMode.NIGHT_MODE) return true
        return gainDb == null
    }

    fun clampGainDb(gainDb: Float): Float = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)

    /**
     * Convert decibel gain to millibels for [android.media.audiofx.LoudnessEnhancer].
     */
    fun toTargetMillibels(gainDb: Float): Int = (clampGainDb(gainDb) * 100f).toInt()
}
