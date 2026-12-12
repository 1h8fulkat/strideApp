package dev.stride.hud

import java.util.Locale

/**
 * The workout's figures **without the cool-down**.
 *
 * Asked for by the owner on 4 Dec 2026: a five-minute cool-down at 2.5 mph
 * was being folded into every summary, so a zone 4 run's average speed, pulse
 * and time all read as a slower, longer, easier session than the one that was
 * run. The fix is to freeze the totals at the instant the cool-down begins
 * (MainActivity.beginCooldown) and summarise those; RESUME out of the
 * cool-down throws the freeze away, because then the walk was not over.
 *
 * Deliberately *only* a reporting split. The live accumulators keep running
 * through the cool-down exactly as before, because three things depend on
 * them staying cumulative:
 *  - the heart model's walk trace and end-of-walk merge (which already
 *    decide for themselves what to do with a cool-down — see HrModel),
 *  - Home Assistant's `distance` and `calories`, which are `total_increasing`:
 *    a figure that dropped back at the summary would read as a meter reset and
 *    be counted twice in the weekly totals,
 *  - and the HUD's running readouts during the cool-down itself.
 *
 * Pure, so it can be tested off the device.
 */
data class RunTotals(
    val elapsed: Double,
    val distance: Double,
    val calories: Double,
    /** Ascent only, metres — see MainActivity.climbM. */
    val climbM: Double,
    val avgSpeed: Double,
    val maxSpeed: Double,
    /** Over climbing frames only — see MainActivity.climbingFrames. */
    val avgIncline: Double,
    val maxIncline: Double,
    val avgPulse: Int,
    val maxPulse: Int,
    /** Seconds in each zone, 0-5; empty when the walker has no max HR. */
    val zoneSecs: List<Int>,
    /** This run's VO2 max estimate, ml/kg/min; 0 for none. Set once, when
     *  the workout ends — see [Vo2Estimate] and MainActivity.withVo2. */
    val vo2max: Double = 0.0,
) {
    /** The `run` object on the HUD frame. */
    fun toJson(): String = buildString {
        append("{")
        append("\"elapsed\":${f0(elapsed)},")
        append("\"distance\":${f0(distance)},")
        append("\"calories\":${f0(calories)},")
        append("\"climbM\":${f1(climbM)},")
        append("\"avgSpeed\":${f1(avgSpeed)},")
        append("\"maxSpeed\":${f1(maxSpeed)},")
        append("\"avgIncline\":${f1(avgIncline)},")
        append("\"maxIncline\":${f1(maxIncline)},")
        append("\"avgPulse\":$avgPulse,")
        append("\"maxPulse\":$maxPulse,")
        append("\"zoneSecs\":${zoneSecs.joinToString(",", "[", "]")},")
        append("\"vo2max\":${f1(vo2max)}")
        append("}")
    }

    companion object {
        const val M_PER_MI = 1609.344
        const val FT_PER_M = 3.280840

        /**
         * Minutes per mile (units "mi") or per kilometre, as a decimal — 9.5 is
         * 9:30. Zero below a shuffle, where pace runs off to infinity and a
         * graph of it is nothing but one spike.
         */
        fun pace(kph: Double, units: String): Double {
            if (kph < 1.0) return 0.0
            val perUnitKm = if (units == "mi") M_PER_MI / 1000.0 else 1.0
            return 60.0 * perUnitKm / kph
        }

        fun f0(v: Double) = String.format(Locale.US, "%.0f", v)
        fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
        fun f2(v: Double) = String.format(Locale.US, "%.2f", v)

        private fun esc(s: String): String = buildString(s.length) {
            for (c in s) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append(' ')
                else -> append(c)
            }
        }

        /**
         * One finished run, for Home Assistant's `last_run` topic.
         *
         * Flat and snake_case so every field is usable straight from a
         * template, and carries both unit systems so nobody has to convert in
         * Jinja. [run] is the workout without the cool-down; [session] is
         * everything, so the cool-down's share is the difference and is sent
         * explicitly rather than left to be worked out.
         *
         * [endedAt] is an ISO-8601 timestamp with offset (HA's `timestamp`
         * device class rejects one without); [startedAt] may be empty when the
         * console's clock could not date the walk — see sessionStartWall.
         */
        fun lastRunJson(
            run: RunTotals,
            session: RunTotals,
            who: String,
            haPerson: String,
            startedAt: String,
            endedAt: String,
            plan: String,
            workout: String,
            units: String,
            zoneTarget: Int,
            hrMax: Int,
        ): String = buildString {
            val z = run.zoneSecs
            fun zone(i: Int) = if (i < z.size) z[i] else 0
            append("{")
            append("\"ended_at\":\"${esc(endedAt)}\",")
            append("\"started_at\":\"${esc(startedAt)}\",")
            append("\"who\":\"${esc(who)}\",")
            append("\"ha_person\":\"${esc(haPerson)}\",")
            append("\"plan\":\"${esc(if (plan.isEmpty()) "casual" else plan)}\",")
            append("\"workout\":\"${esc(workout)}\",")
            append("\"units\":\"${if (units == "mi") "mi" else "km"}\",")
            append("\"elapsed_s\":${f0(run.elapsed)},")
            append("\"elapsed_min\":${f1(run.elapsed / 60.0)},")
            append("\"distance_m\":${f0(run.distance)},")
            append("\"distance_km\":${f2(run.distance / 1000.0)},")
            append("\"distance_mi\":${f2(run.distance / M_PER_MI)},")
            append("\"calories\":${f0(run.calories)},")
            append("\"climb_m\":${f1(run.climbM)},")
            append("\"climb_ft\":${f0(run.climbM * FT_PER_M)},")
            append("\"avg_speed_kph\":${f1(run.avgSpeed)},")
            append("\"avg_speed_mph\":${f1(run.avgSpeed * 1000.0 / M_PER_MI)},")
            append("\"max_speed_kph\":${f1(run.maxSpeed)},")
            append("\"max_speed_mph\":${f1(run.maxSpeed * 1000.0 / M_PER_MI)},")
            append("\"avg_pace_min_km\":${f2(pace(run.avgSpeed, "km"))},")
            append("\"avg_pace_min_mi\":${f2(pace(run.avgSpeed, "mi"))},")
            append("\"avg_incline\":${f1(run.avgIncline)},")
            append("\"max_incline\":${f1(run.maxIncline)},")
            append("\"avg_hr\":${run.avgPulse},")
            append("\"max_hr\":${run.maxPulse},")
            append("\"hr_max_setting\":$hrMax,")
            append("\"zone_target\":$zoneTarget,")
            for (i in 0..5) append("\"zone${i}_s\":${zone(i)},")
            append("\"cooldown_s\":${f0((session.elapsed - run.elapsed).coerceAtLeast(0.0))},")
            append("\"cooldown_m\":${f0((session.distance - run.distance).coerceAtLeast(0.0))},")
            append("\"session_elapsed_s\":${f0(session.elapsed)},")
            append("\"session_distance_m\":${f0(session.distance)},")
            append("\"session_calories\":${f0(session.calories)}")
            append("}")
        }
    }
}
