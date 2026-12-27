package veha.core

/** Decides who may receive a copy. Everything else about relaying is shared. */
sealed interface Routing {
    val initialCopies: Int
    /** May a phone that is not the recipient take this? */
    fun hasSpare(copies: Int): Boolean
    /** Copies handed to a non-recipient, or 0 to refuse. */
    fun grant(available: Int): Int
    /** Copies the giver no longer has after granting [given]. */
    fun spent(given: Int): Int

    /** Everyone keeps a copy and offers it to everyone. */
    data object Epidemic : Routing {
        override val initialCopies = 1
        override fun hasSpare(copies: Int) = true
        override fun grant(available: Int) = 1
        override fun spent(given: Int) = 0
    }

    /** Binary spray-and-wait: give away half, then hold the last copy for the recipient. */
    data class SprayAndWait(val copies: Int = 8) : Routing {
        init { require(copies in 1..Wire.MAX_COPIES) }
        override val initialCopies = copies
        override fun hasSpare(copies: Int) = copies > 1
        override fun grant(available: Int) = if (available > 1) available / 2 else 0
        override fun spent(given: Int) = given
    }
}
