package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a plan session measured, and how it compares with the last one like it.
 *
 * Worked out once, when the session is logged, from the phases' own edges
 * (exact: the board's distance and the run's clock at each phase change) and
 * the walk's heart-rate trace (bucketed, 5 s and up). Stored with the session,
 * so a comparison never has to read a trace file back, and an old trace
 * thinned out of History still leaves its session's figures.
 *
 * **Warm-up and cool-down count for nothing** (the owner's rule): the
 * segments a session holds are the work alone.
 *
 * **Like with like** (spec, Training Plans §8):
 *  - intervals are compared by their work rep (400 m with 400 m, 90 s with 90 s)
 *  - tempo runs by the tempo part alone: the hold at the peak, not the
 *    build and ease either side, which run at paces set by the ramp
 *  - easy, long and walking days by efficiency, metres per heartbeat, which
 *    holds still as the pace moves a little
 *  - tests and races by their distance
 * A session off its planned incline is left out, since hill and flat are not
 * the same run: flat days must stay flat, and a hill day's reps must hold
 * the hill (its key carries the grade, so hills meet only hills). A swapped session is left out too: it ran the walker's
 * own workout, so its phases are not the plan's. A missing pulse is missing,
 * never 0, and leaves out only the figures that need it.
 *
 * Pure, pinned by PlanMetricsTest.
 */
object PlanMetrics {

    /**
     * A guided run counts on its zone's chart only with a pulse for this
     * share of its work: pace at a heart rate is nothing without the rate.
     */
    const val GUIDED_HR_SHARE = 0.80

    /** Seconds of another mode a segment can carry and still be one mode: frame rounding. */
    const val MODE_SLACK_SEC = 1.0

    /** A segment is on its planned incline when its mean grade is within this of it. */
    const val FLAT_GRADE = 0.5

    /** Recovery is read over the first minute of a rest... */
    const val RECOVERY_SEC = 60.0
    /** ...from rests at least this long; a 30 s jog says little about it. */
    const val MIN_REST_SEC = 45.0

    /**
     * The figures of one session. Every field may be null: what was not
     * measured, or does not apply to the day.
     *
     * @param kph      the work's speed: the reps' for intervals, the tempo
     *                 part's for a tempo run, the whole run's otherwise
     * @param eff      metres per heartbeat over the whole work
     * @param reps     each work rep's seconds, in order
     * @param spread   slowest rep less fastest, seconds
     * @param recovery mean pulse drop over the first minute of each rest
     * @param flat     every segment within [FLAT_GRADE] of its planned grade
     *                 (the reps' for a hill day, 0 for the rest); null
     *                 outdoors, where the console cannot know. Named for
     *                 v1, when every plan day was flat, and stored so.
     */
    data class Metrics(
        val key: String, val type: String, val source: String,
        val sec: Double, val m: Double?,
        val kph: Double?, val avgHr: Int?, val peakHr: Int?, val eff: Double?,
        val reps: List<Double> = emptyList(), val spread: Double? = null,
        val recovery: Double? = null, val flat: Boolean? = null,
        /** On a guided key: the whole work was steered, with a pulse for
         *  [GUIDED_HR_SHARE] of it, at the one zone its key names. Null on
         *  any other key. */
        val guided: Boolean? = null,
    )

    /**
     * The kind a day's runs steered at a zone are kept under (HR targets):
     * its own kind, with long runs apart from easy ones (a long run's pace
     * at a zone falls as it goes on). "" for a day the ZONE control is not
     * offered on (PlanWorkout.steerable).
     */
    fun steerBase(e: PlanData.Entry): String = when {
        !PlanWorkout.steerable(e) -> ""
        e is PlanData.Entry.Steady && e.type == "long" -> "long"
        else -> keyFor(e)
    }

    /**
     * The key for a run steered at [zone]: easy:z2, long:z2, fast:z3,
     * walk:z1. Kept apart from the fixed key, so pace at a heart rate never
     * meets pace at a set speed. "" when [base] is.
     */
    fun guidedKey(base: String, zone: Int): String = if (base.isEmpty()) "" else "$base:z$zone"

    /** The zone of a guided key, or null for any other. */
    fun guidedZone(key: String): Int? = Regex(":z([1-5])$").find(key)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * One mode for a segment from its seconds in each, or "mixed" when more
     * than one has more than [MODE_SLACK_SEC]. "fixed" with no seconds.
     */
    fun modeOf(fixed: Double, guided: Double, manual: Double, lost: Double): String {
        val by = listOf("fixed" to fixed, "guided" to guided, "manual" to manual, "lost" to lost)
        val real = by.filter { it.second > MODE_SLACK_SEC }
        return when (real.size) {
            0 -> by.maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first ?: "fixed"
            1 -> real[0].first
            else -> "mixed"
        }
    }

    /**
     * The comparison key for a plan day: the day's type, and for intervals
     * the work rep. Empty for a day that is not run.
     */
    fun keyFor(e: PlanData.Entry): String = when (e) {
        is PlanData.Entry.Steady -> if (e.type == "fast") "fast" else "easy"
        is PlanData.Entry.Walk -> "walk"
        is PlanData.Entry.Interval -> "interval:" +
            (e.work.meters?.let { "${Math.round(it)}m" } ?: "${e.work.sec}s") + gradeTag(e.workGrade)
        is PlanData.Entry.Tempo -> "tempo"
        is PlanData.Entry.Benchmark -> "benchmark:${Math.round(e.meters)}m"
        is PlanData.Entry.Off -> ""
    }

    /** "@5%" for a hill rep, "" on the flat: the key keeps hill and flat reps apart. */
    private fun gradeTag(g: Double): String =
        if (g <= 0.0) "" else "@" + (if (g == Math.floor(g)) g.toLong().toString() else g.toString()) + "%"

    /** The reps' planned grade from a key, 0 when it has none. */
    fun workGrade(key: String): Double =
        Regex("@([0-9.]+)%$").find(key)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    /** What a phase is for, from the name PlanWorkout gives it. A phase renamed on the editor counts as steady running. */
    fun role(label: String): String = when (label) {
        "Rep" -> "work"
        "Recover" -> "rest"
        "Tempo" -> "tempo"
        "Ease off" -> "ease"
        else -> "steady"
    }

    // --- the trace ------------------------------------------------------------------

    private fun bucket(trace: List<HrTrace.Sample>): Double =
        if (trace.size >= 2) (trace[1].at - trace[0].at).takeIf { it > 0 } ?: 5.0 else 5.0

    /** Samples inside [from, to): those whose bucket starts there. */
    private fun within(trace: List<HrTrace.Sample>, from: Double, to: Double) =
        trace.filter { it.at >= from - 1e-6 && it.at < to - 1e-6 }

    /** The pulse in the bucket holding [t], or null with no reading there. */
    private fun hrAt(trace: List<HrTrace.Sample>, t: Double): Int? {
        val b = bucket(trace)
        return trace.firstOrNull { t >= it.at - 1e-6 && t < it.at + b - 1e-6 }?.bpm?.takeIf { it > 0 }
    }

    private fun hr(samples: List<HrTrace.Sample>): Pair<Int?, Int?> {
        val read = samples.filter { it.bpm > 0 }
        if (read.isEmpty()) return null to null
        return Math.round(read.sumOf { it.bpm }.toDouble() / read.size).toInt() to read.maxOf { it.bpm }
    }

    private fun flatOf(segs: List<TrainingPlan.Segment>, trace: List<HrTrace.Sample>, repGrade: Double): Boolean? {
        var any = false
        for (s in segs) {
            val g = within(trace, s.startSec, s.endSec)
            if (g.isEmpty()) continue
            any = true
            val want = if (role(s.label) == "work") repGrade else 0.0
            if (Math.abs(g.sumOf { it.grade } / g.size - want) > FLAT_GRADE) return false
        }
        return if (any) true else null
    }

    /** Metres per heartbeat: metres a minute over beats a minute. */
    private fun eff(kph: Double?, hr: Int?): Double? =
        if (kph == null || hr == null || hr <= 0 || kph <= 0) null else kph * 1000.0 / 60.0 / hr

    private fun kph(m: Double, sec: Double): Double? = if (sec > 0 && m > 0) m / sec * 3.6 else null

    // --- measuring ------------------------------------------------------------------

    /** A treadmill session, from its [segments] and the walk's [trace]. */
    fun ofTreadmill(key: String, type: String, segments: List<TrainingPlan.Segment>,
                    trace: List<HrTrace.Sample>): Metrics {
        val sec = segments.sumOf { it.endSec - it.startSec }
        val m = segments.sumOf { it.endM - it.startM }
        val flat = flatOf(segments, trace, workGrade(key))
        fun over(segs: List<TrainingPlan.Segment>) = segs.flatMap { within(trace, it.startSec, it.endSec) }
        return when {
            key.startsWith("interval:") -> {
                val work = segments.filter { role(it.label) == "work" }
                val reps = work.map { it.endSec - it.startSec }
                val (avg, peak) = hr(over(work))
                val drops = segments.filter { role(it.label) == "rest" && it.endSec - it.startSec >= MIN_REST_SEC }
                    .mapNotNull { r ->
                        val a = hrAt(trace, r.startSec)
                        val b = hrAt(trace, r.startSec + Math.min(RECOVERY_SEC, r.endSec - r.startSec) - 1e-3)
                        if (a != null && b != null) (a - b).toDouble() else null
                    }
                Metrics(key, type, "treadmill", sec, m,
                    kph(work.sumOf { it.endM - it.startM }, reps.sum()), avg, peak, null,
                    reps = reps, spread = if (reps.size >= 2) reps.maxOrNull()!! - reps.minOrNull()!! else null,
                    recovery = if (drops.isEmpty()) null else drops.average(), flat = flat)
            }
            key == "tempo" -> {
                val t = segments.filter { role(it.label) == "tempo" }
                val (avg, peak) = hr(over(t))
                Metrics(key, type, "treadmill", sec, m,
                    kph(t.sumOf { it.endM - it.startM }, t.sumOf { it.endSec - it.startSec }), avg, peak, null, flat = flat)
            }
            guidedZone(key) != null -> {
                // Pace at a zone: the board's metres over the run's seconds,
                // measured, never the prescribed speed. It counts only when
                // the whole work was steered and the pulse was there for it.
                val (avg, peak) = hr(over(segments))
                val whole = segments.isNotEmpty() && segments.all { it.mode == "guided" } &&
                    sec > 0 && segments.sumOf { it.validHrSec } >= GUIDED_HR_SHARE * sec
                Metrics(key, type, "treadmill", sec, m, kph(m, sec), avg, peak, null, flat = flat, guided = whole)
            }
            else -> {
                val (avg, peak) = hr(over(segments))
                val k = kph(m, sec)
                Metrics(key, type, "treadmill", sec, m, k, avg, peak,
                    if (key == "easy" || key == "walk") eff(k, avg) else null, flat = flat)
            }
        }
    }

    /**
     * An outdoor session, from what was typed. Its rep times are its reps;
     * a tempo part with no distance of its own has no pace to give.
     */
    fun ofOutdoor(key: String, type: String, m: Double, sec: Double, avgHr: Int?,
                  repSecs: List<Double?>): Metrics {
        val reps = repSecs.filterNotNull()
        val k = kph(m, sec)
        return when {
            key.startsWith("interval:") -> Metrics(key, type, "outdoor", sec, m, null, avgHr, null, null,
                reps = reps, spread = if (reps.size >= 2) reps.maxOrNull()!! - reps.minOrNull()!! else null)
            key == "tempo" -> Metrics(key, type, "outdoor", sec, m, null, avgHr, null, null)
            else -> Metrics(key, type, "outdoor", sec, m, k, avgHr, null,
                if (key == "easy" || key == "walk") eff(k, avgHr) else null)
        }
    }

    // --- comparing ------------------------------------------------------------------

    /** May [s] stand in a comparison at all? */
    fun comparable(s: TrainingPlan.Session, m: Metrics?): Boolean =
        m != null && m.key.isNotEmpty() && !s.swapped && m.flat != false &&
            // Pace at a zone only from a run steered the whole way, pulse on.
            (guidedZone(m.key) == null || m.guided == true) &&
            // A test or race is a time over a distance: only a whole one says anything.
            (!m.key.startsWith("benchmark:") || s.status == "done")

    /**
     * One line of a comparison. [k] says how the page shows it and which way
     * is better: pace (km/h, higher), hr (lower, at the same work), eff
     * (higher), spread (lower), recovery (higher), time (lower).
     */
    data class Row(val k: String, val label: String, val now: Double, val then: Double)

    fun rows(now: Metrics, then: Metrics): List<Row> {
        val out = mutableListOf<Row>()
        fun add(k: String, label: String, a: Double?, b: Double?) { if (a != null && b != null) out.add(Row(k, label, a, b)) }
        fun d(i: Int?) = i?.toDouble()
        when {
            now.key.startsWith("interval:") -> {
                add("pace", "Rep pace", now.kph, then.kph)
                add("spread", "Slowest rep less fastest", now.spread, then.spread)
                add("hr", "Heart rate on the reps", d(now.avgHr), d(then.avgHr))
                add("recovery", "Drop in the first minute of rest", now.recovery, then.recovery)
            }
            now.key == "tempo" -> {
                add("pace", "Tempo pace", now.kph, then.kph)
                add("hr", "Heart rate on the tempo", d(now.avgHr), d(then.avgHr))
            }
            now.key.startsWith("benchmark:") -> {
                add("time", "Time", now.sec, then.sec)
                add("pace", "Pace", now.kph, then.kph)
                add("hr", "Average heart rate", d(now.avgHr), d(then.avgHr))
            }
            else -> {
                add("pace", "Pace", now.kph, then.kph)
                add("hr", "Average heart rate", d(now.avgHr), d(then.avgHr))
                add("eff", "Metres per heartbeat", now.eff, then.eff)
            }
        }
        return out
    }

    /**
     * The last session before [now] (by when it was logged) that can be
     * compared with it: same key, and comparable. Null when there is none,
     * which is the first of its kind.
     */
    fun previous(now: TrainingPlan.Session, all: List<TrainingPlan.Session>): TrainingPlan.Session? {
        val key = now.metrics?.key ?: return null
        return all.filter { it.id != now.id && it.at < now.at && it.metrics?.key == key && comparable(it, it.metrics) }
            .maxByOrNull { it.at }
    }

    /**
     * [now] against the last session like it, for the page: `{key, type,
     * then: {date, daysAgo, source}, rows: [{k, label, now, then}], reps:
     * {now, then}}`, numbers raw (km/h, bpm, seconds) for the page to put in
     * the walker's units. Null when there is nothing to compare with, or
     * nothing both sessions measured.
     */
    fun compareJson(now: TrainingPlan.Session, all: List<TrainingPlan.Session>, today: Long?): JSONObject? {
        val m = now.metrics ?: return null
        if (!comparable(now, m)) return null
        val prev = previous(now, all) ?: return null
        val p = prev.metrics ?: return null
        val rows = rows(m, p)
        if (rows.isEmpty()) return null
        val then = TrainingPlan.epochDay(prev.date)
        return JSONObject().put("key", m.key).put("type", m.type)
            .put("then", JSONObject().put("date", prev.date).put("source", prev.source)
                .put("daysAgo", if (then != null && today != null) today - then else JSONObject.NULL))
            .put("rows", JSONArray(rows.map {
                JSONObject().put("k", it.k).put("label", it.label).put("now", it.now).put("then", it.then)
            }))
            .put("reps", JSONObject().put("now", JSONArray(m.reps)).put("then", JSONArray(p.reps)))
    }

    // --- JSON -----------------------------------------------------------------------

    fun json(m: Metrics): JSONObject {
        fun opt(v: Any?) = v ?: JSONObject.NULL
        return JSONObject().put("key", m.key).put("type", m.type).put("source", m.source)
            .put("sec", m.sec).put("m", opt(m.m)).put("kph", opt(m.kph))
            .put("avgHr", opt(m.avgHr)).put("peakHr", opt(m.peakHr)).put("eff", opt(m.eff))
            .put("reps", JSONArray(m.reps)).put("spread", opt(m.spread))
            .put("recovery", opt(m.recovery)).put("flat", opt(m.flat))
            .put("guided", opt(m.guided))
    }

    fun parse(o: JSONObject?): Metrics? {
        o ?: return null
        fun d(k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.optDouble(k, Double.NaN).takeIf { !it.isNaN() }
        fun i(k: String): Int? = if (!o.has(k) || o.isNull(k)) null else o.optInt(k)
        val r = o.optJSONArray("reps")
        val key = o.optString("key", "")
        if (key.isEmpty()) return null
        return Metrics(key, o.optString("type", ""), o.optString("source", ""), d("sec") ?: 0.0, d("m"),
            d("kph"), i("avgHr"), i("peakHr"), d("eff"),
            reps = if (r == null) emptyList() else (0 until r.length()).map { r.optDouble(it) },
            spread = d("spread"), recovery = d("recovery"),
            flat = if (!o.has("flat") || o.isNull("flat")) null else o.optBoolean("flat"),
            guided = if (!o.has("guided") || o.isNull("guided")) null else o.optBoolean("guided"))
    }
}
