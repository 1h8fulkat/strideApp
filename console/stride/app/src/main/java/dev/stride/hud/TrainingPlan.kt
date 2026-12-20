package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A walker's place in a Training Plan: which plan, when it started, and the
 * paces their runs are set at.
 *
 * **Per person, never for a guest.** A guest has not agreed to be remembered
 * (see [Settings.Person]), and a plan is weeks of remembering. Every bridge
 * call that reaches here has already refused a walker with no Person.
 *
 * **Dates are calendar days, not instants.** A plan day is "Tuesday of week
 * 3", whatever the time zone, so dates are held as epoch days (days since
 * 1970-01-01) and written as `yyyy-MM-dd`. The arithmetic below is the plain
 * civil-calendar conversion: Calendar would bring a time zone into a test that
 * has no business with one, and java.time needs API 26 on a console that is 24.
 *
 * Pure apart from [Store]'s file access, so the rules are pinned by
 * TrainingPlanTest rather than walked.
 */
object TrainingPlan {

    /** How far ahead a plan can be put. A year is past any race anybody enters for. */
    const val MAX_AHEAD_DAYS = 366

    /** Any pace outside this is a typo, not a training choice. Hiit caps the belt at the same figure. */
    const val MIN_KPH = 1.0
    val MAX_KPH = Hiit.MAX_KPH

    /**
     * The distances a recent race can be entered for, in metres: a mile, 5k,
     * 10k, half and full marathon.
     */
    val RACE_DISTANCES_M = listOf(1609.344, 5000.0, 10000.0, 21097.5, 42195.0)

    /**
     * One walker's plan. [startDate] is always the Monday of week 1, whether
     * it was chosen directly or counted back from [raceDate].
     *
     * Pinned to [planVersion]: a plan file revised later does not move
     * somebody halfway through the old one.
     */
    data class Enrollment(
        val planId: String,
        val planVersion: Int,
        val startDate: String,
        val raceDate: String?,
        val status: String,
    )

