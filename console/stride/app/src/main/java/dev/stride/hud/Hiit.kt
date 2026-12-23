package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * HIIT workouts: an ordered list of timed phases, each with its own belt speed
 * and grade, which the walker builds on the treadmill itself. Adjacent phases
 * can be put in a group that plays several rounds.
 *
 * The owner set the rules on 6 Dec 2026:
 *
 * * **The whole run is the phases.** There is no warm-up and no cool-down.
 *   Phase 1 starts at once, and the belt stops after the last one. A walker
 *   who wants a warm-up builds it as a phase.
 * * **A group plays [Group.rounds] times.** The default is 1, and "Rounds: 6"
 *   means six times through.
 * * **Workouts belong to the console, not to a walker.** One user adding or
 *   deleting a workout changes it for everybody, so they live in one file
 *   beside the routes rather than on [Settings.Person].
 * * **Three presets ship with it** and can be edited but not deleted. Each can
 *   be restored to its default.
 * * **Speed is commanded, not suggested.** This is what an interval is.
 *   [MainActivity] still clamps every phase to the board's reported range.
 *
 * Speeds are km/h and grades are percent, like everything else in Kotlin.
 * The page converts to the console's unit for display, and the unit cannot be
 * changed on the editor.
 *
 * Pure apart from [Store]'s file access, so the arithmetic is pinned by
 * HiitTest rather than walked.
 */
object Hiit {

    /**
     * One timed block. A blank [name] means unnamed.
     *
     * [endKph] and [endGrade] make it a ramp (fork-merge D7): the belt and the
     * deck move in a straight line from the start values to these over the
     * phase. Null means flat, and a ramp may move only one of the two. Both are
     * optional in the JSON (`end_kph`, `end_grade`), so a workout saved before
     * ramps existed loads unchanged.
     */
    data class Phase(
        val name: String, val sec: Int, val kph: Double, val grade: Double,
        val endKph: Double? = null, val endGrade: Double? = null,
        /**
         * A distance phase (owner, D-4, 20 Dec 2026): it ends when the
         * belt has carried the walker this many metres, not after [sec],
         * which is then 0. Null is a timed phase, so a workout saved before
         * distances existed loads unchanged. Metres at full precision: a
         * 400 m rep is 400.0, and a quarter mile typed on the editor is
         * 402.336, never rounded to either.
         *
         * Never ramped: a ramp is a line over time, and how long a distance
         * phase takes is the walker's business.
         */
        val meters: Double? = null,
    ) {
        val ramped: Boolean get() = endKph != null || endGrade != null

        /** How long it should take: [sec], or the distance at this speed. */
        fun estSec(atKph: Double = kph): Double =
            if (meters != null) meters / (atKph.coerceAtLeast(0.1) / 3.6) else sec.toDouble()
    }

    /** Adjacent phases played [rounds] times through, with a blank [name] meaning unnamed. */
    data class Group(val name: String, val rounds: Int, val phases: List<Phase>)

    /** One entry at the top level of a workout: a lone phase, or a group. */
    sealed class Item {
        data class Single(val phase: Phase) : Item()
        data class Grouped(val group: Group) : Item()
    }

    /** @param preset which preset this is (see [PRESETS]), or null for a walker's own. */
    data class Workout(val id: String, val name: String, val preset: String?, val items: List<Item>) {
        /** Every phase as written, without the rounds. */
        val phases: List<Phase> get() = items.flatMap {
            when (it) { is Item.Single -> listOf(it.phase); is Item.Grouped -> it.group.phases }
        }
        /** Seconds, with each distance phase at its own speed. */
        val totalSec: Int get() = Math.ceil(items.sumOf {
            when (it) {
                is Item.Single -> it.phase.estSec()
                is Item.Grouped -> it.group.rounds * it.group.phases.sumOf { p -> p.estSec() }
            }
        }).toInt()
    }

