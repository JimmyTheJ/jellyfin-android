package org.jellyfin.mobile.player.queue

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class EpisodeSessionTest {
    @Test
    fun `default follows autoplay and respects the end of the queue`() {
        val session = EpisodeSession()

        session.playCount(4, autoPlayEnabled = true) shouldBe 4
        session.playCount(4, autoPlayEnabled = false) shouldBe 1
        session.playCount(0, autoPlayEnabled = true) shouldBe 0
    }

    @Test
    fun `three includes the current episode and stops after two advances`() {
        val session = EpisodeSession().apply { remainingEpisodes = 3 }

        session.playCount(5, autoPlayEnabled = false) shouldBe 3
        session.onAutoAdvance()
        session.playCount(4, autoPlayEnabled = false) shouldBe 2
        session.onAutoAdvance()
        session.playCount(3, autoPlayEnabled = true) shouldBe 1
    }

    @Test
    fun `changing the preset changes the plan from the current episode`() {
        val session = EpisodeSession().apply { remainingEpisodes = 1 }

        session.playCount(4, autoPlayEnabled = true) shouldBe 1
        session.remainingEpisodes = 5
        session.playCount(4, autoPlayEnabled = false) shouldBe 4
        session.remainingEpisodes = null
        session.playCount(4, autoPlayEnabled = false) shouldBe 1
    }
}
