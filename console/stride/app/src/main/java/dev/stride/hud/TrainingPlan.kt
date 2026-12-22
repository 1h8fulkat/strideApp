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
        /**
         * This enrolment and no other, given by [Store.enroll]. Sessions
         * carry it, because plan, version and week 1 Monday do not tell two
         * enrolments apart: stopping a plan and starting the same one again
         * the same week gave the new one all the old one's runs (owner, 20
         * Dec 2026). Empty for an enrolment made before ids, which keeps the
         * old matching for its own sessions.
         */
        val id: String = "",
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
     * @param planStart the enrolment's week 1 Monday: which run of the plan
     *                 this is, should the walker start the same plan again
     * @param planned  what the day asks for, as the plan built it
     * @param workout  what was run (Hiit.toJson), edited or swapped included
     */
    data class Run(
        val personId: String, val planId: String, val planVersion: Int,
        val week: Int, val weekday: Int,
        val edited: Boolean, val swapped: Boolean, val teaches: Boolean,
        val planStart: String = "", val planned: Planned = Planned(0.0, 0.0, false),
        /** The enrolment the run is logged to ([Enrollment.id]). */
        val enrollmentId: String = "",
        val workout: JSONObject? = null,
        /** The day's type and its comparison key (PlanMetrics.keyFor). */
        val type: String = "", val key: String = "",
        /**
         * The ZONE control is offered (PlanWorkout.steerable, and not
         * swapped for the walker's own workout), and the key a run steered
         * at a zone is logged under, less its zone: "easy", "long", "fast"
         * or "walk"; "" when not steerable. See PlanMetrics.guidedKey.
         */
        val steerBase: String = "",
    ) {
        val steerable: Boolean get() = steerBase.isNotEmpty()
    }

    // --- sessions and adherence -----------------------------------------------------

    /**
     * What a day asks for: its metres and seconds, warm-up and cool-down
     * not included. [byDistance] when every phase ends at a distance, and
     * then a run is measured by its metres; otherwise by its seconds (a
     * distance day timed at the walker's pace still has an estimate).
     */
    data class Planned(val m: Double, val sec: Double, val byDistance: Boolean)

    fun planned(b: PlanWorkout.Built): Planned {
        val w = b.workout
        val all = w.items.flatMap {
            when (it) { is Hiit.Item.Single -> listOf(it.phase); is Hiit.Item.Grouped -> it.group.phases }
        }
        // At the walker's own paces, before any clamp: the day's own figure,
        // not this treadmill's.
        val sec = w.items.sumOf {
            when (it) {
                is Hiit.Item.Single -> it.phase.estSec()
                is Hiit.Item.Grouped -> it.group.rounds * it.group.phases.sumOf { p -> p.estSec() }
            }
        }
        return Planned(PlanWorkout.plannedMeters(w), sec, all.isNotEmpty() && all.all { it.meters != null })
    }

    /**
     * Run share of the plan that counts the day as done (spec: 90 %).
     * Below it, a run is partial however it ended: an early END or the
     * safety key leaves the run short, and the share says by how much. At
     * or above it the day is done, even ended by hand: stopping 50 m short
     * of a 5 km run is that run.
     */
    const val DONE_SHARE = 0.90

    /** The longest note a check-off or an outdoor run keeps. */
    const val MAX_NOTES = 200

    /**
     * A run's part in a segment of the work: one HIIT phase as it ran.
     *
     * @param kph        the phase's prescribed speed
     * @param mode       how the speed was driven (HR targets): fixed (the
     *                   plan's), guided (the zone loop), manual (a zone
     *                   chosen, then the belt taken by hand), or mixed when
     *                   more than one; see PlanMetrics.modeOf. Fixed for
     *                   segments from before.
     * @param validHrSec moving seconds of it with a pulse
     */
    data class Segment(val label: String, val startSec: Double, val endSec: Double,
                       val startM: Double, val endM: Double, val kph: Double,
                       val mode: String = "fixed", val validHrSec: Double = 0.0)

    /**
     * One thing done (or moved) on a plan day. Only what was measured is
     * stored: a blank field on the outdoor form is null, never 0, so "no
     * pulse" is never averaged in as a pulse of zero.
     *
     * @param date      the calendar day it happened; for a move, the day the
     *                  run was moved to
     * @param source    treadmill, outdoor_manual, outdoor_import or check_off
     * @param status    done, partial or moved
     * @param segments  the work's phases with their bounds in the walk's own
     *                  seconds and metres, so the trace can be cut by phase
     *                  later (warm-up and cool-down are not among them)
     */
    data class Session(
        val id: String,
        val planId: String, val planVersion: Int, val planStart: String,
        val week: Int, val weekday: Int,
        val date: String,
        val source: String,
        val status: String,
        val planned: Planned,
        val actualM: Double?, val actualSec: Double?,
        val edited: Boolean = false, val swapped: Boolean = false,
        val walkRecordId: String? = null,
        val workout: JSONObject? = null,
        val segments: List<Segment> = emptyList(),
        val avgHr: Int? = null,
        val repSecs: List<Double?> = emptyList(),
        val tempoSec: Double? = null,
        val effort: Int? = null,
        val notes: String? = null,
        val at: Long = 0L,
        /** What it measured (step 5); null for a check-off or a move. */
        val metrics: PlanMetrics.Metrics? = null,
        /** [Enrollment.id] of the enrolment it belongs to; empty from before ids. */
        val enrollmentId: String = "",
        /** The zone the zone loop steered the run to, when it steered at one
         *  zone only; null for a run at the plan's speeds. */
        val guidedZone: Int? = null,
    )

    /** The run's share of what the day asked, by the day's own measure. Null when nothing can be said. */
    fun share(p: Planned, actualM: Double?, actualSec: Double?): Double? = when {
        p.byDistance && p.m > 0 && actualM != null -> actualM / p.m
        !p.byDistance && p.sec > 0 && actualSec != null -> actualSec / p.sec
        // A swapped time workout on a distance day still has metres to measure.
        p.m > 0 && actualM != null -> actualM / p.m
        p.sec > 0 && actualSec != null -> actualSec / p.sec
        else -> null
    }

    fun runStatus(p: Planned, actualM: Double?, actualSec: Double?): String =
        if ((share(p, actualM, actualSec) ?: 0.0) >= DONE_SHARE - 1e-9) "done" else "partial"

    /**
     * A day on the calendar.
     *
     * @param status  done, partial, moved, skipped (a run day gone by with
     *                nothing logged), today, planned (still ahead), or rest
     *                (a rest day: done once it is here, per the spec, and not
     *                counted in the week's share)
     * @param movedTo the day a moved run now falls on
     */
    data class DayStatus(val status: String, val share: Double?, val movedTo: String?)

    /**
     * Where a day stands, from its sessions. A run beats a move (a moved day
     * run after all is done), done beats partial, and among runs of the same
     * standing the best share counts.
     */
    fun dayStatus(entry: PlanData.Entry, date: Long, today: Long, sessions: List<Session>): DayStatus {
        if (entry is PlanData.Entry.Off && entry.type == "rest") {
            return DayStatus(if (date <= today) "rest" else "planned", null, null)
        }
        val runs = sessions.filter { it.status != "moved" }
        val best = runs.maxWithOrNull(compareBy<Session>({ if (it.status == "done") 1 else 0 },
            { share(it.planned, it.actualM, it.actualSec) ?: 0.0 }))
        if (best != null) return DayStatus(best.status, share(best.planned, best.actualM, best.actualSec), null)
        // A move back onto the day's own date undoes the move: the day is
        // where it always was, not "moved" to itself.
        val move = sessions.filter { it.status == "moved" }.maxByOrNull { it.at }
        if (move != null && move.date != iso(date)) return DayStatus("moved", null, move.date)
        return DayStatus(when { date < today -> "skipped"; date == today -> "today"; else -> "planned" }, null, null)
    }

    /**
     * The week's share done: done days over the days that ask for something.
     * Rest days are left out of both, or a week of rest would read as well
     * kept. A strength or cross-training day counts once checked off.
     */
    fun weekShare(entries: List<PlanData.Entry>, statuses: List<DayStatus>): Double? {
        val asked = entries.indices.filter { !(entries[it] is PlanData.Entry.Off && (entries[it] as PlanData.Entry.Off).type == "rest") }
        if (asked.isEmpty()) return null
        return asked.count { statuses[it].status == "done" }.toDouble() / asked.size
    }

    /**
     * Check a move: to today or later, and inside the plan. Moving a day
     * into the past would only be a way of logging it as skipped twice.
     */
    fun checkMove(e: Enrollment, weeks: Int, today: Long, toIso: String?): String? {
        val to = epochDay(toIso) ?: return "not a date"
        val start = epochDay(e.startDate) ?: return "no plan"
        if (to < today) return "that day has gone"
        if (to >= start + weeks * 7L) return "that is after the plan ends"
        return null
    }

    fun json(p: Planned): JSONObject = JSONObject().put("m", p.m).put("sec", p.sec).put("byDistance", p.byDistance)

    fun json(s: Session): JSONObject {
        fun opt(v: Any?) = v ?: JSONObject.NULL
        return JSONObject()
            .put("id", s.id).put("planId", s.planId).put("planVersion", s.planVersion).put("planStart", s.planStart)
            .put("enrollmentId", s.enrollmentId)
            .put("week", s.week).put("weekday", s.weekday).put("date", s.date)
            .put("source", s.source).put("status", s.status)
            .put("planned", json(s.planned))
            .put("actual", JSONObject().put("m", opt(s.actualM)).put("sec", opt(s.actualSec))
                .put("workout", opt(s.workout)))
            .put("edited", s.edited).put("swapped", s.swapped)
            .put("walkRecordId", opt(s.walkRecordId))
            .put("segments", JSONArray(s.segments.map {
                JSONObject().put("label", it.label).put("startSec", it.startSec).put("endSec", it.endSec)
                    .put("startM", it.startM).put("endM", it.endM).put("kph", it.kph)
                    .put("mode", it.mode).put("validHrSec", it.validHrSec)
            }))
            .put("guidedZone", opt(s.guidedZone))
            .put("avgHr", opt(s.avgHr))
            .put("repSecs", JSONArray(s.repSecs.map { opt(it) }))
            .put("tempoSec", opt(s.tempoSec)).put("effort", opt(s.effort)).put("notes", opt(s.notes))
            .put("at", s.at)
            .put("metrics", s.metrics?.let { PlanMetrics.json(it) } ?: JSONObject.NULL)
    }

    fun parseSession(o: JSONObject?): Session? {
        o ?: return null
        fun d(j: JSONObject?, k: String): Double? =
            if (j == null || !j.has(k) || j.isNull(k)) null else j.optDouble(k, Double.NaN).takeIf { !it.isNaN() }
        fun i(k: String): Int? = if (!o.has(k) || o.isNull(k)) null else o.optInt(k)
        val pj = o.optJSONObject("planned")
        val aj = o.optJSONObject("actual")
        val sj = o.optJSONArray("segments")
        val rj = o.optJSONArray("repSecs")
        val s = Session(
            id = o.optString("id", ""),
            planId = o.optString("planId", ""), planVersion = o.optInt("planVersion", 0),
            planStart = o.optString("planStart", ""),
            enrollmentId = o.optString("enrollmentId", ""),
            week = o.optInt("week", 0), weekday = o.optInt("weekday", -1),
            date = o.optString("date", ""),
            source = o.optString("source", ""), status = o.optString("status", ""),
            planned = Planned(d(pj, "m") ?: 0.0, d(pj, "sec") ?: 0.0, pj?.optBoolean("byDistance", false) ?: false),
            actualM = d(aj, "m"), actualSec = d(aj, "sec"),
            edited = o.optBoolean("edited", false), swapped = o.optBoolean("swapped", false),
            walkRecordId = if (o.isNull("walkRecordId")) null else o.optString("walkRecordId", "").ifBlank { null },
            workout = aj?.optJSONObject("workout"),
            segments = if (sj == null) emptyList() else (0 until sj.length()).mapNotNull { k ->
                sj.optJSONObject(k)?.let { g ->
                    Segment(g.optString("label"), g.optDouble("startSec"), g.optDouble("endSec"),
                        g.optDouble("startM"), g.optDouble("endM"), g.optDouble("kph"),
                        g.optString("mode", "fixed"), g.optDouble("validHrSec", 0.0))
                }
            },
            avgHr = i("avgHr"),
            repSecs = if (rj == null) emptyList() else (0 until rj.length()).map { k ->
                if (rj.isNull(k)) null else rj.optDouble(k, Double.NaN).takeIf { !it.isNaN() }
            },
            tempoSec = d(o, "tempoSec"), effort = i("effort"),
            notes = if (o.isNull("notes")) null else o.optString("notes", "").ifBlank { null },
            at = o.optLong("at", 0L),
            metrics = PlanMetrics.parse(o.optJSONObject("metrics")),
            guidedZone = i("guidedZone")?.takeIf { it in 1..HrZones.TOP },
        )
        return s.takeIf { it.id.isNotEmpty() && it.planId.isNotEmpty() && it.week > 0 && it.weekday in 0..6 &&
            epochDay(it.date) != null && it.status in listOf("done", "partial", "moved") }
    }

    /**
     * An outdoor run, as typed on the form, checked. Distance and time are
     * required; everything else may be blank. Times are over the run's whole
     * distance, so a pace can be worked from them.
     */
    fun checkOutdoor(distanceM: Double?, sec: Double?, avgHr: Int?, effort: Int?, repSecs: List<Double?>,
                     tempoSec: Double?): String? {
        if (distanceM == null || distanceM.isNaN() || distanceM < 100.0 || distanceM > 100_000.0) return "give the distance"
        if (sec == null || sec.isNaN() || sec < 60.0 || sec > 12 * 3600.0) return "give the time"
        val kph = distanceM / sec * 3.6
        if (kph < 2.0 || kph > 30.0) return "that distance and time are not a run"
        if (avgHr != null && avgHr !in 40..230) return "that heart rate is out of range"
        if (effort != null && effort !in 1..10) return "effort is 1 to 10"
        if (repSecs.any { it != null && (it.isNaN() || it < 10.0 || it > 3600.0) }) return "a rep time is out of range"
        if (tempoSec != null && (tempoSec.isNaN() || tempoSec < 60.0 || tempoSec > 4 * 3600.0)) return "the tempo time is out of range"
        return null
    }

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
     * just under 10k pace for tempo (the peak of a tempo run, owner 20 Dec
     * 2026; Riegel puts 10k at 0.96 of 5k speed), and comfortably slower for
     * easy and long running.
     */
    private const val INTERVAL_SHARE = 1.03
    private const val FAST_SHARE = 0.95
    private const val TEMPO_SHARE = 0.93
    private const val EASY_SHARE = 0.78
    private const val RECOVERY_SHARE = 0.70
    /** A brisk walk. Not from the race, which says nothing about walking. */
    const val WALK_KPH = 5.0

    /** Slowest and fastest a race can be entered at: a walk to a world record. */
    private const val RACE_MIN_KPH = 3.0
    private const val RACE_MAX_KPH = 25.0

    fun seedFromRace(distanceM: Double, sec: Double): Result<PaceProfile> {
        if (RACE_DISTANCES_M.none { Math.abs(it - distanceM) < 0.001 }) return Result.Bad("not a race distance")
        return seedFromRun(distanceM, sec, WALK_KPH)
    }

    /**
     * The shortest run a pace can be worked out from. Riegel's rule is for
     * races of a few minutes and up; a 400 m dash says more about speed than
     * about the paces a plan runs at.
     */
    const val MIN_SEED_M = 1000.0

    /**
     * Paces from any whole run over [MIN_SEED_M]: a plan's test or race,
     * which need not be at one of the race distances the enrolment form
     * offers (a 3 km test, a 1.5 mi one). [walk] is kept as given, since a
     * run says nothing about walking.
     */
    fun seedFromRun(distanceM: Double, sec: Double, walk: Double): Result<PaceProfile> {
        if (distanceM.isNaN() || distanceM < MIN_SEED_M - 0.001 || distanceM > 42195.001) return Result.Bad("too short to set paces from")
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
            interval = r(INTERVAL_SHARE), recovery = r(RECOVERY_SHARE), walk = walk,
        ))
    }

    fun checkProfile(p: PaceProfile): String? =
        if (p.values().any { it.isNaN() || it < MIN_KPH || it > MAX_KPH }) "a pace is out of range" else null

    // --- JSON -----------------------------------------------------------------------

    fun json(e: Enrollment): JSONObject = JSONObject()
        .put("planId", e.planId).put("planVersion", e.planVersion)
        .put("startDate", e.startDate).put("raceDate", e.raceDate ?: JSONObject.NULL)
        .put("status", e.status).put("id", e.id)

    fun json(p: PaceProfile): JSONObject = JSONObject()
        .put("easy", p.easy).put("fast", p.fast).put("tempo", p.tempo)
        .put("interval", p.interval).put("recovery", p.recovery).put("walk", p.walk)

    fun parseEnrollment(o: JSONObject?): Enrollment? {
        o ?: return null
        val e = Enrollment(
            o.optString("planId", ""), o.optInt("planVersion", 0), o.optString("startDate", ""),
            if (o.isNull("raceDate")) null else o.optString("raceDate", "").ifBlank { null },
            o.optString("status", ""),
            o.optString("id", ""),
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
            // A fresh id every time, even for the same plan the same week: a
            // new enrolment starts with no runs of its own.
            val fresh = if (e.id.isEmpty()) e.copy(id = java.util.UUID.randomUUID().toString().take(8)) else e
            o.put("enrollment", json(fresh)).put("pace", json(pace))
            write(personId, o)
        }

        @Synchronized fun savePace(personId: String, pace: PaceProfile) {
            write(personId, read(personId).put("pace", json(pace)))
        }

        /** Every session of [personId]'s, oldest first. */
        @Synchronized fun sessions(personId: String): List<Session> {
            val a = read(personId).optJSONArray("sessions") ?: return emptyList()
            return (0 until a.length()).mapNotNull { parseSession(a.optJSONObject(it)) }
        }

        /**
         * The sessions of enrolment [e]: those logged with its id. An
         * enrolment from before ids keeps the old rule (same plan, version
         * and start) over sessions that have no id either, so a walker
         * mid-plan when this shipped keeps their runs.
         */
        @Synchronized fun sessions(personId: String, e: Enrollment): List<Session> =
            sessions(personId).filter {
                if (e.id.isNotEmpty()) it.enrollmentId == e.id
                else it.enrollmentId.isEmpty() && it.planId == e.planId && it.planVersion == e.planVersion &&
                    it.planStart == e.startDate
            }

        /** Keep [s]. Sessions are only added: a later run of a day sits beside the earlier one. */
        @Synchronized fun addSession(personId: String, s: Session) {
            val o = read(personId)
            val a = o.optJSONArray("sessions") ?: JSONArray()
            a.put(json(s))
            write(personId, o.put("sessions", a))
        }

        /**
         * Take back session [id], and only it. Used by a move's Undo, after
         * PlanSchedule.canUndo has said nothing was logged for the day since;
         * runs are never removed. False when there was no such session.
         */
        @Synchronized fun removeSession(personId: String, id: String): Boolean {
            val o = read(personId)
            val a = o.optJSONArray("sessions") ?: return false
            val kept = JSONArray()
            var gone = false
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i)
                if (!gone && x != null && x.optString("id") == id) { gone = true; continue }
                kept.put(a.opt(i))
            }
            if (gone) write(personId, o.put("sessions", kept))
            return gone
        }

        /**
         * The benchmark sessions whose pace proposal the walker has answered,
         * either way, so a declined proposal is not asked again.
         */
        @Synchronized fun answered(personId: String): Set<String> {
            val a = read(personId).optJSONArray("paceAnswered") ?: return emptySet()
            return (0 until a.length()).map { a.optString(it) }.toSet()
        }

        /** Answer the proposal from [sessionId]; with [pace], apply it too. One write, so both or neither. */
        @Synchronized fun answer(personId: String, sessionId: String, pace: PaceProfile?) {
            val o = read(personId)
            val a = o.optJSONArray("paceAnswered") ?: JSONArray()
            a.put(sessionId)
            o.put("paceAnswered", a)
            if (pace != null) o.put("pace", json(pace))
            write(personId, o)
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