    /**
     * One phase as it is run, after the groups have been played out round by
     * round and the values clamped to the board.
     *
     * @param label      the phase's name, or "Phase n" when unnamed
     * @param groupName  the group's name, "Group n" when unnamed, or "" when
     *                   the phase is not in a group
     * @param group      which group this is, 1-based, so two groups with the
     *                   same name stay apart; 0 outside a group
     * @param round      which round of the group this is, 1-based; 0 outside a group
     * @param rounds     how many rounds the group plays; 0 outside a group
     */
    data class Step(
        val startSec: Double,
        val endSec: Double,
        val kph: Double,
        val grade: Double,
        val label: String,
        val groupName: String,
        val group: Int,
        val round: Int,
        val rounds: Int,
        /** Where a ramp ends; equal to [kph] and [grade] on a flat phase. */
        val endKph: Double = kph,
        val endGrade: Double = grade,
        /**
         * A distance phase's metres, or null for a timed one. Its [endSec]
         * is then an estimate at its speed, kept so the clock, the counter
         * and the HUD's bars have something to draw; [advance] moves it to
         * whenever the distance is actually reached.
         */
        val meters: Double? = null,
    ) {
        val ramped: Boolean get() = endKph != kph || endGrade != grade

        private fun along(t: Double): Double =
            if (endSec <= startSec) 0.0 else ((t - startSec) / (endSec - startSec)).coerceIn(0.0, 1.0)

        /** The speed at [t] seconds into the workout: a straight line over the phase. */
        fun kphAt(t: Double): Double = kph + (endKph - kph) * along(t)

        /** The grade at [t] seconds into the workout. */
        fun gradeAt(t: Double): Double = grade + (endGrade - grade) * along(t)
    }

    // --- bounds: guards against a mistyped value, not judgements --------------
    const val MIN_SEC = 5
    /**
     * Six hours, a phase or a workout. A plan's long run is one phase, and
     * its longest is past three hours at an easy pace; the editor's own
     * stepper still stops at an hour a phase.
     */
    const val MAX_SEC = 6 * 60 * 60
    const val MAX_ROUNDS = 50
    const val MAX_PHASES = 100
    const val MAX_TOTAL_SEC = 6 * 60 * 60
    /** A distance phase: one stride's worth up to past a marathon. */
    const val MIN_M = 50.0
    const val MAX_M = 50_000.0
    const val MAX_NAME = 40
    const val MAX_PART_NAME = 24
    /** Above any treadmill's belt, so a km/h value cannot be mistaken for m/s or mph scaled twice. */
    const val MAX_KPH = 30.0
    const val MIN_GRADE = -10.0
    const val MAX_GRADE = 30.0

    private const val MPH = 1.609344
    private fun mph(v: Double) = Math.round(v * MPH * 1000.0) / 1000.0

    /**
     * The owner's three presets (6 Dec 2026), taken from a published beginner,
     * intermediate and advanced plan. Where it gave a range the middle was
     * chosen, and where it gave no speed (the intermediate sprint) 7.0 mph was
     * chosen. Written in mph because that is how they were given, and stored in
     * km/h like everything else.
     *
     * The warm-up and cool-down are phases like any other. The owner added them
     * to the presets later the same day, having already chosen that HIIT skips
     * the console's own warm-up and cool-down. Warm-up: 5 min of quick walking
     * at 3.0–3.5 mph, so 3.25. Cool-down "gradually lowering from 3.5 to 2.5
     * mph" over 3–5 min: four 1-minute steps, at values that read cleanly in
     * mph. The intermediate cool-down, "walking on a comfortable incline", is
     * 5 min at 3.0 mph and 3%.
     *
     * Owner decision D-1 (13 Dec 2026): the step-down is now what the plan
     * described, one 4-minute phase ramping from 3.5 to 2.5 mph. The four
     * 1-minute steps it replaces are kept as [LEGACY_PRESETS], so a console
     * whose hiit.json still holds them untouched gets the ramp.
     */
    private fun warmUp() = Item.Single(Phase("Warm-up", 5 * 60, mph(3.25), 0.0))
    private fun rampDown() = listOf(Item.Single(Phase("Cool-down", 4 * 60, mph(3.5), 0.0, endKph = mph(2.5))))
    private fun stepDown() = listOf(3.5, 3.2, 2.8, 2.5).map { Item.Single(Phase("Cool-down", 60, mph(it), 0.0)) }

