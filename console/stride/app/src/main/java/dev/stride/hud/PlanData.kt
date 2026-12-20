package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * Training Plans as data: the multi-week schedules bundled in
 * `assets/plans/`, read and checked here and nowhere else.
 *
 * The files hold metres and seconds only, never miles. A plan written in
 * miles is converted once, when it is transcribed, to the millimetre, so the
 * console never carries a second unit system that could drift from the first.
 * Display units are the page's business.
 *
 * Bad input is refused rather than repaired, as [Hiit.parse] does. These
 * files ship inside the APK, so a plan that does not parse is a build
 * mistake. `PlanDataTest` runs [validate] over the real folder so the mistake
 * fails the tests rather than reaching a walker.
 *
 * Pure: no Android, no files. [PlanRepository] does the reading.
 */
object PlanData {

    // --- the catalogue's fixed vocabulary -------------------------------------

    /** Every distance, with how many weeks its plans run. */
    val WEEKS_BY_DISTANCE: Map<String, Int> = linkedMapOf(
        "5k" to 8, "10k" to 8, "15k-10mi" to 10, "half" to 12, "marathon" to 18,
    )
    val LEVELS = listOf("beginner", "intermediate", "advanced")
    val FOCUSES = listOf("speed", "endurance")

    // --- bounds: guards against a mistyped number, not training judgements ----

    /** Shortest run or rep worth a day of its own. */
    const val MIN_M = 50.0
    /** Past a marathon: no plan asks more of one day. */
    const val MAX_M = 50_000.0
    const val MIN_S = 10
    /** Six hours: longer than any day in any plan. */
    const val MAX_S = 6 * 3600
    const val MAX_REPS = 30
    const val MAX_NOTE = 80
    /** The longest a rep or its recovery can be and still be a rep. */
    const val MAX_REP_M = 5_000.0
    const val MAX_REP_S = 30 * 60
    /** Steeper than any hill rep a plan asks for; the board's own range still clamps it. */
    const val MAX_REP_GRADE = 15.0

    // --- model ----------------------------------------------------------------

    /** A rep's length, or its recovery's: a distance or a time, never both. */
    data class Amount(val meters: Double?, val sec: Int?)

    /**
     * One day's prescription. Steady covers easy, fast and long, which differ
     * only in the pace they are run at; that pace comes from the walker's own
     * profile, not from the plan.
     */
    sealed class Entry {
        abstract val type: String

        data class Steady(override val type: String, val meters: Double?, val sec: Int?) : Entry()
        /**
         * Not in the spec's list. The first plan transcribed has long walks,
         * and folding them into `easy` would set the belt to a run pace.
         */
        data class Walk(val sec: Int) : Entry() { override val type = "walk" }
        /**
         * [workGrade] is the incline of each rep, in percent; 0 is flat. Not
         * in the spec's list: hill reps (owner, 20 Dec 2026) climb at 5% and
         * recover flat, so only the rep carries a grade.
         */
        data class Interval(val reps: Int, val work: Amount, val recover: Amount,
                            val workGrade: Double = 0.0) : Entry() {
            override val type = "interval"
        }
        data class Tempo(val easySec: Int, val fastSec: Int, val coolSec: Int) : Entry() {
            override val type = "tempo"
        }
        /** A test or a race: the benchmarks the pace profile is updated from. */
        data class Benchmark(override val type: String, val meters: Double) : Entry()
        /** Rest, strength or cross-training: shown and checked off, never measured. */
        data class Off(override val type: String) : Entry()

        /** Run on a belt or a road, and so counted as a run. */
        val isRun: Boolean get() = this is Steady || this is Interval || this is Tempo || this is Benchmark
    }

    data class Day(val entry: Entry, val note: String)
    data class Week(val week: Int, val days: List<Day>)

    data class Plan(
        val id: String, val version: Int, val distance: String, val level: String,
        val focus: String?, val weeks: List<Week>,
    )

