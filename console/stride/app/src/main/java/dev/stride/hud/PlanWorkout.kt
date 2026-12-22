package dev.stride.hud

/**
 * A Training Plan day turned into a HIIT workout, so it runs on the HIIT
 * engine and opens in the HIIT editor rather than in a second copy of either.
 *
 * Nothing here is saved: a plan day is built when it is opened, from the plan
 * and the walker's paces as they are that day. The HIIT list only ever holds
 * workouts somebody saved themselves.
 *
 * Distances stay in metres at full precision all the way to the belt (a 400 m
 * rep is 400.0), and speeds are the walker's own paces. The board's clamp
 * still applies to every one of them when it is run (see [Hiit.expand]).
 *
 * Pure, pinned by PlanBuilderTest.
 */
object PlanWorkout {

    /**
     * What a plan day runs as.
     *
     * @param workout     the phases, without a warm-up or cool-down: those are
     *                    the console's own, added when the day is run
     * @param warmupSec   the least warm-up this day asks for. A tempo run's
     *                    easy opening *is* its warm-up, so it replaces the
     *                    console's rather than following it; 0 for the rest
     * @param teaches     whether the run may teach the heart-rate model
     *                    (owner, D-3): steady running and walking do, the
     *                    days built from changes of pace do not, as HIIT does not
     */
    data class Built(val workout: Hiit.Workout, val warmupSec: Int, val teaches: Boolean)

    /** Run on a belt, as opposed to rest, strength and cross-training. */
    fun onTreadmill(e: PlanData.Entry): Boolean = e !is PlanData.Entry.Off

    /** Steady days teach the HR model; fast running and intervals do not (D-3). */
    fun teaches(e: PlanData.Entry): Boolean = when (e) {
        is PlanData.Entry.Steady -> e.type != "fast"
        is PlanData.Entry.Walk, is PlanData.Entry.Benchmark -> true
        else -> false
    }

    /**
     * Days the ZONE control is offered on, as on a custom run (owner, 21-22
     * Dec 2026): easy, long, fast and walking days. Intervals, hills, tempo,
     * tests and races keep the speeds the plan sets.
     */
    fun steerable(e: PlanData.Entry): Boolean = when (e) {
        is PlanData.Entry.Steady -> e.type in listOf("easy", "long", "fast")
        is PlanData.Entry.Walk -> true
        else -> false
    }

    // --- the tempo run -----------------------------------------------------------

    /**
     * Owner, 20 Dec 2026: a tempo run is not a block at one pace. After 10-15
     * minutes easy it builds smoothly, with no sudden steps, to its fastest
     * about two-thirds of the way through (the tempo pace, near 10k race
     * pace), holds that only briefly (1-6 minutes), then eases back down to
     * the easy pace over 5-10 minutes. Ramped phases give the smooth build
     * and ease, as HIIT ramps already do.
     *
     * The plan's easy_s, fast_s and cool_s are read as the run's length and
     * its warm-up: the plans were written as three blocks, and their total
     * and easy opening are what carry over to this shape.
     */
    const val TEMPO_PEAK_AT = 2.0 / 3.0
    /** The hold at the peak, as a share of the run, kept to 1-6 minutes. */
    const val TEMPO_HOLD_SHARE = 0.10
    const val TEMPO_HOLD_MIN_SEC = 60
    const val TEMPO_HOLD_MAX_SEC = 360
    /** Longest build and ease; on a long tempo, the time either side is easy running. */
    const val TEMPO_BUILD_MAX_SEC = 20 * 60
    const val TEMPO_EASE_MAX_SEC = 10 * 60

    /** One part of a tempo run after its warm-up: its length, and its speed at each end. */
    data class TempoPart(val label: String, val sec: Int, val fromKph: Double, val toKph: Double)

