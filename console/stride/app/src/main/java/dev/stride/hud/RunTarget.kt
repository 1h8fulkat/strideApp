package dev.stride.hud

/**
 * Where a casual run stops by itself: after so much moving time, so much
 * ground, or at a time on the clock. Chosen on the welcome screen's Target
 * step; "standard" is no target at all and never builds one of these.
 *
 * Pure, so the arithmetic is pinned by [RunTargetTest] rather than walked.
 *
 * **Time and distance count only from the end of the warm-up.** The owner's
 * words: warm up, *then* the 45 minutes. So nothing here reads the session's
 * own elapsed or distance directly — the caller passes what has been done
 * since [MainActivity.beginWorkout] captured a baseline, and passes nothing
 * at all while warming up, so the HUD shows the whole target untouched until
 * the run proper begins. That holds with "carry the warm-up" on as well,
 * which keeps the warm-up in the *totals* but not in the target.
 *
 * The clock is the exception, and cannot be otherwise: 7:30 PM arrives
 * whether or not the warm-up is over, so it is the one target that can end a
 * run from inside the warm-up.
 *
 * Time is moving time — a pause freezes the countdown, the way it freezes the
 * elapsed clock. The owner chose that over wall-clock (4 Dec 2026).
 */
data class RunTarget(val kind: Kind, val value: Double) {

    enum class Kind(val id: String) { TIME("time"), DISTANCE("distance"), CLOCK("clock") }

    /**
     * What is left: seconds for TIME and CLOCK, metres for DISTANCE.
     *
     * @param workSec  moving seconds since the warm-up ended, or null while
     *                 still warming up
     * @param workM    metres since the warm-up ended, or null likewise
     * @param nowMs    wall clock, epoch ms — CLOCK only
     */
    fun left(workSec: Double?, workM: Double?, nowMs: Long): Double = when (kind) {
        Kind.TIME -> (value - (workSec ?: 0.0)).coerceAtLeast(0.0)
        Kind.DISTANCE -> (value - (workM ?: 0.0)).coerceAtLeast(0.0)
        Kind.CLOCK -> ((value - nowMs) / 1000.0).coerceAtLeast(0.0)
    }

    /** The whole of it, in the units [left] uses: what a progress bar is out of. */
    fun total(armedAtMs: Long): Double = when (kind) {
        Kind.CLOCK -> ((value - armedAtMs) / 1000.0).coerceAtLeast(0.0)
        else -> value
    }

    /**
     * Has it been met? Never during the warm-up for TIME and DISTANCE — a
     * null [workSec]/[workM] means warming up, and nothing walked there counts.
     */
    fun reached(workSec: Double?, workM: Double?, nowMs: Long): Boolean = when (kind) {
        Kind.TIME -> workSec != null && workSec >= value
        Kind.DISTANCE -> workM != null && workM >= value
        Kind.CLOCK -> nowMs >= value
    }

    fun describe(metric: Boolean): String = when (kind) {
        Kind.TIME -> "time ${(value / 60).toInt() / 60}:${"%02d".format((value / 60).toInt() % 60)}"
        Kind.DISTANCE -> if (metric) "distance ${"%.2f".format(value / 1000.0)} km"
                         else "distance ${"%.2f".format(value / MI_M)} mi"
        Kind.CLOCK -> "clock ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
                         .format(java.util.Date(value.toLong()))}"
    }

    companion object {
        const val MI_M = 1609.344

        /** Longest run anybody can ask for: a guard on a mistyped value, not a judgement. */
        private const val MAX_SEC = 12 * 3600.0
        private const val MAX_M = 100_000.0

        /**
         * From the page. Anything non-positive, unknown or absurd is no target
         * — which is "standard", an ordinary casual run — rather than a run
         * that ends the moment it begins.
         */
        fun parse(kind: String, value: Double, nowMs: Long): RunTarget? {
            if (value.isNaN() || value <= 0.0) return null
            return when (kind.lowercase()) {
                "time" -> if (value <= MAX_SEC) RunTarget(Kind.TIME, value) else null
                "distance" -> if (value <= MAX_M) RunTarget(Kind.DISTANCE, value) else null
                // Must be in the future and within a day: the page always
                // sends the next occurrence of the time it shows.
                "clock" -> if (value > nowMs && value - nowMs <= 24 * 3600_000.0)
                    RunTarget(Kind.CLOCK, value) else null
                else -> null
            }
        }
    }
}
