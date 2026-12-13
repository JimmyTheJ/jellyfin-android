package org.jellyfin.mobile.player.queue

class EpisodeSession {
    var remainingEpisodes: Int? = null
        set(value) {
            require(value == null || value > 0)
            field = value
        }

    fun playCount(available: Int, autoPlayEnabled: Boolean): Int {
        val limit = remainingEpisodes ?: if (autoPlayEnabled) available else 1
        return minOf(limit, available)
    }

    fun onAutoAdvance() {
        remainingEpisodes = remainingEpisodes?.minus(1)
    }
}