    /**
     * Speeds in km/h for each kind of run. Easy, fast, tempo, interval and
     * recovery are the spec's. Walk is ours: plans have walking days, which
     * need a walking speed and not a run's.
     *
     * Each value is the walker's to change. Each is still clamped to the
     * board when it is run (see [Hiit.expand]).
     */
    data class PaceProfile(
        val easy: Double, val fast: Double, val tempo: Double,
        val interval: Double, val recovery: Double, val walk: Double,
    ) {
        fun values() = listOf(easy, fast, tempo, interval, recovery, walk)
    }

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Bad(val why: String) : Result<Nothing>()
    }

    // --- calendar arithmetic ------------------------------------------------------

    /**
     * `yyyy-MM-dd` to an epoch day, or null. Strict: "2026-02-30" is refused,
     * not rolled into March, the mistake SimpleDateFormat's leniency makes
     * (see [HrZones.ageOn]).
     */
    fun epochDay(iso: String?): Long? {
        val m = Regex("""(\d{4})-(\d{2})-(\d{2})""").matchEntire(iso?.trim() ?: return null) ?: return null
        val (y, mo, d) = m.destructured.toList().map { it.toInt() }
        if (mo !in 1..12 || d < 1 || d > daysIn(y, mo)) return null
        return civilToDays(y, mo, d)
    }

    fun iso(day: Long): String {
        val (y, m, d) = daysToCivil(day)
        return "%04d-%02d-%02d".format(y, m, d)
    }

    /** 0 for Monday through 6 for Sunday. 1970-01-01 was a Thursday. */
    fun weekday(day: Long): Int = Math.floorMod(day + 3, 7L).toInt()

    fun mondayOf(day: Long): Long = day - weekday(day)

    private fun leap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    private fun daysIn(y: Int, m: Int) = when (m) { 2 -> if (leap(y)) 29 else 28; 4, 6, 9, 11 -> 30; else -> 31 }

    // The usual era-based conversion between a proleptic Gregorian date and
    // days since 1970-01-01, exact over any year a treadmill will see.
    private fun civilToDays(y0: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = Math.floorDiv(y, 400)
        val yoe = y - era * 400
        val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era.toLong() * 146097 + doe - 719468
    }

    private fun daysToCivil(z0: Long): Triple<Int, Int, Int> {
        val z = z0 + 719468
        val era = Math.floorDiv(z, 146097L)
        val doe = (z - era * 146097).toInt()
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era.toInt() * 400 + if (m <= 2) 1 else 0
        return Triple(y, m, d)
    }

    // --- enrolment ------------------------------------------------------------------

    /**
     * The Monday week 1 starts on. With a race date, the race falls in the
     * plan's last week, so week 1 is that many weeks before the race week's
     * Monday. The race itself is the plan's last day whatever weekday it
     * falls on; matching the two is step 4's business, when days can move.
     */
    fun weekOneMonday(raceDay: Long, weeks: Int): Long = mondayOf(raceDay) - (weeks - 1) * 7L

    /**
     * Put somebody on [plan], starting [startIso] (a Monday) or counting back
     * from [raceIso]: exactly one of the two.
     *
     * Starting this week is allowed even on a Thursday: the days already
     * gone are simply missed, which is what the calendar will show. Starting
     * earlier than this week is refused, because it would only be a way to
     * mark weeks of training as skipped before doing any. A race close
     * enough that week 1 is already past is accepted: the walker joins the
     * plan where it has got to.
     */
    fun enroll(plan: PlanData.IndexEntry, today: Long, startIso: String?, raceIso: String?): Result<Enrollment> {
        val hasStart = !startIso.isNullOrBlank()
        val hasRace = !raceIso.isNullOrBlank()
        if (hasStart == hasRace) return Result.Bad("choose a start date or a race date")
        if (hasStart) {
            val start = epochDay(startIso) ?: return Result.Bad("the start date is not a date")
            if (weekday(start) != 0) return Result.Bad("a plan starts on a Monday")
            if (start < mondayOf(today)) return Result.Bad("the start date is in an earlier week")
            if (start > today + MAX_AHEAD_DAYS) return Result.Bad("the start date is more than a year away")
            return Result.Ok(Enrollment(plan.id, plan.version, iso(start), null, "active"))
        }
        val race = epochDay(raceIso) ?: return Result.Bad("the race date is not a date")
        if (race < today) return Result.Bad("the race date has passed")
        val start = weekOneMonday(race, plan.weeks)
        if (start > today + MAX_AHEAD_DAYS) return Result.Bad("the plan would start more than a year away")
        return Result.Ok(Enrollment(plan.id, plan.version, iso(start), iso(race), "active"))
    }

    /**
     * A plan day being run, carried with the workout until it is recorded.
     *
     * @param edited   the walker changed the built workout before starting
     * @param swapped  the walker ran one of their own saved workouts instead
     * @param teaches  may the run teach the HR model (D-3); never when edited
     *                 or swapped, since nothing then says the run was steady
     */
    data class Run(
        val personId: String, val planId: String, val planVersion: Int,
        val week: Int, val weekday: Int,
        val edited: Boolean, val swapped: Boolean, val teaches: Boolean,
    )

    /** Which plan day [day] is: week from 1, weekday 0 (Monday) to 6. */
    data class PlanDay(val week: Int, val weekday: Int)

    /** Null before week 1 and after the last week. */
    fun dayFor(e: Enrollment, weeks: Int, day: Long): PlanDay? {
        val start = epochDay(e.startDate) ?: return null
        if (day < start) return null
        val idx = day - start
        val week = (idx / 7).toInt() + 1
        if (week > weeks) return null
        return PlanDay(week, (idx % 7).toInt())
    }

    // --- pace profile ---------------------------------------------------------------

    /**
     * Riegel's exponent: race time grows a little faster than distance. Used
     * only to carry a race at one distance to an equivalent 5k, so every seed
     * is worked from the same anchor.
     */
    private const val RIEGEL = 1.06

    /**
     * Each pace as a share of the walker's 5k race speed. These are round
     * starting points, not a training method: a profile seeded from them is
     * shown to the walker before it is used, and every figure can be changed.
     * Faster than 5k pace for short reps, a little slower for the fast days,
     * near half-marathon pace for tempo, and comfortably slower for easy and
     * long running.
     */
    private const val INTERVAL_SHARE = 1.03
    private const val FAST_SHARE = 0.95
    private const val TEMPO_SHARE = 0.90
    private const val EASY_SHARE = 0.78
    private const val RECOVERY_SHARE = 0.70
    /** A brisk walk. Not from the race, which says nothing about walking. */
    const val WALK_KPH = 5.0

    /** Slowest and fastest a race can be entered at: a walk to a world record. */
    private const val RACE_MIN_KPH = 3.0
    private const val RACE_MAX_KPH = 25.0

    fun seedFromRace(distanceM: Double, sec: Double): Result<PaceProfile> {
        if (RACE_DISTANCES_M.none { Math.abs(it - distanceM) < 0.001 }) return Result.Bad("not a race distance")
        if (sec.isNaN() || sec <= 0.0) return Result.Bad("give the race time")
        val kph = distanceM / sec * 3.6
        if (kph < RACE_MIN_KPH || kph > RACE_MAX_KPH) return Result.Bad("that race time is out of range")
        val t5 = sec * Math.pow(5000.0 / distanceM, RIEGEL)
        val v5 = 5000.0 / t5 * 3.6
        // To the board's own 0.1 km/h step: a seed is a starting point, and
        // a figure the belt cannot hold would only be rounded later anyway.
        fun r(share: Double) = Math.round(v5 * share * 10.0) / 10.0
        return Result.Ok(PaceProfile(
            easy = r(EASY_SHARE), fast = r(FAST_SHARE), tempo = r(TEMPO_SHARE),
            interval = r(INTERVAL_SHARE), recovery = r(RECOVERY_SHARE), walk = WALK_KPH,
        ))
    }

    fun checkProfile(p: PaceProfile): String? =
        if (p.values().any { it.isNaN() || it < MIN_KPH || it > MAX_KPH }) "a pace is out of range" else null

    // --- JSON -----------------------------------------------------------------------

    fun json(e: Enrollment): JSONObject = JSONObject()
        .put("planId", e.planId).put("planVersion", e.planVersion)
        .put("startDate", e.startDate).put("raceDate", e.raceDate ?: JSONObject.NULL)
        .put("status", e.status)

    fun json(p: PaceProfile): JSONObject = JSONObject()
        .put("easy", p.easy).put("fast", p.fast).put("tempo", p.tempo)
        .put("interval", p.interval).put("recovery", p.recovery).put("walk", p.walk)

    fun parseEnrollment(o: JSONObject?): Enrollment? {
        o ?: return null
        val e = Enrollment(
            o.optString("planId", ""), o.optInt("planVersion", 0), o.optString("startDate", ""),
            if (o.isNull("raceDate")) null else o.optString("raceDate", "").ifBlank { null },
            o.optString("status", ""),
        )
        return e.takeIf { it.planId.isNotBlank() && it.planVersion > 0 && epochDay(it.startDate) != null }
    }

    fun parseProfile(o: JSONObject?): PaceProfile? {
        o ?: return null
        fun v(k: String) = o.optDouble(k, Double.NaN)
        val p = PaceProfile(v("easy"), v("fast"), v("tempo"), v("interval"), v("recovery"),
            if (o.has("walk")) v("walk") else WALK_KPH)
        return p.takeIf { checkProfile(it) == null }
    }

    // --- storage --------------------------------------------------------------------

    /**
     * One file per walker, `plans/<personId>.json`, and not a prefs key:
     * [Settings.resetSettings] keeps only the people, and resetting the
     * treadmill should not throw away weeks of somebody's training. Written
     * whole and renamed into place, as History and Hiit.Store are, because
     * the console losing power mid-write is an ordinary event here.
     *
     * Keys this version does not know are kept as they were read, so a file
     * written by a later step is not stripped by an earlier build.
     */
    class Store(private val dir: File) {

        data class State(val enrollment: Enrollment?, val pace: PaceProfile?, val past: List<Enrollment>)

        @Synchronized fun state(personId: String): State {
            val o = read(personId)
            val past = o.optJSONArray("past")?.let { a -> (0 until a.length()).mapNotNull { parseEnrollment(a.optJSONObject(it)) } }
            return State(parseEnrollment(o.optJSONObject("enrollment")), parseProfile(o.optJSONObject("pace")), past ?: emptyList())
        }

        /**
         * Start [e]. One active plan per walker: one already running is
         * moved to `past` as stopped, not deleted, because its sessions are
         * still that walker's training.
         */
        @Synchronized fun enroll(personId: String, e: Enrollment, pace: PaceProfile) {
            val o = read(personId)
            parseEnrollment(o.optJSONObject("enrollment"))?.let { old ->
                val past = o.optJSONArray("past") ?: JSONArray()
                past.put(json(old.copy(status = if (old.status == "active") "stopped" else old.status)))
                o.put("past", past)
            }
            o.put("enrollment", json(e)).put("pace", json(pace))
            write(personId, o)
        }

        @Synchronized fun savePace(personId: String, pace: PaceProfile) {
            write(personId, read(personId).put("pace", json(pace)))
        }

        /** Stop the current plan; its record moves to `past`. */
        @Synchronized fun stop(personId: String) {
            val o = read(personId)
            val old = parseEnrollment(o.optJSONObject("enrollment")) ?: return
            val past = o.optJSONArray("past") ?: JSONArray()
            past.put(json(old.copy(status = "stopped")))
            o.put("past", past).put("enrollment", JSONObject.NULL)
            write(personId, o)
        }

        private fun file(personId: String): File {
            // Person ids are [a-z0-9_] (Settings.freshId); anything else is
            // refused here rather than trusted as a path.
            require(Regex("[a-z0-9_]{1,64}").matches(personId)) { "not a person id: $personId" }
            return File(dir, "$personId.json")
        }

        private fun read(personId: String): JSONObject {
            val f = file(personId)
            return try { if (f.exists()) JSONObject(f.readText()) else JSONObject() } catch (_: Exception) {
                // Unreadable: start empty in memory, and leave the file alone
                // until the next save, so it can still be read off by hand.
                JSONObject()
            }
        }

        private fun write(personId: String, o: JSONObject) {
            val f = file(personId)
            dir.mkdirs()
            val text = o.toString()
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        }
    }
}
