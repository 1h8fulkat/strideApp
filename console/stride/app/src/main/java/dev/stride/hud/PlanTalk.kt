package dev.stride.hud

import org.json.JSONObject

/**
 * A training plan in words, for the two places off the screen that talk
 * about it: Home Assistant's sensors and the coach (Training Plans step 7).
 *
 * Every figure here is in the walker's units, and every figure from an
 * earlier run carries its age ("vs your week 2 reps, 7 days ago"), as the
 * spec asks of the coach: a number with no date is a number nobody can weigh.
 *
 * Nothing here touches the belt. Pure, pinned by PlanTalkTest.
 */
object PlanTalk {

    private const val MI = 1609.344

    // --- units ----------------------------------------------------------------------

    /**
     * A distance to read: a track rep in metres whatever the units (it is a
     * 400 m rep, not a 0.25 mile one, which is the page's rule too), anything
     * else in kilometres or miles to one place.
     */
    fun distance(m: Double, mi: Boolean): String {
        val trackRep = m <= 1600.0 && Math.abs(m / 100.0 - Math.round(m / 100.0)) < 1e-6
        return when {
            trackRep && (mi || m < 1000.0) -> "${Math.round(m)} m"
            mi -> "%.1f mi".format(java.util.Locale.US, m / MI)
            else -> "%.1f km".format(java.util.Locale.US, m / 1000.0)
        }
    }

    /** 29:12, or 1:02:05 past the hour. */
    fun clock(sec: Double): String {
        val s = Math.max(0L, Math.round(sec))
        val h = s / 3600
        val m = s % 3600 / 60
        val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }

    /** A running pace: 6:15 /km, 10:03 /mi. */
    fun pace(kph: Double, mi: Boolean): String =
        if (kph <= 0) "—" else clock(3600.0 / (if (mi) kph / 1.609344 else kph)) + if (mi) " /mi" else " /km"

    // --- days -----------------------------------------------------------------------

    private val KIND = mapOf(
        "rest" to "Rest", "easy" to "Easy run", "long" to "Long run", "fast" to "Fast run", "walk" to "Walk",
        "interval" to "Intervals", "tempo" to "Tempo", "test" to "Test", "race" to "Race",
        "strength" to "Strength", "crosstrain" to "Cross-training",
    )
    private val DOW = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val DOW_LONG = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val MON = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "Sat 26 Dec". */
    fun date(day: Long): String {
        val iso = TrainingPlan.iso(day)
        return "${DOW[TrainingPlan.weekday(day)]} ${iso.substring(8).trimStart('0')} ${MON[iso.substring(5, 7).toInt() - 1]}"
    }

    private fun amount(a: PlanData.Amount, mi: Boolean) =
        a.meters?.let { distance(it, mi) } ?: clock((a.sec ?: 0).toDouble())

    /** One line for a day, as the plan screen writes it: "Intervals · 8 × 400 m, 400 m recovery". */
    fun describe(e: PlanData.Entry, mi: Boolean): String {
        val k = KIND[e.type] ?: e.type
        return when (e) {
            is PlanData.Entry.Interval -> "${if (e.workGrade > 0) "Hill reps" else k} · ${e.reps} × ${amount(e.work, mi)}" + hill(e.workGrade) +
                ", ${amount(e.recover, mi)} recovery"
            is PlanData.Entry.Tempo ->
                "$k · ${clock((e.easySec + e.fastSec + e.coolSec).toDouble())}, building to tempo pace and easing off"
            is PlanData.Entry.Steady -> e.meters?.let { "$k · ${distance(it, mi)}" }
                ?: e.sec?.let { "$k · ${clock(it.toDouble())}" } ?: k
            is PlanData.Entry.Walk -> "$k · ${clock(e.sec.toDouble())}"
            is PlanData.Entry.Benchmark -> "$k · ${distance(e.meters, mi)}"
            is PlanData.Entry.Off -> k
        }
    }

    /**
     * The days a plan is built around: the ones worth looking ahead to.
     * Easy running and walking fill the week around them.
     */
    val KEY_TYPES = setOf("interval", "tempo", "long", "fast", "test", "race")

    /** " at 5% incline" for a hill rep, nothing on the flat. */
    private fun hill(g: Double) = if (g <= 0.0) "" else " at ${if (g == Math.floor(g)) g.toLong().toString() else g.toString()}% incline"

