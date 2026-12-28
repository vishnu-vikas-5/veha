package veha.core

enum class PowerMode { SAVER, BALANCED, ALWAYS_ON }

/** Search for [activeMs] at the start of every [periodMs]. */
data class DutyPlan(val activeMs: Long, val periodMs: Long) {
    val alwaysOn get() = activeMs >= periodMs

    /**
     * Windows start at multiples of the period on the wall clock, so phones that have never met
     * still search at the same moment. Longer periods are multiples of shorter ones, so a quiet
     * phone's window always overlaps a busy phone's.
     */
    fun isActive(wallMs: Long) = Math.floorMod(wallMs, periodMs) < activeMs
    fun msUntilChange(wallMs: Long): Long {
        val into = Math.floorMod(wallMs, periodMs)
        return if (into < activeMs) activeMs - into else periodMs - into
    }
}

object DutyCycle {
    private const val SECOND = 1_000L
    private const val RECENT = 10 * 60 * SECOND

    fun plan(mode: PowerMode, appOpen: Boolean, messagesWaiting: Boolean, sinceNeighbourMs: Long?): DutyPlan {
        if (mode == PowerMode.ALWAYS_ON || appOpen) return DutyPlan(60 * SECOND, 60 * SECOND)
        val recent = sinceNeighbourMs != null && sinceNeighbourMs < RECENT
        val busy = when {
            messagesWaiting && recent -> DutyPlan(30 * SECOND, 60 * SECOND)
            messagesWaiting || recent -> DutyPlan(30 * SECOND, 120 * SECOND)
            else -> DutyPlan(30 * SECOND, 360 * SECOND)
        }
        return if (mode == PowerMode.SAVER) DutyPlan(busy.activeMs, busy.periodMs * 2) else busy
    }
}
