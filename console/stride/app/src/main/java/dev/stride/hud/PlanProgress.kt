package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * A plan seen whole: how each week was kept, how each kind of run moved over
 * the weeks, the tests and races, the paces a benchmark suggests, and the
 * report at the end.
 *
 * Built from what step 5 already stores with each session ([PlanMetrics]), so
 * nothing here reads a trace. The rules are step 5's, carried over:
 *  - **like with like**: one series per comparison key (easy runs, 400 m reps,
 *    tempo, a 5 km race), never two kinds of run on one line;
 *  - **flat only** (v1): a session that climbed is left out, and so is a
 *    swapped one, whose phases were not the plan's;
 *  - **a missing pulse is missing**: a session with no pulse is simply not a
 *    point on a chart that needs one, never a point at zero.
 *
 * Partial and edited runs stay in the trends (spec §8: they are left out of
 * the planned-against-done figures, not of how fast the walker ran), and say
 * so on their point. Outdoor runs are a toggle, except that a test or race run
 * outside always counts (spec: "benchmarks accept outdoor results").
 *
 * Pure, pinned by PlanProgressTest.
 */
object PlanProgress {

    /**
     * Which measure tells a kind of run's story, and which way is better.
     * Easy and walking days by metres per heartbeat (the spec's easy-run
     * efficiency): the pace of an easy day is meant to hold still, so the
     * same pace for fewer beats is the gain. Fast, tempo and reps by pace;
     * tests and races by time.
     */
    fun measureFor(key: String): String = when {
        // Pace at a zone (HR targets): faster at the same heart rate is the gain.
        PlanMetrics.guidedZone(key) != null -> "pace"
        key == "easy" || key == "walk" -> "eff"
        key.startsWith("benchmark:") -> "time"
        else -> "pace"
    }

    /** True when a larger value of [measure] is the better run. */
    fun higherIsBetter(measure: String): Boolean = measure != "time"

    /**
     * One run on a chart. [value] is in the measure's own unit: km/h for pace,
     * metres per beat for eff, seconds for time.
     */
    data class Point(val date: String, val week: Int, val value: Double,
                     val outdoor: Boolean, val partial: Boolean, val edited: Boolean)

    data class Series(val key: String, val type: String, val measure: String, val points: List<Point>)

    private fun outdoor(s: TrainingPlan.Session) = s.source.startsWith("outdoor")

    private fun valueOf(measure: String, m: PlanMetrics.Metrics): Double? = when (measure) {
        "eff" -> m.eff
        "time" -> m.sec.takeIf { it > 0 }
        else -> m.kph
    }

    /**
     * Every kind of run the walker has done on this plan, as a series in date
     * order. Kinds with no point are left out; a kind with one point is kept,
     * so the first run of a kind shows where it starts.
     */
    fun series(sessions: List<TrainingPlan.Session>, withOutdoor: Boolean): List<Series> {
        val byKey = LinkedHashMap<String, MutableList<Pair<TrainingPlan.Session, Point>>>()
        for (s in sessions.sortedWith(compareBy({ it.date }, { it.at }))) {
            val m = s.metrics ?: continue
            if (!PlanMetrics.comparable(s, m)) continue
            val bench = m.key.startsWith("benchmark:")
            if (outdoor(s) && !withOutdoor && !bench) continue
            val v = valueOf(measureFor(m.key), m) ?: continue
            byKey.getOrPut(m.key) { mutableListOf() }
                .add(s to Point(s.date, s.week, v, outdoor(s), s.status == "partial", s.edited))
        }
        return byKey.map { (k, l) -> Series(k, l.first().first.metrics!!.type, measureFor(k), l.map { it.second }) }
            .sortedBy { order(it.key) }
    }

    /** Easy first (the spec's headline trend), then reps, tempo, fast, walking, tests. */
    private fun order(key: String): Int = when {
        // Pace at a zone first: the page draws it as its own section.
        PlanMetrics.guidedZone(key) != null -> -1
        key == "easy" -> 0
        key.startsWith("interval:") -> 1
        key == "tempo" -> 2
        key == "fast" -> 3
        key == "walk" -> 4
        else -> 5
    }

    // --- weeks ----------------------------------------------------------------------