    /**
     * The parts of [e] after its easy opening, at the walker's [easy] and
     * [tempo] paces. Parts with no length are left out.
     */
    fun tempoParts(e: PlanData.Entry.Tempo, easy: Double, tempo: Double): List<TempoPart> {
        val total = e.easySec + e.fastSec + e.coolSec
        val hold = Math.round(total * TEMPO_HOLD_SHARE).toInt().coerceIn(TEMPO_HOLD_MIN_SEC, TEMPO_HOLD_MAX_SEC)
        val holdStart = Math.max(e.easySec, Math.round(total * TEMPO_PEAK_AT - hold / 2.0).toInt())
        val holdEnd = Math.min(total, holdStart + hold)
        val rise = holdStart - e.easySec
        val build = Math.min(rise, TEMPO_BUILD_MAX_SEC)
        val fall = total - holdEnd
        val ease = Math.min(fall, TEMPO_EASE_MAX_SEC)
        return listOf(
            TempoPart("Easy", rise - build, easy, easy),
            TempoPart("Build", build, easy, tempo),
            TempoPart("Tempo", holdEnd - holdStart, tempo, tempo),
            TempoPart("Ease off", ease, tempo, easy),
            TempoPart("Easy", fall - ease, easy, easy),
        ).filter { it.sec > 0 }
    }

    /**
     * Build [day] at [pace]. Null for a day with nothing to run.
     *
     * @param name what the workout is called in History and on the HUD
     */
    fun build(day: PlanData.Day, pace: TrainingPlan.PaceProfile, name: String): Built? {
        val e = day.entry
        fun steady(label: String, m: Double?, s: Int?, kph: Double) =
            Hiit.Item.Single(Hiit.Phase(label, s ?: 0, kph, 0.0, meters = m))
        fun part(label: String, a: PlanData.Amount, kph: Double, grade: Double = 0.0) =
            Hiit.Phase(label, a.sec ?: 0, kph, grade, meters = a.meters)
        val items: List<Hiit.Item> = when (e) {
            is PlanData.Entry.Steady -> listOf(when (e.type) {
                "fast" -> steady("Fast run", e.meters, e.sec, pace.fast)
                "long" -> steady("Long run", e.meters, e.sec, pace.easy)
                else -> steady("Easy run", e.meters, e.sec, pace.easy)
            })
            is PlanData.Entry.Walk -> listOf(steady("Walk", null, e.sec, pace.walk))
            is PlanData.Entry.Interval -> listOf(Hiit.Item.Grouped(Hiit.Group("Intervals", e.reps, listOf(
                // A hill rep climbs; its recovery is flat, as walking back down would be.
                part("Rep", e.work, pace.interval, e.workGrade),
                part("Recover", e.recover, pace.recovery),
            ))))
            // The easy opening is the warm-up (see warmupSec); the rest is
            // one smooth rise to a short peak and back down (see tempoParts).
            is PlanData.Entry.Tempo -> tempoParts(e, pace.easy, pace.tempo).map {
                Hiit.Item.Single(Hiit.Phase(it.label, it.sec, it.fromKph, 0.0,
                    endKph = if (it.toKph != it.fromKph) it.toKph else null))
            }
            // At the fast pace: a starting point the walker can push from,
            // since a race or test is run on the day's legs, not a profile.
            is PlanData.Entry.Benchmark -> listOf(
                steady(if (e.type == "race") "Race" else "Test", e.meters, null, pace.fast))
            is PlanData.Entry.Off -> return null
        }
        val warm = if (e is PlanData.Entry.Tempo) e.easySec else 0
        return Built(Hiit.Workout("", name.take(Hiit.MAX_NAME), null, items), warm, teaches(e))
    }

    /** Every metre the day asks for, warm-up aside: what "done" is measured against. */
    fun plannedMeters(w: Hiit.Workout): Double = w.items.sumOf {
        when (it) {
            is Hiit.Item.Single -> it.phase.meters ?: 0.0
            is Hiit.Item.Grouped -> it.group.rounds * it.group.phases.sumOf { p -> p.meters ?: 0.0 }
        }
    }
}