    val PRESETS: List<Workout> = listOf(
        Workout("preset-beginner", "Beginner", "beginner", listOf(warmUp()) + listOf(
            Item.Grouped(Group("Intervals", 6, listOf(
                Phase("Jog", 30, mph(5.0), 0.0),
                Phase("Walk", 90, mph(2.75), 0.0),
            ))),
        ) + rampDown()),
        Workout("preset-intermediate", "Intermediate", "intermediate", listOf(
            warmUp(),
            Item.Grouped(Group("Intervals", 6, listOf(
                Phase("Sprint", 30, mph(7.0), 6.0),
                Phase("Walk", 120, mph(2.75), 0.0),
            ))),
            Item.Single(Phase("Cool-down", 5 * 60, mph(3.0), 3.0)),
        )),
        Workout("preset-advanced", "Advanced", "advanced", listOf(warmUp()) + listOf(
            Item.Grouped(Group("Intervals", 6, listOf(
                Phase("Base", 120, mph(6.0), 0.0),
                Phase("Push", 120, mph(7.0), 0.0),
                Phase("Sprint", 120, mph(8.5), 0.0),
            ))),
        ) + rampDown()),
    )

    /**
     * Presets as they shipped before D-1, with the 4-step cool-down. A stored
     * preset equal to one of these was never edited, so it is read as today's
     * default; one that differs was edited by somebody and is left alone.
     */
    private val LEGACY_PRESETS: List<Workout> = PRESETS.map { w ->
        if (w.id == "preset-intermediate") w
        else w.copy(items = w.items.dropLast(1) + stepDown())
    }.filter { it.id != "preset-intermediate" }

    fun preset(id: String): Workout? = PRESETS.firstOrNull { it.id == id }

    /**
     * Play the workout out into the steps the console runs, clamped to what
     * the board reports it can do. The clamp follows the same rules as
     * `paceKph` and [Plan.resolve], and never uses `coerceIn` on a range that
     * might be empty.
     */
    fun expand(w: Workout, minKph: Double, maxKph: Double, minGrade: Double, maxGrade: Double): List<Step> {
        val out = ArrayList<Step>()
        var t = 0.0
        var phaseNo = 0
        var groupNo = 0
        fun label(p: Phase, n: Int) = p.name.ifBlank { "Phase $n" }
        fun add(p: Phase, n: Int, group: String, round: Int, rounds: Int) {
            val g = if (rounds > 0) groupNo else 0
            fun k(v: Double) = v.coerceAtMost(maxKph).coerceAtLeast(minKph)
            fun gr(v: Double) = v.coerceAtMost(maxGrade).coerceAtLeast(minGrade)
            // A distance phase lasts as long as it takes at the clamped speed:
            // the belt cannot run faster than the board allows, so neither
            // can the estimate.
            val sec = p.estSec(k(p.kph))
            out.add(Step(t, t + sec, k(p.kph), gr(p.grade), label(p, n), group, g, round, rounds,
                endKph = k(p.endKph ?: p.kph), endGrade = gr(p.endGrade ?: p.grade), meters = p.meters))
            t += sec
        }
        for (item in w.items) when (item) {
            is Item.Single -> { phaseNo++; add(item.phase, phaseNo, "", 0, 0) }
            is Item.Grouped -> {
                groupNo++
                val g = item.group
                val name = g.name.ifBlank { "Group $groupNo" }
                val first = phaseNo + 1
                for (r in 1..g.rounds) {
                    g.phases.forEachIndexed { i, p -> add(p, first + i, name, r, g.rounds) }
                }
                phaseNo += g.phases.size
            }
        }
        return out
    }

    /** The step running at [elapsedSec], or -1 once the workout is over. */
    fun indexAt(steps: List<Step>, elapsedSec: Double): Int =
        steps.indexOfFirst { elapsedSec < it.endSec }

    /** When the group that [idx] belongs to finishes its last round, or -1 outside a group. */
    fun groupEndSec(steps: List<Step>, idx: Int): Double {
        val s = steps.getOrNull(idx) ?: return -1.0
        if (s.group == 0) return -1.0
        var j = idx
        while (j + 1 < steps.size && steps[j + 1].group == s.group) j++
        return steps[j].endSec
    }

    // --- running it: time or distance ------------------------------------------

    /**
     * Where a workout has got to after one poll.
     *
     * @param idx          the phase now running; `steps.size` once it is over
     * @param steps        the same steps, retimed if a phase ended early or
     *                     late; the same list object when nothing moved
     * @param phaseStartM  workout metres the running phase is measured from
     * @param changed      a phase ended on this poll
     */
    data class Progress(val idx: Int, val steps: List<Step>, val phaseStartM: Double, val changed: Boolean)

    /** A distance phase that has run past its estimate is given this much more, so the plan is not resent every poll. */
    const val STRETCH_SLACK_SEC = 10.0