    /**
     * One week of the plan. [share] is [TrainingPlan.weekShare], null for a
     * week with nothing to do or one not yet begun; [ahead] for a week that
     * has not begun.
     */
    data class Week(val week: Int, val share: Double?, val done: Int, val asked: Int, val ahead: Boolean)

    private fun isRest(e: PlanData.Entry) = e is PlanData.Entry.Off && e.type == "rest"

    /**
     * Each week's standing, as the calendar shows it. A week in progress
     * counts only its days gone by and today, so Tuesday of a fresh week
     * does not read as 0 % for days still ahead.
     */
    fun weeks(plan: PlanData.Plan, startDay: Long, today: Long, sessions: List<TrainingPlan.Session>): List<Week> =
        plan.weeks.mapIndexed { wi, wk ->
            val w = wi + 1
            val monday = startDay + wi * 7L
            if (monday > today) return@mapIndexed Week(w, null, 0, 0, true)
            var done = 0
            var asked = 0
            wk.days.forEachIndexed { d, day ->
                val date = monday + d
                if (isRest(day.entry) || date > today) return@forEachIndexed
                asked++
                val st = TrainingPlan.dayStatus(day.entry, date, today, sessions.filter { it.week == w && it.weekday == d })
                if (st.status == "done") done++
            }
            Week(w, if (asked == 0) null else done.toDouble() / asked, done, asked, false)
        }

    // --- tests and races ------------------------------------------------------------

    /** A whole test or race: its distance as run, its time, and where. */
    data class Benchmark(val sessionId: String, val date: String, val week: Int, val type: String,
                         val plannedM: Double, val m: Double, val sec: Double, val outdoor: Boolean, val avgHr: Int?)

    fun benchmarks(sessions: List<TrainingPlan.Session>): List<Benchmark> =
        sessions.filter { s ->
            val m = s.metrics
            m != null && m.key.startsWith("benchmark:") && PlanMetrics.comparable(s, m) &&
                (s.actualM ?: 0.0) > 0 && (s.actualSec ?: 0.0) > 0
        }.sortedWith(compareBy({ it.date }, { it.at })).map { s ->
            Benchmark(s.id, s.date, s.week, s.metrics!!.type, s.planned.m, s.actualM!!, s.actualSec!!,
                outdoor(s), s.avgHr)
        }

    // --- the paces a benchmark suggests ---------------------------------------------

    /**
     * New paces from the latest whole test or race not yet answered, or null.
     * Only the latest: an older one the walker passed over is history, and
     * proposing it after a newer one would go backwards. Null too when the
     * proposal is the profile they already have, to the board's 0.1 km/h.
     */
    data class Proposal(val from: Benchmark, val current: TrainingPlan.PaceProfile, val proposed: TrainingPlan.PaceProfile)

    fun proposal(sessions: List<TrainingPlan.Session>, answered: Set<String>,
                 current: TrainingPlan.PaceProfile?): Proposal? {
        current ?: return null
        val b = benchmarks(sessions).lastOrNull() ?: return null
        if (b.sessionId in answered) return null
        val r = TrainingPlan.seedFromRun(b.m, b.sec, current.walk)
        val p = (r as? TrainingPlan.Result.Ok)?.value ?: return null
        if (p.values().zip(current.values()).all { (a, c) -> Math.abs(a - c) < 0.05 }) return null
        return Proposal(b, current, p)
    }

    // --- the report -----------------------------------------------------------------

    /**
     * A kind of run, first against last. [gain] is the share better (0.04 is
     * 4 % better), signed so that positive is always the better run whichever
     * way the measure goes.
     */
    data class Gain(val key: String, val type: String, val measure: String, val first: Point, val last: Point, val gain: Double)

    fun gains(series: List<Series>): List<Gain> = series.filter { it.points.size >= 2 }.map { s ->
        val a = s.points.first()
        val b = s.points.last()
        val g = if (higherIsBetter(s.measure)) (b.value - a.value) / a.value else (a.value - b.value) / a.value
        Gain(s.key, s.type, s.measure, a, b, g)
    }.sortedByDescending { it.gain }

