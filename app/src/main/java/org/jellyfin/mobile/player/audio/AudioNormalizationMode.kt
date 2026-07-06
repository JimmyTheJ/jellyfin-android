package org.jellyfin.mobile.player.audio

object AudioNormalizationMode {
    const val OFF = ""
    const val LIGHT = "light"
    const val TV_MOVIES = "tv_movies"
    const val NIGHT_MODE = "night_mode"

    fun isEnabled(mode: String): Boolean = mode != OFF
}