    /**
     * Move the workout on: pure, so the rules are pinned by HiitTest.
     *
     * A timed phase ends at its [Step.endSec]. A distance phase ends when the
     * metres since it began reach its target. The board counts whole metres
     * and is read every 200 ms, so a rep ends on the first reading at or past
     * the mark: at most one reading late, about a metre at a run.
     *
     * **No drift across reps.** When a distance phase ends, the next phase
     * is measured from the mark it was due at, not the reading that found
     * it. Any overshoot is carried into the next phase, so eight 400 m reps
     * with 400 m recoveries finish at exactly 6400 m on the board rather
     * than eight readings' worth past it. After a timed phase, or NEXT, the
     * next one starts from where the belt is.
     *
     * When a phase ends somewhere other than its planned second, the steps
     * after it move with it, so everything that reads the timetable (the
     * counter, the coach, the HUD's bars, the incline) sees the run as it is
     * actually going. A distance phase still short of its distance when its
     * estimate runs out is stretched rather than ended.
     *
     * @param t       the workout clock, seconds
     * @param m       workout metres, as the board counts them
     * @param skip    NEXT: end the running phase now, whatever it is
     */
    fun advance(steps: List<Step>, idx: Int, t: Double, m: Double, phaseStartM: Double, skip: Boolean): Progress {
        var i = idx.coerceAtLeast(0)
        var st = steps
        var startM = phaseStartM
        var changed = false
        var sk = skip
        while (i < st.size) {
            val s = st[i]
            val target = s.meters
            val done = sk || if (target != null) m - startM >= target - 1e-9 else t >= s.endSec
            if (!done) {
                if (target != null && t >= s.endSec) {
                    val left = (target - (m - startM)).coerceAtLeast(0.0)
                    st = retime(st, i, t + left / (s.kph.coerceAtLeast(0.1) / 3.6) + STRETCH_SLACK_SEC)
                }
                break
            }
            // A timed phase that simply ran out keeps the timetable as it was.
            if (target != null || sk) st = retime(st, i, t)
            startM = if (target != null && !sk) startM + target else m
            i++
            changed = true
            sk = false
        }
        return Progress(i, st, startM, changed)
    }

    /** [steps] with phase [i] ending at [endSec] and every later phase moved by as much. */
    fun retime(steps: List<Step>, i: Int, endSec: Double): List<Step> {
        val d = endSec - steps[i].endSec
        if (d == 0.0) return steps
        return steps.mapIndexed { j, s ->
            when {
                j < i -> s
                j == i -> s.copy(endSec = endSec)
                else -> s.copy(startSec = s.startSec + d, endSec = s.endSec + d)
            }
        }
    }

    /** Below this the belt is stopped or barely turning: no pace to time a distance by. */
    const val MIN_PACE_KPH = 1.0

    /**
     * Seconds left in the workout, for the HUD's countdown (owner, 23 Dec
     * 2026). A distance phase's [Step.endSec] is an estimate at the phase's
     * planned speed, so on a zone-steered easy day, or with the belt taken by
     * hand, the countdown ran at the plan's pace whatever the belt was doing
     * and only caught up when [advance] stretched the phase at the end.
     *
     * The running distance phase is timed from its metres left at [nowKph].
     * A later distance phase is timed at [nowKph] too while a zone has the
     * belt ([zoned]), since the zone keeps steering it there; otherwise the plan
     * will set its own speed, so its planned estimate stands. Timed phases
     * are their seconds. [nowKph] is the last moving setpoint: a pause holds
     * the countdown rather than falling back to the plan.
     *
     * @param idx        the running phase
     * @param t          the workout clock, seconds
     * @param metresLeft the running phase's metres still to go, or null for a timed phase
     */
    fun secondsLeft(steps: List<Step>, idx: Int, t: Double, metresLeft: Double?,
                    nowKph: Double, zoned: Boolean): Double {
        if (idx < 0 || idx >= steps.size) return 0.0
        val moving = nowKph >= MIN_PACE_KPH
        val cur = steps[idx]
        var left = if (cur.meters != null && metresLeft != null) {
            metresLeft / ((if (moving) nowKph else cur.kph).coerceAtLeast(0.1) / 3.6)
        } else (cur.endSec - t).coerceAtLeast(0.0)
        for (j in idx + 1 until steps.size) {
            val s = steps[j]
            left += if (s.meters != null && zoned && moving) s.meters / (nowKph / 3.6)
                    else s.endSec - s.startSec
        }
        return left
    }

