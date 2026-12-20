package dev.stride.hud

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Every walk this console has recorded, per walker, kept on the console.
 *
 * **Why this is on the treadmill and not in Home Assistant.** The summary screen
 * is the one place a walk gets looked at, and it is looked at while standing on
 * the belt, three seconds after stopping. Anything it needs has to be there with
 * no broker, no phone and no network — the same rule the rest of the console
 * follows. Home Assistant still gets every session over MQTT and still keeps the
 * long-term picture; this is the copy that makes "most climb you have done"
 * answerable when the wifi is out.
 *
 * It is also, incidentally, the first workout log the console has ever kept. Up
 * to 17 August 2026 the only thing it persisted was the route cache, so a walk
 * that was not published to HA left no trace anywhere once the ring buffer
 * rolled — which is exactly what happened to the first thirty-five minutes of
 * that day's session.
 *
 * **Guests are not recorded.** A walk with no profile has nobody to compare it
 * to and nobody who has agreed to be remembered, so it is summarised and then
 * forgotten. See [record].
 */
class History(
    private val file: File,
    /** Where the log lines go: logcat on the console, nowhere in a JVM test. */
    private val log: (warn: Boolean, line: String) -> Unit =
        { warn, line -> if (warn) Log.w(TAG, line) else Log.i(TAG, line) },
) {

    constructor(context: Context) : this(File(context.filesDir, "history.json"))

    /**
     * One file per recorded walk holding its heart-rate and pace trace, named
     * by [Walk.id], so a past walk can be opened from History and drawn as
     * its summary was (owner, 14 Dec 2026: "save it on the console").
     *
     * Kept beside history.json rather than inside it: the History screen
     * reads the whole list every time it opens, and 750 traces at ~7 KB each
     * would make that a 5 MB parse to draw a table. A trace is read only when
     * its walk is opened. It lives and dies with its walk — see [record] and
     * [sweepTraces].
     */
    private val traceDir = File(file.parentFile, "traces")

    /**
     * Newest first, so the reads that matter — "the last few walks" — are the
     * front of the list, and the trim is a single drop from the tail.
     */
    @Volatile
    private var walks: List<Walk> = emptyList()

    /**
     * One finished walk, reduced to the figures a later walk can be measured
     * against.
     *
     * Not a trace: the walk's downsampled heart-rate trace is kept in its own
     * file (see [traceDir]), so this list stays small enough to read whole
     * every time the History screen opens. What is here is what an
     * achievement can be built from, plus what its summary showed.
     */
    data class Walk(
        val who: String,
        val startedAt: Long,
        val elapsed: Double,
        val distance: Double,
        val calories: Double,
        val climbM: Double,
        val avgSpeed: Double,
        val maxSpeed: Double,
        val maxIncline: Double,
        val avgPulse: Int,
        val maxPulse: Int,
        val plan: String,
        /**
         * casual, guided, route or hiit; empty for a walk recorded before
         * 12 Dec 2026, which [kindOf] counts as casual. Records are only ever
         * compared within one kind: a HIIT run's pace and a route's climb are
         * not the same contest as a casual walk's.
         */
        val kind: String = "",
        /** The route's id, with ":loop" for there-and-back; empty off a route. */
        val routeKey: String = "",
        /** The run's own VO2 max estimate, mL/kg/min; 0 when it gave none. */
        val vo2max: Double = 0.0,
        /**
         * Everything from here down was added on 14 Dec 2026 so a past walk
         * can be opened as its summary was shown. A walk recorded before then
         * has none of it, and an empty [id] is how the page knows not to
         * offer it (owner, D-3: a walk with no stored detail does not open).
         *
         * [id] names the walk's trace file. Not [startedAt]: a walk that
         * began before the console's clock was set has 0 there, and so would
         * every other one like it. Given by [record], never by the caller.
         */
        val id: String = "",
        /** Over climbing frames only, as on the summary — see RunTotals. */
        val avgIncline: Double = 0.0,
        /** Seconds in each zone 0-5; empty when the walker had no max HR. */
        val zoneSecs: List<Int> = emptyList(),
        /**
         * The bpm each zone started at *on this walk*. Kept because the zones
         * move — a birthday, a new resting rate, a measured max — and a past
         * walk coloured by today's zones would show it in zones it was never in.
         */
        val zoneFloors: List<Int> = emptyList(),
        /** The coach's closing line, as the summary showed it; may be empty. */
        val coachLine: String = "",
        /** What the walk beat, as the summary's pills showed it. Set by [record]. */
        val earned: List<String> = emptyList(),
        /**
         * The Training Plan day this walk was run for (20 Dec 2026), so a
         * plan session and its walk point at each other: the session holds
         * this walk's [id], the walk holds the day. Null off a plan.
         */
        val planRef: PlanRef? = null,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("who", who)
            .put("startedAt", startedAt)
            .put("elapsed", Math.round(elapsed))
            .put("distance", Math.round(distance))
            .put("calories", Math.round(calories))
            .put("climbM", Math.round(climbM))
            .put("avgSpeed", round1(avgSpeed))
            .put("maxSpeed", round1(maxSpeed))
            .put("maxIncline", round1(maxIncline))
            .put("avgPulse", avgPulse)
            .put("maxPulse", maxPulse)
            .put("plan", plan)
            .put("kind", kind)
            .put("routeKey", routeKey)
            .put("vo2max", round1(vo2max))
            .put("id", id)
            .put("avgIncline", round1(avgIncline))
            .put("zoneSecs", JSONArray(zoneSecs))
            .put("zoneFloors", JSONArray(zoneFloors))
            .put("coachLine", coachLine)
            .put("earned", JSONArray(earned))
            .apply { planRef?.let { put("planRef", it.json()) } }

        companion object {
            private fun round1(v: Double) = Math.round(v * 10.0) / 10.0

            private fun ints(a: JSONArray?): List<Int> =
                if (a == null) emptyList() else List(a.length()) { a.optInt(it) }
            private fun strings(a: JSONArray?): List<String> =
                if (a == null) emptyList() else List(a.length()) { a.optString(it) }

            fun from(o: JSONObject) = Walk(
                who = o.optString("who"),
                startedAt = o.optLong("startedAt"),
                elapsed = o.optDouble("elapsed", 0.0),
                distance = o.optDouble("distance", 0.0),
                calories = o.optDouble("calories", 0.0),
                climbM = o.optDouble("climbM", 0.0),
                avgSpeed = o.optDouble("avgSpeed", 0.0),
                maxSpeed = o.optDouble("maxSpeed", 0.0),
                maxIncline = o.optDouble("maxIncline", 0.0),
                avgPulse = o.optInt("avgPulse", 0),
                maxPulse = o.optInt("maxPulse", 0),
                plan = o.optString("plan"),
                // Absent from every walk recorded before 12 Dec 2026, so each
                // has a default and an old history.json still loads whole.
                kind = o.optString("kind", ""),
                routeKey = o.optString("routeKey", ""),
                vo2max = o.optDouble("vo2max", 0.0).let { if (it.isNaN()) 0.0 else it },
                // Absent from every walk recorded before 14 Dec 2026.
                id = o.optString("id", ""),
                avgIncline = o.optDouble("avgIncline", 0.0).let { if (it.isNaN()) 0.0 else it },
                zoneSecs = ints(o.optJSONArray("zoneSecs")),
                zoneFloors = ints(o.optJSONArray("zoneFloors")),
                coachLine = o.optString("coachLine", ""),
                earned = strings(o.optJSONArray("earned")),
                planRef = PlanRef.from(o.optJSONObject("planRef")),
            )
        }
    }

    /** Which plan day a walk was: week from 1, weekday 0 (Monday) to 6. */
    data class PlanRef(val planId: String, val planVersion: Int, val week: Int, val weekday: Int) {
        fun json(): JSONObject = JSONObject().put("planId", planId).put("planVersion", planVersion)
            .put("week", week).put("weekday", weekday)
        companion object {
            fun from(o: JSONObject?): PlanRef? {
                if (o == null) return null
                val id = o.optString("planId", "")
                return if (id.isEmpty()) null
                else PlanRef(id, o.optInt("planVersion", 1), o.optInt("week", 0), o.optInt("weekday", 0))
            }
        }
    }

    /**
     * The id [record] gave the last walk it stored, or "" when it stored
     * none (a guest, or too short). Read straight after [record], on the
     * same thread, by the plan session that links to it.
     */
    @Volatile var lastId: String = ""
        private set

    init {
        walks = try {
            if (file.exists()) parse(file.readText()) else emptyList()
        } catch (e: Exception) {
            log(true, "history unreadable (${e.message}) — starting empty")
            emptyList()
        }
        log(false, "loaded ${walks.size} recorded walk(s)")
        sweepTraces()
    }

    /**
     * Delete any trace whose walk is gone, and any half-written one.
     *
     * The trace is written before history.json, so power lost between the two
     * leaves a trace with no walk rather than a walk pointing at nothing. This
     * is what clears that up, at the next boot.
     */
    private fun sweepTraces() {
        val files = traceDir.listFiles() ?: return
        val keep = walks.mapTo(HashSet()) { it.id + ".json" }
        var gone = 0
        for (f in files) if (f.name !in keep && f.delete()) gone++
        if (gone > 0) log(false, "removed $gone trace file(s) with no walk")
    }

    private fun parse(text: String): List<Walk> {
        val arr = JSONArray(text.trim().ifBlank { "[]" })
        val out = ArrayList<Walk>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(Walk.from(it)) }
        }
        return out
    }

    /**
     * Add a finished walk and work out what was notable about it.
     *
     * The comparison happens **before** the walk is stored, because a walk
     * compared against a list that already contains it beats nothing and every
     * session would come back with no achievements at all.
     *
     * [lead] goes in front of the achievements — the route-best line, which
     * is about this walk alone — and the whole list, capped at [MAX_SHOWN],
     * is both returned for the summary and stored on the walk, so opening it
     * later shows the same pills. [trace] is the walk's heart-rate and pace
     * trace, already cut at the end of the run; it is stored only with a
     * recorded walk.
     *
     * Returns the lines for the summary; [lead] alone for a walk not recorded.
     */
    @Synchronized
    fun record(
        walk: Walk,
        lead: List<String> = emptyList(),
        trace: List<HrTrace.Sample> = emptyList(),
        bucketSec: Double = HrTrace.BASE_BUCKET_SEC,
        kept: RunDetail.Kept = RunDetail.Kept.NONE,
    ): List<String> {
        lastId = ""
        if (walk.who.isBlank()) {
            log(false, "guest walk — summarised but not recorded")
            return lead.take(MAX_SHOWN)
        }
        if (walk.distance < MIN_DISTANCE_M || walk.elapsed < MIN_ELAPSED_S) {
            log(false, "walk too short to record (${"%.0f".format(walk.distance)} m)")
            return lead.take(MAX_SHOWN)
        }
        val previous = walks.filter { it.who == walk.who }
        val found = achievements(walk, previous.filter { kindOf(it) == kindOf(walk) })
        val earned = (lead + found).take(MAX_SHOWN)
        val stored = walk.copy(id = newId(), earned = earned)
        lastId = stored.id

        // The trace first: see sweepTraces for why that order.
        val traced = trace.isNotEmpty() && saveTrace(stored.id, trace, bucketSec, kept)
        val all = listOf(stored) + walks
        walks = all.take(KEEP)
        save()
        for (w in all.drop(KEEP)) if (w.id.isNotEmpty()) traceFile(w.id).delete()
        log(false, "recorded walk for ${walk.who} " +
                "(${previous.size + 1} total), ${found.size} achievement(s)" +
                if (traced) ", trace of ${trace.size} point(s)" else ", no trace")
        return earned
    }

    /** Eight hex digits: unique enough for 750 walks, and safe as a file name. */
    private fun newId(): String {
        while (true) {
            val id = java.util.UUID.randomUUID().toString().take(8)
            if (walks.none { it.id == id }) return id
        }
    }

    private fun traceFile(id: String) = File(traceDir, "$id.json")

    private fun saveTrace(id: String, trace: List<HrTrace.Sample>, bucketSec: Double,
                          kept: RunDetail.Kept = RunDetail.Kept.NONE): Boolean {
        val pts = JSONArray()
        for (s in trace) pts.put(JSONArray()
            .put(Math.round(s.at * 10.0) / 10.0)
            .put(s.bpm)
            .put(Math.round(s.kph * 10.0) / 10.0)
            .put(Math.round(s.grade * 10.0) / 10.0))
        // v2 (19 Dec 2026) adds the splits and the cool-down's recovery; a v1
        // file reads as having neither.
        val text = kept.into(JSONObject().put("v", 2).put("bucket", bucketSec).put("samples", pts)).toString()
        traceDir.mkdirs()
        return writeWhole(traceFile(id), text)
    }

    /** A stored trace: its bucket width, seconds, and its points. */
    class Trace(val bucketSec: Double, val samples: List<HrTrace.Sample>,
                val kept: RunDetail.Kept = RunDetail.Kept.NONE)

    /**
     * One of [who]'s walks' traces, or null — an unknown id, somebody else's
     * walk, a walk recorded before traces were kept, or a file that will not
     * parse. The id is checked against the walks rather than trusted as a
     * path: it arrives from the page.
     */
    @Synchronized
    fun trace(who: String, id: String): Trace? {
        if (id.isEmpty() || walks.none { it.id == id && it.who == who }) return null
        val f = traceFile(id)
        if (!f.exists()) return null
        return try {
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("samples")
            Trace(o.optDouble("bucket", HrTrace.BASE_BUCKET_SEC), List(arr.length()) {
                val p = arr.getJSONArray(it)
                HrTrace.Sample(p.getDouble(0), p.getInt(1), p.getDouble(2), p.optDouble(3, 0.0))
            }, RunDetail.Kept.from(o))
        } catch (e: JSONException) {
            log(true, "trace $id unreadable (${e.message})")
            null
        }
    }

    /**
     * What this walk did that the ones before it did not.
     *
     * Rules, in order of how much they are worth saying out loud. Capped at
     * [MAX_SHOWN] because a summary listing six records is a summary nobody
     * reads, and because a first big walk after a quiet month genuinely does
     * beat everything at once.
     *
     * A walker with fewer than [MIN_FOR_RECORDS] previous walks gets no
     * record-breaking lines. Everything is a personal best when there is one
     * walk to compare against, and being told so is worth nothing — so early
     * sessions get the consistency lines instead, which are true from the start.
     *
     * [previous] is this walker's walks **of the same kind** (since 12 Dec
     * 2026): records and the same-pace line compare like with like, and
     * [MIN_FOR_RECORDS] counts walks of that kind. The streak and "this week"
     * lines still count every kind — a HIIT run is still a workout this week.
     */
    private fun achievements(walk: Walk, previous: List<Walk>): List<String> {
        val out = ArrayList<String>()
        val n = previous.size

        if (n >= MIN_FOR_RECORDS) {
            if (walk.distance > previous.maxOf { it.distance })
                out.add("Furthest you have gone")
            if (walk.climbM > previous.maxOf { it.climbM } && walk.climbM >= MIN_CLIMB_M)
                out.add("Most climb in one workout")
            if (walk.elapsed > previous.maxOf { it.elapsed })
                out.add("Longest time on the belt")
            if (walk.maxIncline > previous.maxOf { it.maxIncline } && walk.maxIncline > 0)
                out.add("Steepest you have taken it")
            if (walk.avgSpeed > previous.maxOf { it.avgSpeed })
                out.add("Fastest average pace")

            // Worth more than any single record: the same work at a lower heart
            // rate is the one number here that means fitness rather than effort.
            // Guarded hard — it needs a strap on both walks, a comparable pace,
            // and a gap big enough not to be a warm day.
            val comparable = previous.filter {
                it.avgPulse > 0 && Math.abs(it.avgSpeed - walk.avgSpeed) < 0.4
            }
            if (walk.avgPulse > 0 && comparable.size >= 3) {
                val was = comparable.take(5).map { it.avgPulse }.average()
                if (was - walk.avgPulse >= HR_IMPROVEMENT_BPM) {
                    out.add("Same pace, ${Math.round(was - walk.avgPulse)} bpm lower")
                }
            }
        }

        // Cadence, which is true from the very first workout and is the thing
        // most worth reinforcing early on.
        //
        // Both lines are arithmetic on dates, so both are skipped when this
        // workout has none — see MainActivity.sessionStartWall. A console that
        // powered up minutes before the belt did cannot say what day it is, and
        // "3 days in a row" computed from a clock reading 2010 is not a smaller
        // version of the truth, it is a different number.
        if (walk.startedAt > 0L) {
            val week = walksSince(walk.who, walk.startedAt - WEEK_MS) + 1
            if (week >= 3) out.add("$week workouts this week")
            val streak = dayStreak(walk.who, walk.startedAt)
            if (streak >= 3) out.add("$streak days in a row")
        }

        return out.take(MAX_SHOWN)
    }

    private fun walksSince(who: String, since: Long) =
        walks.count { it.who == who && it.startedAt >= since }

    /**
     * Consecutive days ending today, counting the walk just finished.
     *
     * Calendar days rather than 24-hour blocks: a walk at 7 am and the next at
     * 9 pm the following day is two days in a row to anybody who walks, whatever
     * the thirty-eight hours between them say.
     */
    private fun dayStreak(who: String, endingAt: Long): Int {
        // Undated workouts carry no day, so they cannot extend or break a
        // streak — see MainActivity.sessionStartWall.
        val days = walks.filter { it.who == who && it.startedAt > 0L }
                        .map { dayOf(it.startedAt) }.toHashSet()
        var streak = 1
        var day = dayOf(endingAt)
        while (days.contains(day - 1)) { streak++; day-- }
        return streak
    }

    private fun dayOf(epochMs: Long): Long {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = epochMs
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis / 86_400_000L
    }

    /** The most recent walks for one person, newest first. */
    @Synchronized
    fun recent(who: String, limit: Int): List<Walk> =
        walks.filter { it.who == who }.take(limit)

    private fun save() {
        val arr = JSONArray()
        for (w in walks) arr.put(w.json())
        writeWhole(file, arr.toString())
    }

    /**
     * Written whole and moved into place: a console losing power mid-write is
     * an ordinary event here, and a half-written history would be thrown away
     * wholesale on the next boot. Used for history.json and every trace.
     */
    private fun writeWhole(target: File, text: String): Boolean = try {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
        true
    } catch (e: Exception) {
        log(true, "could not save ${target.name} (${e.message})")
        false
    }

    companion object {
        private const val TAG = "StrideHistory"

        /**
         * How many walks to keep.
         *
         * Two years of daily walking, and about 120 KB of JSON. The trim exists
         * so the file cannot grow without limit on a console that never gets
         * looked at, not because anything here is expensive.
         */
        const val KEEP = 750

        /** Shorter than this is an interruption, not a session — see Coach.SUMMARY_MIN_MS. */
        const val MIN_DISTANCE_M = 300.0
        const val MIN_ELAPSED_S = 180.0

        /** Below this a "most climb" record is measuring a flat walk's rounding. */
        const val MIN_CLIMB_M = 10.0

        /** Records need something to be a record against. */
        const val MIN_FOR_RECORDS = 3

        /** A drop this size at the same pace is a real change, not a warm room. */
        const val HR_IMPROVEMENT_BPM = 4.0

        const val MAX_SHOWN = 3

        /** A walk's kind for comparing, old walks with none counting as casual. */
        fun kindOf(w: Walk): String = w.kind.ifEmpty { "casual" }
        const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
