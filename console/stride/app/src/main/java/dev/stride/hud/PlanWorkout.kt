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
            // The easy opening is the warm-up (see warmupSec); the tempo
            // itself and the easy running after it are the workout.
            is PlanData.Entry.Tempo -> listOf(
                steady("Tempo", null, e.fastSec, pace.tempo),
                steady("Ease off", null, e.coolSec, pace.easy),
            )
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