    // --- JSON -----------------------------------------------------------------

    fun toJson(p: Phase): JSONObject = JSONObject()
        .put("type", "phase").put("name", p.name)
        .apply { if (p.meters != null) put("m", p.meters) else put("sec", p.sec) }
        .put("kph", p.kph).put("grade", p.grade)
        .apply {
            p.endKph?.let { put("end_kph", it) }
            p.endGrade?.let { put("end_grade", it) }
        }

    fun toJson(w: Workout): JSONObject {
        val items = JSONArray()
        for (it in w.items) when (it) {
            is Item.Single -> items.put(toJson(it.phase))
            is Item.Grouped -> {
                val ps = JSONArray()
                for (p in it.group.phases) ps.put(toJson(p))
                items.put(JSONObject().put("type", "group").put("name", it.group.name)
                    .put("rounds", it.group.rounds).put("phases", ps))
            }
        }
        return JSONObject()
            .put("id", w.id).put("name", w.name)
            .put("preset", w.preset ?: JSONObject.NULL)
            .put("totalSec", w.totalSec)
            .put("items", items)
    }

    fun listJson(list: List<Workout>): JSONArray {
        val arr = JSONArray()
        for (w in list) arr.put(toJson(w))
        return arr
    }

    /**
     * Read one workout as the page or the file gives it, or say why it was
     * refused. Bad input is refused rather than repaired: a workout that saved
     * as something other than what was typed is worse than one that did not
     * save.
     */
    fun parse(o: JSONObject): Result {
        val name = o.optString("name", "").trim()
        if (name.isEmpty()) return Result.Bad("give the workout a name")
        if (name.length > MAX_NAME) return Result.Bad("the name is too long")
        val itemsJ = o.optJSONArray("items") ?: return Result.Bad("no phases")
        val items = ArrayList<Item>()
        for (i in 0 until itemsJ.length()) {
            val j = itemsJ.optJSONObject(i) ?: return Result.Bad("item ${i + 1} is not readable")
            when (j.optString("type", "phase")) {
                "phase" -> items.add(Item.Single(parsePhase(j) ?: return Result.Bad("phase ${i + 1} is out of range")))
                "group" -> {
                    val rounds = j.optInt("rounds", 0)
                    if (rounds !in 1..MAX_ROUNDS) return Result.Bad("rounds must be 1 to $MAX_ROUNDS")
                    val gn = j.optString("name", "").trim()
                    if (gn.length > MAX_PART_NAME) return Result.Bad("a group name is too long")
                    val pj = j.optJSONArray("phases") ?: return Result.Bad("a group has no phases")
                    val ps = ArrayList<Phase>()
                    for (k in 0 until pj.length()) {
                        val p = pj.optJSONObject(k)?.let { parsePhase(it) }
                            ?: return Result.Bad("a phase in a group is out of range")
                        ps.add(p)
                    }
                    if (ps.isEmpty()) return Result.Bad("a group has no phases")
                    items.add(Item.Grouped(Group(gn, rounds, ps)))
                }
                else -> return Result.Bad("item ${i + 1} is not a phase or a group")
            }
        }
        val presetId = if (o.isNull("preset")) null else o.optString("preset", "").ifBlank { null }
        val w = Workout(o.optString("id", "").trim(), name, presetId, items)
        if (w.phases.isEmpty()) return Result.Bad("add at least one phase")
        if (w.phases.size > MAX_PHASES) return Result.Bad("at most $MAX_PHASES phases")
        if (w.totalSec > MAX_TOTAL_SEC) return Result.Bad("longer than ${MAX_TOTAL_SEC / 3600} hours")
        return Result.Ok(w)
    }