    data class IndexEntry(
        val id: String, val distance: String, val level: String, val focus: String?,
        val weeks: Int, val runsPerWeek: Int, val longestM: Double, val version: Int,
        val summary: String,
    )

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Bad(val why: String) : Result<Nothing>()
    }

    private class Refused(why: String) : Exception(why)
    private fun refuse(why: String): Nothing = throw Refused(why)

    // --- parsing ----------------------------------------------------------------

    private val SHORT = mapOf("5k" to "5K", "10k" to "10K", "15k-10mi" to "15K", "half" to "Half", "marathon" to "Marathon")
    private val DOW = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    /**
     * A plan day's name in History and on the HUD, week first so the part
     * that changes survives being cut short: "Wk 3 Tue · 5K Beginner".
     */
    fun dayName(p: Plan, week: Int, weekday: Int): String =
        "Wk $week ${DOW.getOrElse(weekday) { "" }} · ${title(p.distance, p.level, p.focus)}".take(Hiit.MAX_NAME)

    /** "5K Beginner", "Marathon Beginner Speed": a plan's name, short. */
    fun title(distance: String, level: String, focus: String?): String {
        fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
        return listOfNotNull(SHORT[distance] ?: distance, cap(level), focus?.let(::cap)).joinToString(" ")
    }

    /** The id the catalogue gives a plan: `5k-beginner`, `half-advanced`, `marathon-beginner-speed`. */
    fun idFor(distance: String, level: String, focus: String?): String =
        listOf(distance, level, focus).filterNotNull().joinToString("-")

    fun parseIndex(arr: JSONArray): Result<List<IndexEntry>> = guard {
        (0 until arr.length()).map { i ->
            val o = arr.optJSONObject(i) ?: refuse("index entry ${i + 1} is not an object")
            val e = IndexEntry(
                id = str(o, "id"), distance = str(o, "distance"), level = str(o, "level"),
                focus = focus(o), weeks = o.optInt("weeks", 0), runsPerWeek = o.optInt("runsPerWeek", 0),
                longestM = o.optDouble("longest", Double.NaN), version = o.optInt("version", 0),
                summary = o.optString("summary", "").trim(),
            )
            catalogue(e.id, e.distance, e.level, e.focus)
            if (e.weeks < 1) refuse("${e.id}: weeks must be positive")
            if (e.runsPerWeek !in 1..7) refuse("${e.id}: runsPerWeek must be 1 to 7")
            if (!meters(e.longestM)) refuse("${e.id}: longest is out of range")
            if (e.version < 1) refuse("${e.id}: version must be positive")
            if (e.summary.isEmpty()) refuse("${e.id}: no summary")
            e
        }
    }

    fun parsePlan(o: JSONObject): Result<Plan> = guard {
        val id = str(o, "id")
        val distance = str(o, "distance")
        val level = str(o, "level")
        val focus = focus(o)
        catalogue(id, distance, level, focus)
        val version = o.optInt("version", 0)
        if (version < 1) refuse("$id: version must be positive")
        val wj = o.optJSONArray("weeks") ?: refuse("$id: no weeks")
        val weeks = (0 until wj.length()).map { i ->
            val w = wj.optJSONObject(i) ?: refuse("$id: week ${i + 1} is not an object")
            val n = w.optInt("week", 0)
            if (n != i + 1) refuse("$id: week ${i + 1} is numbered $n")
            val dj = w.optJSONArray("days") ?: refuse("$id week $n: no days")
            // Monday to Sunday, always all seven: a calendar with a missing
            // day would quietly shift every later day by one.
            if (dj.length() != 7) refuse("$id week $n: ${dj.length()} days, not 7")
            Week(n, (0 until 7).map { d ->
                val dayJ = dj.optJSONObject(d) ?: refuse("$id week $n day ${d + 1}: not an object")
                try { day(dayJ) } catch (e: Refused) { refuse("$id week $n day ${d + 1}: ${e.message}") }
            })
        }
        if (weeks.isEmpty()) refuse("$id: no weeks")
        Plan(id, version, distance, level, focus, weeks)
    }

    private fun day(j: JSONObject): Day {
        val note = j.optString("note", "").trim()
        if (note.length > MAX_NOTE) refuse("the note is longer than $MAX_NOTE characters")
        val type = j.optString("type", "")
        val entry = when (type) {
            "easy", "fast", "long" -> {
                val m = optMeters(j, "distance_m")
                val s = optSec(j, "duration_s", MAX_S)
                if ((m == null) == (s == null)) refuse("$type needs distance_m or duration_s, not both")
                Entry.Steady(type, m, s)
            }
            "walk" -> Entry.Walk(optSec(j, "duration_s", MAX_S) ?: refuse("walk needs duration_s"))
            "interval" -> {
                val reps = j.optInt("reps", 0)
                if (reps !in 1..MAX_REPS) refuse("reps must be 1 to $MAX_REPS")
                // Absent is flat, so every interval written before hills had a grade reads as it did.
                val grade = j.optDouble("work_grade", 0.0)
                if (grade.isNaN() || grade < 0 || grade > MAX_REP_GRADE) refuse("work_grade must be 0 to $MAX_REP_GRADE")
                Entry.Interval(reps, amount(j, "work"), amount(j, "recover"), grade)
            }
            "tempo" -> Entry.Tempo(
                optSec(j, "easy_s", MAX_S) ?: refuse("tempo needs easy_s"),
                optSec(j, "fast_s", MAX_S) ?: refuse("tempo needs fast_s"),
                optSec(j, "cool_s", MAX_S) ?: refuse("tempo needs cool_s"),
            )
            "test", "race" -> Entry.Benchmark(type, optMeters(j, "distance_m") ?: refuse("$type needs distance_m"))
            "strength", "crosstrain", "rest" -> Entry.Off(type)
            else -> refuse("unknown type \"$type\"")
        }
        return Day(entry, note)
    }

    private fun amount(j: JSONObject, part: String): Amount {
        val m = optMeters(j, "${part}_m")
        if (m != null && m > MAX_REP_M) refuse("${part}_m is longer than a rep")
        val s = optSec(j, "${part}_s", MAX_REP_S)
        if ((m == null) == (s == null)) refuse("interval needs ${part}_m or ${part}_s, not both")
        return Amount(m, s)
    }

    /** Absent is null; present must be a sane distance. */
    private fun optMeters(j: JSONObject, key: String): Double? {
        if (!j.has(key) || j.isNull(key)) return null
        val v = j.optDouble(key, Double.NaN)
        if (!meters(v)) refuse("$key is out of range")
        return v
    }

    private fun optSec(j: JSONObject, key: String, max: Int): Int? {
        if (!j.has(key) || j.isNull(key)) return null
        // optInt would truncate 90.5 to 90 without a word; a fraction is a typo.
        val v = j.optDouble(key, Double.NaN)
        if (v.isNaN() || v != Math.floor(v) || v < MIN_S || v > max) refuse("$key is out of range")
        return v.toInt()
    }

    private fun meters(v: Double) = !v.isNaN() && v >= MIN_M && v <= MAX_M

    private fun str(o: JSONObject, key: String): String =
        o.optString(key, "").trim().ifEmpty { refuse("no $key") }

    private fun focus(o: JSONObject): String? =
        if (!o.has("focus") || o.isNull("focus")) null else o.optString("focus", "").trim().ifEmpty { null }

    /** The id must say what the fields say, from the fixed vocabulary. */
    private fun catalogue(id: String, distance: String, level: String, focus: String?) {
        if (distance !in WEEKS_BY_DISTANCE) refuse("$id: unknown distance \"$distance\"")
        if (level !in LEVELS) refuse("$id: unknown level \"$level\"")
        if (focus != null && focus !in FOCUSES) refuse("$id: unknown focus \"$focus\"")
        if (id != idFor(distance, level, focus)) refuse("$id: the id does not match its distance, level and focus")
    }

    private inline fun <T> guard(f: () -> T): Result<T> =
        try { Result.Ok(f()) } catch (e: Refused) { Result.Bad(e.message ?: "refused") }

    fun json(e: IndexEntry): JSONObject = JSONObject()
        .put("id", e.id).put("distance", e.distance).put("level", e.level)
        .put("focus", e.focus ?: JSONObject.NULL).put("weeks", e.weeks)
        .put("runsPerWeek", e.runsPerWeek).put("longest", e.longestM)
        .put("version", e.version).put("summary", e.summary)

    // --- figures the index advertises -------------------------------------------

    /** The most run days in any one week. */
    fun runsPerWeek(p: Plan): Int = p.weeks.maxOf { w -> w.days.count { it.entry.isRun } }

    /**
     * The longest single run by distance, for the plan-pick screen. Tests and
     * races are left out: "longest" tells somebody choosing a plan what the
     * training asks of them, and the race is the point, not the training.
     */
    fun longestM(p: Plan): Double = p.weeks.flatMap { it.days }.mapNotNull {
        (it.entry as? Entry.Steady)?.meters
    }.maxOrNull() ?: 0.0

    /**
     * Everything wrong between the index and the plan files, or an empty list.
     * The index is what the pick screen shows before a plan is opened, so it
     * must not promise a plan the file does not hold.
     */
    fun validate(index: List<IndexEntry>, plans: List<Plan>): List<String> {
        val out = ArrayList<String>()
        val ids = index.map { it.id }
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "$it: listed twice in the index" }
        plans.map { it.id }.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "$it: two plan files" }
        for (p in plans) if (p.id !in ids) out += "${p.id}: a plan file with no index entry"
        for (e in index) {
            val p = plans.firstOrNull { it.id == e.id }
            if (p == null) { out += "${e.id}: in the index but no plan file"; continue }
            if (p.version != e.version) out += "${e.id}: index version ${e.version}, file ${p.version}"
            if (p.distance != e.distance || p.level != e.level || p.focus != e.focus)
                out += "${e.id}: index and file disagree on distance, level or focus"
            if (p.weeks.size != e.weeks) out += "${e.id}: index says ${e.weeks} weeks, file has ${p.weeks.size}"
            val want = WEEKS_BY_DISTANCE[e.distance]
            if (want != null && e.weeks != want) out += "${e.id}: a ${e.distance} plan runs $want weeks, not ${e.weeks}"
            if (runsPerWeek(p) != e.runsPerWeek) out += "${e.id}: index says ${e.runsPerWeek} runs a week, file has ${runsPerWeek(p)}"
            if (Math.abs(longestM(p) - e.longestM) > 0.0005)
                out += "${e.id}: index says longest ${e.longestM} m, file has ${longestM(p)} m"
        }
        return out
    }
}
