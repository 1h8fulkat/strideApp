package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanScheduleTest {

    private val ps = PlanSchedule
    private fun day(iso: String) = TrainingPlan.epochDay(iso)!!

    private val start = day("2026-12-14")   // a Monday
    private val rest = PlanData.Entry.Off("rest")
    private val easy = PlanData.Entry.Steady("easy", 3000.0, null)
    private val long = PlanData.Entry.Steady("long", 6000.0, null)
    private val strength = PlanData.Entry.Off("strength")

    /** Rest, easy, rest, easy, strength, long, rest — three weeks of it. */
    private val week = listOf(rest, easy, rest, easy, strength, long, rest)
    private val plan = PlanData.Plan("t", 1, "5k", "beginner", null,
        (1..3).map { w -> PlanData.Week(w, week.map { PlanData.Day(it, "") }) })

    private fun planned() = TrainingPlan.Planned(3000.0, 1200.0, true)
    private fun run(week: Int, weekday: Int, date: String, m: Double, at: Long = 1) =
        TrainingPlan.Session("r$at", "t", 1, "2026-12-14", week, weekday, date, "treadmill",
            TrainingPlan.runStatus(planned(), m, null), planned(), m, null, at = at)
    private fun move(week: Int, weekday: Int, to: String, at: Long = 1) =
        TrainingPlan.Session("m$at", "t", 1, "2026-12-14", week, weekday, to, "move", "moved",
            TrainingPlan.Planned(0.0, 0.0, false), null, null, at = at)

    private fun up(today: String?, vararg s: TrainingPlan.Session) =
        ps.upNext(plan, start, s.toList(), today?.let { day(it) })

    @Test fun oneUnfinishedRunDueToday() {
        val u = up("2026-12-15")                                  // week 1 Tuesday, easy
        assertEquals("due", u.state)
        assertEquals(1 to 1, u.due.single().let { it.week to it.weekday })
        assertEquals(1 to 3, u.next!!.let { it.week to it.weekday })  // Thursday, not today
    }

    @Test fun aPartialRunIsStillDueAndSaysSo() {
        val u = up("2026-12-15", run(1, 1, "2026-12-15", 1200.0))
        assertEquals("due", u.state)
        assertEquals(0.4, u.due.single().partial!!, 1e-9)
    }

    @Test fun aRestDayShowsTheNextWorkoutAndItsDate() {
        val u = up("2026-12-16")                                  // Wednesday, rest
        assertEquals("restToday", u.state)
        assertTrue(u.due.isEmpty())
        assertEquals(day("2026-12-17"), u.next!!.effective)
    }

    @Test fun aStrengthDayIsNotARunAndReadsAsRest() {
        assertEquals("restToday", up("2026-12-18").state)         // Friday, strength
    }

    @Test fun todaysRunDoneShowsDoneAndTheNext() {
        val u = up("2026-12-15", run(1, 1, "2026-12-15", 3000.0))
        assertEquals("doneToday", u.state)
        assertEquals(day("2026-12-17"), u.next!!.effective)
    }

    @Test fun aRunMovedInMakesTwoDueAndTheRunnerChooses() {
        // Tuesday's run moved to Thursday, which has its own.
        val u = up("2026-12-17", move(1, 1, "2026-12-17"))
        assertEquals("chooseToday", u.state)
        assertEquals(listOf(1 to 1, 1 to 3), u.due.map { it.week to it.weekday })
        assertTrue(u.due[0].moved)
    }

    @Test fun aRunMovedAwayIsNotDueOnItsOldDay() {
        val u = up("2026-12-15", move(1, 1, "2026-12-16"))
        assertEquals("restToday", u.state)
        assertEquals(day("2026-12-16"), u.next!!.effective)
        assertEquals(1 to 1, u.next!!.let { it.week to it.weekday })
    }

    @Test fun theLatestMoveHolds() {
        val u = up("2026-12-16", move(1, 1, "2026-12-19", at = 1), move(1, 1, "2026-12-16", at = 2))
        assertEquals("due", u.state)
        assertEquals(day("2026-12-16"), u.due.single().effective)
    }

    @Test fun aMissedRunIsOfferedButNeverTakesTodaysPlace() {
        val u = up("2026-12-17")                                  // Tuesday's run never done
        assertEquals("due", u.state)
        assertEquals(1 to 3, u.due.single().let { it.week to it.weekday })
        val c = ps.choices(plan, start, emptyList(), day("2026-12-17"))
        assertEquals(listOf(1 to 3, 1 to 5, 2 to 1, 2 to 3, 1 to 1), c.map { it.week to it.weekday })
        assertEquals(listOf("due", "upcoming", "upcoming", "upcoming", "missed"), c.map { it.standing })
    }

    @Test fun choicesLookAWeekAheadAndMissedOnlyFromThisWeek() {
        // Monday of week 2: week 1's misses are last week's, so not offered;
        // seven days ahead reaches Monday 28th, short of week 3's Tuesday.
        val c = ps.choices(plan, start, emptyList(), day("2026-12-21"))
        assertEquals(listOf(2 to 1, 2 to 3, 2 to 5), c.map { it.week to it.weekday })
        assertTrue(c.none { it.standing == "missed" })
    }

    @Test fun aFutureSlotRunEarlyIsDoneEarlyAndLeavesUpNext() {
        // Thursday's run done on Tuesday, credited to Thursday; Tuesday's own still due.
        val s = arrayOf(run(1, 3, "2026-12-15", 3000.0))
        val u = up("2026-12-15", *s)
        assertEquals("due", u.state)
        assertEquals(1 to 1, u.due.single().let { it.week to it.weekday })
        assertEquals(1 to 5, u.next!!.let { it.week to it.weekday })   // Saturday, Thursday is done
        val thu = ps.slots(plan, start, s.toList(), day("2026-12-15")).first { it.week == 1 && it.weekday == 3 }
        assertEquals("done", thu.standing)
        assertTrue(thu.early)
        // On Thursday itself it reads done; Up Next does not offer it again.
        assertEquals("doneToday", up("2026-12-17", *s).state)
    }

    @Test fun aRunDoneOnItsDayIsNotEarly() {
        val s = listOf(run(1, 1, "2026-12-15", 3000.0))
        assertFalse(ps.slots(plan, start, s, day("2026-12-15")).first { it.weekday == 1 }.early)
    }

    @Test fun weekRolloverFollowsTheDateNotAWeekIndex() {
        // Sunday of week 1 is rest; Monday of week 2 too; next is week 2 Tuesday.
        assertEquals(day("2026-12-22"), up("2026-12-20").next!!.effective)
        // Week 1 Saturday's long run moved into week 2 Monday is due there.
        val u = up("2026-12-21", move(1, 5, "2026-12-21"))
        assertEquals("due", u.state)
        assertEquals(1 to 5, u.due.single().let { it.week to it.weekday })
    }

    @Test fun beforeWeekOneNothingIsDueAndTheFirstRunIsNext() {
        val u = up("2026-12-10")
        assertEquals("notStarted", u.state)
        assertEquals(day("2026-12-15"), u.next!!.effective)
    }

    @Test fun theClockUnsetGuessesNothing() {
        val u = up(null)
        assertEquals("clockUnset", u.state)
        assertNull(u.next)
        assertTrue(ps.choices(plan, start, emptyList(), null).isEmpty())
    }

    @Test fun noRunnableSlotLeftIsFinished() {
        assertEquals("finished", up("2027-01-03").state)          // week 3 Sunday, rest, nothing after
        assertEquals("finished", up("2027-02-01").state)          // after the plan
        // The last run day itself, still to run, is due rather than finished.
        assertEquals("due", up("2027-01-02").state)
    }
    // --- moving (step 5) -------------------------------------------------------------

    private fun occ(today: String, week: Int, weekday: Int, to: String, vararg s: TrainingPlan.Session) =
        ps.occupant(plan, start, s.toList(), day(today), week, weekday, day(to))

    @Test fun aDayWithItsOwnRunIsOccupied() {
        // Tuesday onto Thursday, which has its own easy run.
        assertEquals(1 to 3, occ("2026-12-15", 1, 1, "2026-12-17")!!.let { it.week to it.weekday })
        // Onto Wednesday, a rest day: free. Onto Friday, strength: not a run, free.
        assertNull(occ("2026-12-15", 1, 1, "2026-12-16"))
        assertNull(occ("2026-12-15", 1, 1, "2026-12-18"))
    }

    @Test fun aRunMovedInOccupiesItsNewDayAndFreesItsOld() {
        val m = move(1, 3, "2026-12-16")                           // Thursday's run now on Wednesday
        assertEquals(1 to 3, occ("2026-12-15", 1, 1, "2026-12-16", m)!!.let { it.week to it.weekday })
        assertNull(occ("2026-12-15", 1, 1, "2026-12-17", m))
    }

    @Test fun aDoneRunDoesNotHoldItsDay() {
        val r = run(1, 3, "2026-12-15", 3000.0)                    // Thursday's run done early
        assertNull(occ("2026-12-15", 1, 1, "2026-12-17", r))
    }

    @Test fun aRunMovedBackOntoItsOwnDayIsNotMoved() {
        val s = listOf(move(1, 1, "2026-12-16", at = 1), move(1, 1, "2026-12-15", at = 2))
        val tue = ps.slots(plan, start, s, day("2026-12-15")).first { it.week == 1 && it.weekday == 1 }
        assertFalse(tue.moved)
        assertEquals(day("2026-12-15"), tue.effective)
        assertEquals("due", tue.standing)
        assertEquals("today", TrainingPlan.dayStatus(easy, day("2026-12-15"), day("2026-12-15"), s).status)
    }

    @Test fun undoIsOnlyForTheLastThingLoggedForTheDay() {
        val m = move(1, 1, "2026-12-16", at = 1)
        assertTrue(ps.canUndo(listOf(m), m.id))
        assertFalse(ps.canUndo(listOf(m, run(1, 1, "2026-12-16", 1000.0, at = 2)), m.id))   // a run since
        assertFalse(ps.canUndo(listOf(m, move(1, 1, "2026-12-17", at = 2)), m.id))          // moved again since
        assertFalse(ps.canUndo(listOf(run(1, 1, "2026-12-15", 1000.0, at = 3)), "r3"))       // not a move
        assertFalse(ps.canUndo(emptyList(), m.id))
    }
}