    private fun parsePhase(j: JSONObject): Phase? {
        val meters = if (j.has("m") && !j.isNull("m")) j.optDouble("m", Double.NaN) else null
        val sec = if (meters != null) 0 else j.optInt("sec", 0)
        val kph = j.optDouble("kph", Double.NaN)
        val grade = j.optDouble("grade", 0.0)
        val name = j.optString("name", "").trim()
        if (meters != null) {
            if (meters.isNaN() || meters < MIN_M || meters > MAX_M) return null
            if (j.has("end_kph") || j.has("end_grade")) return null
        } else if (sec !in MIN_SEC..MAX_SEC) return null
        if (kph.isNaN() || kph <= 0.0 || kph > MAX_KPH) return null
        if (grade.isNaN() || grade < MIN_GRADE || grade > MAX_GRADE) return null
        if (name.length > MAX_PART_NAME) return null
        // Ramp ends: absent is flat; present must pass the same bounds as the start.
        val endKph = if (j.has("end_kph") && !j.isNull("end_kph")) j.optDouble("end_kph", Double.NaN) else null
        val endGrade = if (j.has("end_grade") && !j.isNull("end_grade")) j.optDouble("end_grade", Double.NaN) else null
        if (endKph != null && (endKph.isNaN() || endKph <= 0.0 || endKph > MAX_KPH)) return null
        if (endGrade != null && (endGrade.isNaN() || endGrade < MIN_GRADE || endGrade > MAX_GRADE)) return null
        return Phase(name, sec, kph, grade, endKph, endGrade, meters)
    }

    sealed class Result {
        data class Ok(val workout: Workout) : Result()
        data class Bad(val why: String) : Result()
    }

    // --- the library: pure list operations, so they can be tested -------------

    /**
     * Presets first, in their order, then everyone else's in the order they
     * were saved. A preset missing from the file comes back with its default,
     * because presets cannot be deleted. A damaged file must not be the way
     * round that rule.
     */
    fun withPresets(list: List<Workout>): List<Workout> {
        val presets = PRESETS.map { d ->
            val stored = list.firstOrNull { it.id == d.id }?.copy(preset = d.preset)
            // Untouched since an older default shipped: today's default.
            if (stored == null || LEGACY_PRESETS.any { it == stored }) d else stored
        }
        return presets + list.filter { w -> PRESETS.none { it.id == w.id } }
    }

    /** Insert or replace by id; a blank id gets [newId]. Returns the new list and what was saved. */
    fun save(list: List<Workout>, w: Workout, newId: () -> String): Pair<List<Workout>, Workout> {
        val d = preset(w.id)
        val fixed = when {
            d != null -> w.copy(preset = d.preset)
            w.id.isBlank() || w.id.startsWith("preset-") -> w.copy(id = newId(), preset = null)
            else -> w.copy(preset = null)
        }
        val i = list.indexOfFirst { it.id == fixed.id }
        return Pair(if (i >= 0) list.toMutableList().also { it[i] = fixed } else list + fixed, fixed)
    }

    /** Presets cannot be deleted. Restore one instead. */
    fun delete(list: List<Workout>, id: String): List<Workout> =
        if (preset(id) != null) list else list.filter { it.id != id }

    fun restore(list: List<Workout>, id: String): List<Workout> {
        val d = preset(id) ?: return list
        return list.map { if (it.id == id) d else it }
    }

    /**
     * Console-wide storage in one file, `hiit.json`, beside `routes.json`.
     *
     * A file rather than a prefs key because [Settings.resetSettings] keeps
     * only the people and the UI choice. Resetting the treadmill's settings
     * should not throw away the workouts everyone built. The file is written
     * whole and then renamed into place, as History is, because the console
     * losing power mid-write is an ordinary event here.
     */
    class Store(private val file: File) {
        private var list: List<Workout> = load()

        @Synchronized fun all(): List<Workout> = list
        @Synchronized fun byId(id: String): Workout? = list.firstOrNull { it.id == id }
        @Synchronized fun json(): String = listJson(list).toString()

        @Synchronized fun save(w: Workout): Workout {
            val (next, saved) = save(list, w) { "w" + System.currentTimeMillis().toString(36) }
            list = next
            write()
            return saved
        }

        @Synchronized fun delete(id: String) { list = delete(list, id); write() }
        @Synchronized fun restore(id: String) { list = restore(list, id); write() }

        private fun load(): List<Workout> {
            if (!file.exists()) return PRESETS
            return try {
                val arr = JSONArray(file.readText())
                val out = ArrayList<Workout>()
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i)?.let { parse(it) }
                    // One workout that no longer parses is skipped, not the file.
                    if (r is Result.Ok && r.workout.id.isNotBlank()) out.add(r.workout)
                }
                withPresets(out)
            } catch (e: Exception) {
                // Unreadable: run on the presets, and leave the file alone
                // until the next save, so a bad file can still be read off
                // the console by hand.
                PRESETS
            }
        }

        private fun write() {
            val text = listJson(list).toString()
            try {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
            } catch (_: Exception) {
                // Held in memory regardless; the caller logs what it saved.
            }
        }
    }
}
