package dev.stride.hud

/**
 * What to run next, and what else could be run instead: one answer for the
 * welcome screen's Up Next card, the day view, START and the outdoor form,
 * so they can never disagree about which plan slot a run is credited to.
 *
 * A **slot** is a plan day on the belt (week, weekday). Its **effective
 * date** is the day it now falls on: its own date, or where its latest move
 * put it. The date-only rule the Today card used before (`dayFor(today)`)
 * never saw a run moved into today, and offered a moved-away run on its old
 * day.
 *
 * Credit and dates are separate on purpose. A run started from here is
 * logged against the slot it was chosen as (Session.week/weekday) on the
 * day it was actually run (Session.date); choosing a different slot never
 * writes a move, so the calendar does not change.
 *
 * Pure, like TrainingPlan's own rules: PlanScheduleTest pins it.
 */
object PlanSchedule {

    /** How far ahead Choose another run looks. */
    const val AHEAD_DAYS = 7

    /**
     * One plan slot as it stands.
     *
     * @param date       the slot's own calendar day
     * @param effective  the day it falls on now (its latest move, else [date])
     * @param standing   due (today), missed (gone by), upcoming, or done
     * @param partial    the best partial share so far, when there is one and
     *                   the slot is not done: starting again is a new attempt
     * @param early      done before its effective date
     */
    data class Slot(
        val week: Int, val weekday: Int, val entry: PlanData.Entry,
        val date: Long, val effective: Long,
        val standing: String, val partial: Double?, val moved: Boolean, val early: Boolean,
    )

    /**
     * The Up Next answer.
     *
     * @param state  clockUnset, notStarted, due, chooseToday, doneToday,
     *               restToday or finished
     * @param due    what is due today, not done (one for `due`, more for
     *               `chooseToday`)
     * @param next   the next upcoming slot after today, for the rest, done
     *               and not-started states; never one due today
     */
    data class UpNext(val state: String, val due: List<Slot>, val next: Slot?)

    /** Week 1 Monday plus the slot's offset. */
    fun dateOf(start: Long, week: Int, weekday: Int): Long = start + (week - 1) * 7L + weekday

    /**
     * Every slot on the belt, in plan order. [sessions] are the enrolment's
     * own (Store.sessions(person, e)). With the clock unset ([today] null)
     * nothing has gone by: every slot reads as upcoming or done.
     */
    fun slots(plan: PlanData.Plan, start: Long, sessions: List<TrainingPlan.Session>, today: Long?): List<Slot> {
        val bySlot = sessions.groupBy { it.week to it.weekday }
        val out = ArrayList<Slot>()
        plan.weeks.forEachIndexed { wi, wk ->
            wk.days.forEachIndexed { d, day ->
                if (!PlanWorkout.onTreadmill(day.entry)) return@forEachIndexed
                val w = wi + 1
                val own = dateOf(start, w, d)
                val mine = bySlot[w to d].orEmpty()
                // A move back onto its own date is no move (TrainingPlan.dayStatus).
                val move = latestMove(mine)?.takeIf { TrainingPlan.epochDay(it.date) != own }
                val eff = move?.let { TrainingPlan.epochDay(it.date) } ?: own
                val st = TrainingPlan.dayStatus(day.entry, own, today ?: (start - 1), mine)
                val done = st.status == "done"
                val runs = mine.filter { it.status != "moved" }
                val early = done && runs.any { it.status == "done" && (TrainingPlan.epochDay(it.date) ?: eff) < eff }
                val standing = when {
                    done -> "done"
                    today == null -> "upcoming"
                    eff == today -> "due"
                    eff < today -> "missed"
                    else -> "upcoming"
                }
                val partial = if (!done && runs.isNotEmpty()) st.share else null
                out.add(Slot(w, d, day.entry, own, eff, standing, partial, move != null, early))
            }
        }
        return out
    }

    /** The move that holds: the latest one written. */
    fun latestMove(slotSessions: List<TrainingPlan.Session>): TrainingPlan.Session? =
        slotSessions.filter { it.status == "moved" }.maxByOrNull { it.at }

    /**
     * What already falls on [to], other than the slot being moved: a run
     * there by its own date or moved in, and not yet done. A move onto it is
     * refused rather than swapped or stacked (handoff: block occupied
     * destinations in this release). Null when the day is free.
     */
    fun occupant(plan: PlanData.Plan, start: Long, sessions: List<TrainingPlan.Session>, today: Long?,
                 week: Int, weekday: Int, to: Long): Slot? =
        slots(plan, start, sessions, today).firstOrNull {
            !(it.week == week && it.weekday == weekday) && it.effective == to && it.standing != "done"
        }

    /**
     * Whether move [moveId] can still be undone: it is the last thing logged
     * for its slot. A run, an outdoor log, a check-off or another move since
     * means the day has moved on, and Undo would rewrite more than the move.
     */
    fun canUndo(slotSessions: List<TrainingPlan.Session>, moveId: String): Boolean {
        val last = slotSessions.maxByOrNull { it.at } ?: return false
        return last.id == moveId && last.status == "moved"
    }

    fun upNext(plan: PlanData.Plan, start: Long, sessions: List<TrainingPlan.Session>, today: Long?): UpNext {
        if (today == null) return UpNext("clockUnset", emptyList(), null)
        val all = slots(plan, start, sessions, today)
        val ahead = all.filter { it.standing == "upcoming" && it.effective > today }
            .sortedWith(compareBy({ it.effective }, { it.week }, { it.weekday }))
        val next = ahead.firstOrNull()
        if (today < start) return UpNext("notStarted", emptyList(), next)
        // Two due the same day come in date-then-plan order, so the list
        // reads the same every time it is opened.
        val due = all.filter { it.standing == "due" }.sortedWith(compareBy({ it.date }, { it.week }, { it.weekday }))
        return when {
            due.size == 1 -> UpNext("due", due, next)
            due.size > 1 -> UpNext("chooseToday", due, next)
            all.any { it.standing == "done" && it.effective == today } -> UpNext("doneToday", emptyList(), next)
            next != null -> UpNext("restToday", emptyList(), next)
            else -> UpNext("finished", emptyList(), null)
        }
    }

    /**
     * Choose another run: today's runs, then upcoming ones up to
     * [AHEAD_DAYS] ahead, then this week's missed ones, latest first. A
     * missed run is offered, never put in today's place.
     */
    fun choices(plan: PlanData.Plan, start: Long, sessions: List<TrainingPlan.Session>, today: Long?): List<Slot> {
        if (today == null) return emptyList()
        val all = slots(plan, start, sessions, today)
        val order = compareBy<Slot>({ it.effective }, { it.week }, { it.weekday })
        val due = all.filter { it.standing == "due" }.sortedWith(order)
        val ahead = all.filter { it.standing == "upcoming" && it.effective <= today + AHEAD_DAYS }.sortedWith(order)
        val monday = TrainingPlan.mondayOf(today)
        val missed = all.filter { it.standing == "missed" && it.effective >= monday }.sortedWith(order).reversed()
        return due + ahead + missed
    }
}
