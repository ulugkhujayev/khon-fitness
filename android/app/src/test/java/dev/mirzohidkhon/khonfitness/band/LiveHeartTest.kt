package dev.mirzohidkhon.khonfitness.band

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveHeartTest {
    @Test fun `C11 a sample is Live up to 8 s, Held up to 20 s, then Searching, and no sample is Searching`() {
        val at = 100_000L
        val got = listOf(0, 8, 9, 20, 21).map { LiveHeart.of(150, at, at + it * 1000L) }
        assertEquals(listOf(LiveHeart.Live(150), LiveHeart.Live(150), LiveHeart.Held(150), LiveHeart.Held(150), LiveHeart.Searching), got)
        assertEquals(LiveHeart.Searching, LiveHeart.of(null, null, at))
    }
}