    /** A kind of run by its comparison key, as a coach would say it: "400 m reps", "400 m hill reps", "easy run". */
    fun kindOf(key: String, mi: Boolean): String {
        val reps = if (PlanMetrics.workGrade(key) > 0) "hill reps" else "reps"
        Regex("^interval:(\\d+)m(@[0-9.]+%)?$").find(key)?.let { return "${distance(it.groupValues[1].toDouble(), mi)} $reps" }
        Regex("^interval:(\\d+)s(@[0-9.]+%)?$").find(key)?.let { return "${clock(it.groupValues[1].toDouble())} $reps" }
        Regex("^benchmark:(\\d+)m$").find(key)?.let { return "${distance(it.groupValues[1].toDouble(), mi)} test" }
        return mapOf("easy" to "easy run", "tempo" to "tempo run", "fast" to "fast run", "walk" to "walk")[key] ?: "run"
    }

    /** "today", "yesterday", "9 days ago". */
    fun age(days: Long): String = when {
        days <= 0 -> "today"
        days == 1L -> "yesterday"
        else -> "$days days ago"
    }

    // --- Home Assistant -------------------------------------------------------------

    /**
     * One walker's plan for their Home Assistant device (spec §10): plan
     * name, current week, today's workout, the week's share done, the next
     * key workout, the last test or race, and the easy-run efficiency trend.
     * Retained, so it is a picture of now, not a log.
     *
     * [state] is none, upcoming (before week 1), active or finished. Figures
     * that do not apply are null, which the sensors show as unknown rather
     * than as 0. The efficiency change is the mean of the last three easy
     * runs against the first three of the plan, as a percentage: steady
     * enough not to swing on one hot day, and empty until there are two.
     */
    fun status(entry: PlanData.IndexEntry?, plan: PlanData.Plan?, e: TrainingPlan.Enrollment?,
               sessions: List<TrainingPlan.Session>, today: Long?, mi: Boolean): JSONObject {
        val o = JSONObject()
        val nul = JSONObject.NULL
        if (e == null || plan == null || entry == null) {
            return o.put("state", "none").put("plan", "None").put("week", nul).put("weeks", nul).put("today", nul)
                .put("week_adherence", nul).put("next_key", nul).put("last_benchmark", nul)
                .put("last_benchmark_date", nul).put("last_benchmark_days_ago", nul)
                .put("easy_efficiency", nul).put("easy_efficiency_change", nul).put("easy_runs", 0)
        }
        val start = TrainingPlan.epochDay(e.startDate)!!
        val end = start + plan.weeks.size * 7L - 1
        val now = today ?: (start - 1)
        val day = TrainingPlan.dayFor(e, plan.weeks.size, now)
        val state = when {
            today == null || now < start -> "upcoming"
            now > end || PlanProgress.finished(plan, start, now, sessions) -> "finished"
            else -> "active"
        }
        o.put("state", state).put("plan", PlanData.title(entry.distance, entry.level, entry.focus))
            .put("plan_id", entry.id).put("start_date", e.startDate).put("weeks", plan.weeks.size)
        o.put("week", if (state == "active" && day != null) day.week else nul)
        // What is due today by the schedule the console's Up Next card uses
        // (PlanSchedule), so a run moved into today shows here and one moved
        // away does not; with nothing due, the day's own entry (a rest or
        // strength day, or a run already done) as before.
        val todayEntry = if (state == "active" && day != null) plan.weeks[day.week - 1].days[day.weekday].entry else null
        val due = if (state == "active") PlanSchedule.upNext(plan, start, sessions, today).due else emptyList()
        val own = if (state == "active" && day != null)
            PlanSchedule.slots(plan, start, sessions, today).firstOrNull { it.week == day.week && it.weekday == day.weekday } else null
        val ownMoved = own != null && own.moved && own.effective != today && own.standing != "done"
        o.put("today", when {
            due.isNotEmpty() -> due.joinToString(" + ") { describe(it.entry, mi) }
            todayEntry == null -> nul
            ownMoved -> "Rest (moved)"
            else -> describe(todayEntry, mi)
        })
        val share = if (day != null && state == "active")
            PlanProgress.weeks(plan, start, now, sessions)[day.week - 1].share else null
        o.put("week_adherence", share?.let { Math.round(it * 100).toInt() } ?: nul)

        // The next key day not yet done, today included.
        var next: Pair<Long, PlanData.Entry>? = null
        if (state == "active") {
            var d = now
            while (d <= end && next == null) {
                val idx = (d - start).toInt()
                val en = plan.weeks[idx / 7].days[idx % 7].entry
                val done = TrainingPlan.dayStatus(en, d, now,
                    sessions.filter { it.week == idx / 7 + 1 && it.weekday == idx % 7 }).status == "done"
                if (en.type in KEY_TYPES && !done) next = d to en
                d++
            }
        }
        o.put("next_key", next?.let { (d, en) -> "${date(d)} · ${describe(en, mi)}" } ?: nul)
        o.put("next_key_date", next?.let { TrainingPlan.iso(it.first) } ?: nul)

        val b = PlanProgress.benchmarks(sessions).lastOrNull()
        o.put("last_benchmark", b?.let { "${distance(it.m, mi)} ${it.type} in ${clock(it.sec)}" } ?: nul)
        o.put("last_benchmark_date", b?.date ?: nul)
        o.put("last_benchmark_days_ago", b?.let { TrainingPlan.epochDay(it.date)?.let { d -> if (today != null) today - d else null } } ?: nul)

        val easy = PlanProgress.series(sessions, true).firstOrNull { it.key == "easy" }?.points ?: emptyList()
        o.put("easy_runs", easy.size)
        o.put("easy_efficiency", easy.lastOrNull()?.let { Math.round(it.value * 100) / 100.0 } ?: nul)
        o.put("easy_efficiency_change", if (easy.size >= 2) {
            val first = easy.take(3).map { it.value }.average()
            val last = easy.takeLast(3).map { it.value }.average()
            Math.round((last - first) / first * 1000) / 10.0
        } else nul)
        return o
    }

