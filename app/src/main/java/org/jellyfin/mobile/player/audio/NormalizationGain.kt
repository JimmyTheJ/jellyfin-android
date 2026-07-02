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
     * Gain to apply during playback, or null when normalization is disabled or no metadata exists.
     */
    fun effectiveGain(enabled: Boolean, item: BaseItemDto?): Float? =
        if (enabled) fromItem(item) else null

    fun clampGainDb(gainDb: Float): Float = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)

    /**
     * Convert decibel gain to millibels for [android.media.audiofx.LoudnessEnhancer].
     */
    fun toTargetMillibels(gainDb: Float): Int = (clampGainDb(gainDb) * 100f).toInt()
}