    /**
     * The plan is over once its last day has gone by, or once its last week's
     * race has been run whole (no need to wait for Sunday to see the result).
     */
    fun finished(plan: PlanData.Plan, startDay: Long, today: Long, sessions: List<TrainingPlan.Session>): Boolean {
        if (today >= startDay + plan.weeks.size * 7L) return true
        val last = plan.weeks.size
        return benchmarks(sessions).any { it.week == last && it.type == "race" }
    }

    data class Report(
        val weeks: List<Week>, val done: Int, val asked: Int,
        val partial: Int, val missed: Int, val m: Double, val sec: Double, val runs: Int,
        val benchmarks: List<Benchmark>, val gains: List<Gain>,
    )

    /**
     * The plan from end to end. Adherence counts every day that asked for
     * something, up to today (or the plan's end). Distance and time are the
     * work of every run logged, warm-up and cool-down excluded as always.
     * Gains are from the treadmill and outdoor runs alike, since a report is
     * about the walker, not the machine; tests and races are listed whole.
     */
    fun report(plan: PlanData.Plan, startDay: Long, today: Long, sessions: List<TrainingPlan.Session>): Report {
        // Days up to the plan's end, judged from today: the last day of a plan
        // that is over has gone by, and reads as missed, not as "today".
        val end = Math.min(today, startDay + plan.weeks.size * 7L - 1)
        val ws = weeks(plan, startDay, today, sessions)
        var partial = 0
        var missed = 0
        plan.weeks.forEachIndexed { wi, wk ->
            wk.days.forEachIndexed { d, day ->
                val date = startDay + wi * 7L + d
                if (isRest(day.entry) || date > end) return@forEachIndexed
                when (TrainingPlan.dayStatus(day.entry, date, today, sessions.filter { it.week == wi + 1 && it.weekday == d }).status) {
                    "partial" -> partial++
                    "skipped" -> missed++
                }
            }
        }
        val runs = sessions.filter { it.status == "done" || it.status == "partial" }.filter { it.actualM != null || it.actualSec != null }
        return Report(ws, ws.sumOf { it.done }, ws.sumOf { it.asked }, partial, missed,
            runs.sumOf { it.actualM ?: 0.0 }, runs.sumOf { it.actualSec ?: 0.0 }, runs.size,
            benchmarks(sessions), gains(series(sessions, true)))
    }

    // --- JSON -----------------------------------------------------------------------

    private fun opt(v: Any?) = v ?: JSONObject.NULL

    fun json(p: Point): JSONObject = JSONObject().put("date", p.date).put("week", p.week).put("v", p.value)
        .put("outdoor", p.outdoor).put("partial", p.partial).put("edited", p.edited)

    fun json(s: Series): JSONObject = JSONObject().put("key", s.key).put("type", s.type).put("measure", s.measure)
        .put("points", JSONArray(s.points.map { json(it) }))

    fun json(w: Week): JSONObject = JSONObject().put("week", w.week).put("share", opt(w.share))
        .put("done", w.done).put("asked", w.asked).put("ahead", w.ahead)

    fun json(b: Benchmark): JSONObject = JSONObject().put("id", b.sessionId).put("date", b.date).put("week", b.week)
        .put("type", b.type).put("plannedM", b.plannedM).put("m", b.m).put("sec", b.sec)
        .put("outdoor", b.outdoor).put("avgHr", opt(b.avgHr))

    fun json(g: Gain): JSONObject = JSONObject().put("key", g.key).put("type", g.type).put("measure", g.measure)
        .put("first", json(g.first)).put("last", json(g.last)).put("gain", g.gain)

    fun json(p: Proposal): JSONObject = JSONObject().put("from", json(p.from))
        .put("current", TrainingPlan.json(p.current)).put("proposed", TrainingPlan.json(p.proposed))

    fun json(r: Report): JSONObject = JSONObject()
        .put("weeks", JSONArray(r.weeks.map { json(it) }))
        .put("done", r.done).put("asked", r.asked).put("partial", r.partial).put("missed", r.missed)
        .put("m", r.m).put("sec", r.sec).put("runs", r.runs)
        .put("benchmarks", JSONArray(r.benchmarks.map { json(it) }))
        .put("gains", JSONArray(r.gains.map { json(it) }))
}
