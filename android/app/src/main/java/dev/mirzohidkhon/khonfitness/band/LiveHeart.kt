package dev.mirzohidkhon.khonfitness.band

/** The heart rate the timer screen shows. */
sealed interface LiveHeart {
    /** No key, no permission, no bonded band, no interval run, or the band refused us. */
    data object Off : LiveHeart

    /** The link is wanted and has no recent bpm. */
    data object Searching : LiveHeart

    data class Live(val bpm: Int) : LiveHeart

    /** The last bpm, kept through the 10 to 14 s the band needs after each reconnect. */
    data class Held(val bpm: Int) : LiveHeart

    companion object {
        const val LIVE_MS = 8_000L
        const val HELD_MS = 20_000L

        /** The value of a wanted link from its last sample ([atMs] on the same clock as [nowMs]). */
        fun of(bpm: Int?, atMs: Long?, nowMs: Long): LiveHeart {
            if (bpm == null || atMs == null) return Searching
            val age = nowMs - atMs
            return when {
                age <= LIVE_MS -> Live(bpm)
                age <= HELD_MS -> Held(bpm)
                else -> Searching
            }
        }
    }
}
