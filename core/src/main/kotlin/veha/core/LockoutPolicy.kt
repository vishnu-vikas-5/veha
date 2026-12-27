package veha.core

/** Delay before another PIN attempt. The app must persist the count and use a clock the user cannot set back. */
class LockoutPolicy(private val freeAttempts: Int = 4, private val wipeAfter: Int? = null) {
    init { require(wipeAfter == null || wipeAfter > freeAttempts) }

    fun delayAfter(failures: Int): Long {
        if (failures <= freeAttempts) return 0
        val step = failures - freeAttempts - 1
        return DELAYS.getOrElse(step) { DELAYS.last() }
    }

    fun remaining(failures: Int, lastFailureAt: Long, now: Long): Long =
        (delayAfter(failures) - maxOf(0, now - lastFailureAt)).coerceAtLeast(0)

    /** Off unless the user turned it on. */
    fun shouldWipe(failures: Int) = wipeAfter != null && failures >= wipeAfter

    private companion object {
        val DELAYS = listOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
    }
}
