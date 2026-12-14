package dev.stride.hud

/**
 * How long a belt may coast after the console itself stops it before a
 * still-moving belt is declared a runaway (fork-merge E12, after Scott-Ain's
 * fork).
 *
 * The incident record shows why. A walk ending at 5.6 km/h, stopped by the
 * console, was being written up as "BELT RUNNING UNATTENDED ... stopped after
 * 3s" (12 Dec 2026, twice; also 24 Sep, 6 and 12 Oct, and one from a pause
 * on 26 Oct). Every time, the belt was doing what it was told: running down
 * from the last speed, seen through an odometer estimate that trails the
 * belt by a second or two. Each one also put the full-screen alarm up and
 * raised the Home Assistant runaway.
 *
 * Owner decision E-1 (14 Dec 2026): the grace follows every stop the console
 * commands. Nothing else gets it. A belt moving with no commanded stop behind
 * it (started from the treadmill's own keys against the welcome screen) is
 * declared on the first poll, as before.
 *
 * Pure, so BeltGuardTest drives it with a fake clock. Only the *declaration*
 * waits: the incident line, the alarm on screen and the MQTT runaway. The
 * stop commands themselves go out every poll from the first, as they always
 * have. In a real runaway straight after a commanded stop this delays the
 * alarm by up to [MAX_MS], and the physical stop and safety key are what
 * stop the belt anyway (SAFETY.md).
 */
class CoastGrace {

    companion object {
        const val BASE_MS = 3_000L
        const val PER_KPH_MS = 700L
        const val MAX_MS = 12_000L
        /** A belt this much faster than it was stopped from is not coasting. */
        const val RISE_KPH = 0.5

        /** 3 s plus 0.7 s per km/h it was stopped from, at most 12 s. */
        fun graceMs(kph: Double): Long =
            minOf(MAX_MS, BASE_MS + Math.round(PER_KPH_MS * kph.coerceAtLeast(0.0)))
    }

    /** Uptime the current grace ends; 0 when there is none. */
    var until = 0L
        private set
    private var fromKph = 0.0
    /** True once this episode has been declared a runaway. */
    var declared = false
        private set

    /**
     * The console has just commanded a stop from [kph]. A runaway already
     * declared stays declared: a stop pressed during one buys it no grace.
     */
    fun commanded(now: Long, kph: Double) {
        if (declared) return
        until = now + graceMs(kph)
        fromKph = kph
    }

    /**
     * The belt is moving outside a workout at [kph]. True exactly once per
     * episode: on the poll it becomes a runaway, which is at once if there is
     * no grace running, when the grace runs out, or when the belt speeds up
     * past where it was stopped from.
     */
    fun moving(now: Long, kph: Double): Boolean {
        if (declared) return false
        if (now < until && kph <= fromKph + RISE_KPH) return false
        declared = true
        return true
    }

    /**
     * The belt has stopped. Returns whether it had been declared a runaway, so
     * the caller knows whether there is an incident to close. Clears the
     * grace too, so a belt that moves again later starts from nothing.
     */
    fun stopped(): Boolean {
        val was = declared
        declared = false
        until = 0L
        return was
    }
}