    // --- the coach ------------------------------------------------------------------

    /**
     * What the coach is told about the plan day it is coaching: the day, and
     * the last run like it with its age. Sent to Home Assistant with every
     * moment of the run, and used for the console's own opening line.
     *
     * @param then  the last comparable session of the same kind, or null
     */
    data class Context(val week: Int, val weekday: Int, val day: String, val key: String,
                       val then: TrainingPlan.Session?, val thenDaysAgo: Long?, val mi: Boolean) {

        /** The last run like this one, in a phrase: "your week 2 400 m reps, 7 days ago". */
        fun thenPhrase(): String? {
            val t = then ?: return null
            return "your week ${t.week} ${kindOf(key, mi)}" + (thenDaysAgo?.let { ", ${age(it)}" } ?: "")
        }

        /** The figures of that run that this one will be set against. */
        fun thenFigures(): String? {
            val m = then?.metrics ?: return null
            val bits = mutableListOf<String>()
            when {
                key.startsWith("benchmark:") -> bits += clock(m.sec)
                else -> m.kph?.let { bits += pace(it, mi) }
            }
            m.avgHr?.let { bits += "$it bpm" }
            return bits.joinToString(", ").ifEmpty { null }
        }

        fun json(): JSONObject = JSONObject().put("week", week).put("day", DOW_LONG[weekday]).put("workout", day)
            .put("last_like_it", thenPhrase() ?: JSONObject.NULL)
            .put("last_figures", thenFigures() ?: JSONObject.NULL)
    }

    fun context(week: Int, weekday: Int, entry: PlanData.Entry, key: String,
                sessions: List<TrainingPlan.Session>, today: Long?, mi: Boolean): Context {
        val then = sessions.filter { it.metrics?.key == key && PlanMetrics.comparable(it, it.metrics) }.maxByOrNull { it.at }
        val ago = then?.let { TrainingPlan.epochDay(it.date) }?.let { d -> today?.let { it - d } }
        return Context(week, weekday, describe(entry, mi), key, then, ago, mi)
    }

    /** "Week 3, Thursday: Intervals · 8 × 400 m, 400 m recovery. Your week 2 400 m reps, 7 days ago: 4:58 /km, 171 bpm." */
    fun opening(c: Context): String {
        val head = "Week ${c.week}, ${DOW_LONG[c.weekday]}: ${c.day}."
        val then = c.thenPhrase() ?: return "$head The first of these on the plan — settle in."
        val figs = c.thenFigures()
        return "$head ${then.replaceFirstChar { it.uppercase() }}" + (figs?.let { ": $it." } ?: ".")
    }

    /**
     * The coach's closing line on a plan day. It is asked for before the run
     * ends (Coach.SUMMARY_AT), when this run's own figures are not yet
     * settled, so it does not guess at them: it names the day and points at
     * the comparison the summary screen draws once they are, with the age of
     * the run it is against.
     */
    fun closing(c: Context): String {
        val day = "Week ${c.week}, ${DOW_LONG[c.weekday]} done."
        val then = c.thenPhrase() ?: return "$day The first of these on the plan, so this one sets the mark."
        return "$day The summary sets it against $then."
    }
}
