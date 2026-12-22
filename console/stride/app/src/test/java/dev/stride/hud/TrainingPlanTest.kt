package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TrainingPlanTest {

    private val tp = TrainingPlan
    private fun day(iso: String) = tp.epochDay(iso)!!
    private val plan8 = PlanData.IndexEntry("5k-beginner", "5k", "beginner", null, 8, 3, 4828.032, 1, "x")

    // --- calendar -------------------------------------------------------------------

    @Test fun datesRoundTripAndWeekdaysAreRight() {
        assertEquals(0L, day("1970-01-01"))
        assertEquals(3, tp.weekday(0))                         // a Thursday
        assertEquals("2026-12-20", tp.iso(day("2026-12-20")))
        assertEquals(6, tp.weekday(day("2026-12-20")))         // a Sunday
        assertEquals("2026-12-14", tp.iso(tp.mondayOf(day("2026-12-20"))))
        assertEquals("2026-12-21", tp.iso(tp.mondayOf(day("2026-12-21"))))
        assertEquals("2028-02-29", tp.iso(day("2028-02-28") + 1))
        assertEquals("2100-03-01", tp.iso(day("2100-02-28") + 1))   // not a leap year
        // Every day across a few years survives the round trip.
        val a = day("2024-01-01")
        for (d in a until a + 4 * 366) assertEquals(d, tp.epochDay(tp.iso(d)))
    }

    @Test fun impossibleDatesAreRefusedNotRolledOver() {
        assertNull(tp.epochDay("2026-02-29"))
        assertNull(tp.epochDay("2026-13-01"))
        assertNull(tp.epochDay("2026-04-31"))
        assertNull(tp.epochDay("26-1-1"))
        assertNull(tp.epochDay(""))
        assertNull(tp.epochDay(null))
        assertNotNull(tp.epochDay("2028-02-29"))
    }

    // --- enrolment ------------------------------------------------------------------

    private fun ok(r: TrainingPlan.Result<TrainingPlan.Enrollment>) = (r as TrainingPlan.Result.Ok).value
    private fun bad(r: TrainingPlan.Result<TrainingPlan.Enrollment>) = r is TrainingPlan.Result.Bad

    @Test fun aStartDateIsAMondayNoEarlierThanThisWeek() {
        val today = day("2026-12-17")                          // a Thursday
        val e = ok(tp.enroll(plan8, today, "2026-12-21", null))
        assertEquals("2026-12-21", e.startDate)
        assertNull(e.raceDate)
        assertEquals(1, e.planVersion)
        assertEquals("active", e.status)
        // This week's Monday, already past, is allowed: those days are missed.
        assertEquals("2026-12-14", ok(tp.enroll(plan8, today, "2026-12-14", null)).startDate)
        assertTrue(bad(tp.enroll(plan8, today, "2026-12-07", null)))   // an earlier week
        assertTrue(bad(tp.enroll(plan8, today, "2026-12-22", null)))   // a Tuesday
        assertTrue(bad(tp.enroll(plan8, today, "2028-01-03", null)))   // over a year away
        assertTrue(bad(tp.enroll(plan8, today, null, null)))
        assertTrue(bad(tp.enroll(plan8, today, "2026-12-21", "2027-02-14")))
    }

    @Test fun aRaceDateCountsBackSoTheRaceFallsInTheLastWeek() {
        val today = day("2026-12-17")
        // A Sunday race: week 8's Sunday, the day the plan's race sits on.
        val e = ok(tp.enroll(plan8, today, null, "2027-02-14"))
        assertEquals("2027-02-14", e.raceDate)
        assertEquals("2026-12-21", e.startDate)
        assertEquals(TrainingPlan.PlanDay(8, 6), tp.dayFor(e, 8, day("2027-02-14")))
        // A Saturday race lands in the same week.
        assertEquals("2026-12-21", ok(tp.enroll(plan8, today, null, "2027-02-13")).startDate)
        // A race three weeks out joins the plan part way through.
        val late = ok(tp.enroll(plan8, today, null, "2027-01-03"))
        assertEquals(6, tp.dayFor(late, 8, today)!!.week)
        assertTrue(bad(tp.enroll(plan8, today, null, "2026-12-16")))   // already run
    }

    @Test fun dayForCountsFromWeekOneMonday() {
        val e = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-21", null, "active")
        assertNull(tp.dayFor(e, 8, day("2026-12-20")))
        assertEquals(TrainingPlan.PlanDay(1, 0), tp.dayFor(e, 8, day("2026-12-21")))
        assertEquals(TrainingPlan.PlanDay(2, 2), tp.dayFor(e, 8, day("2026-12-30")))
        assertEquals(TrainingPlan.PlanDay(8, 6), tp.dayFor(e, 8, day("2027-02-14")))
        assertNull(tp.dayFor(e, 8, day("2027-02-15")))
    }

    // --- pace -----------------------------------------------------------------------

    private fun seed(m: Double, s: Double) = (tp.seedFromRace(m, s) as TrainingPlan.Result.Ok).value

    @Test fun aThirtyMinute5kSeedsPacesAroundTenKmh() {
        val p = seed(5000.0, 30 * 60.0)                        // 10.0 km/h
        assertEquals(7.8, p.easy, 1e-9)
        assertEquals(9.5, p.fast, 1e-9)
        assertEquals(9.3, p.tempo, 1e-9)                       // just under 10k pace: a tempo run's peak
        assertEquals(10.3, p.interval, 1e-9)
        assertEquals(7.0, p.recovery, 1e-9)
        assertEquals(TrainingPlan.WALK_KPH, p.walk, 0.0)
        // Slowest to fastest, as the names promise.
        assertTrue(p.recovery < p.easy && p.easy < p.tempo && p.tempo < p.fast && p.fast < p.interval)
    }

    @Test fun otherDistancesAreCarriedToTheSame5kAnchor() {
        // A 10k in 62:33 is, by the same exponent, a 30-minute 5k.
        val p = seed(10000.0, 30 * 60.0 * Math.pow(2.0, 1.06))
        assertEquals(seed(5000.0, 1800.0), p)
        assertTrue(tp.seedFromRace(7000.0, 2400.0) is TrainingPlan.Result.Bad)   // not a listed distance
        assertTrue(tp.seedFromRace(5000.0, 0.0) is TrainingPlan.Result.Bad)
        assertTrue(tp.seedFromRace(5000.0, 600.0) is TrainingPlan.Result.Bad)    // 30 km/h
        assertTrue(tp.seedFromRace(5000.0, 3 * 3600.0) is TrainingPlan.Result.Bad)
    }

    @Test fun profilesOutOfRangeAreRefused() {
        val p = seed(5000.0, 1800.0)
        assertNull(tp.checkProfile(p))
        assertNotNull(tp.checkProfile(p.copy(easy = 0.5)))
        assertNotNull(tp.checkProfile(p.copy(interval = 31.0)))
        assertNotNull(tp.checkProfile(p.copy(tempo = Double.NaN)))
        // An old file without a walk speed reads with the default.
        val j = tp.json(p); j.remove("walk")
        assertEquals(TrainingPlan.WALK_KPH, tp.parseProfile(j)!!.walk, 0.0)
    }

    // --- storage --------------------------------------------------------------------

    @Test fun storeKeepsOnePlanAndMovesTheOldOneToPast() {
        val dir = Files.createTempDirectory("plans").toFile()
        val s = TrainingPlan.Store(dir)
        assertNull(s.state("alex").enrollment)
        val pace = seed(5000.0, 1800.0)
        val a = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-21", null, "active")
        s.enroll("alex", a, pace)
        // The store gives each enrolment its own id; the rest is as given.
        val aId = s.state("alex").enrollment!!.id
        assertEquals(a.copy(id = aId), s.state("alex").enrollment)
        assertEquals(pace, s.state("alex").pace)
        assertNull(s.state("sam").enrollment)                   // per person

        val b = a.copy(startDate = "2027-01-04")
        s.enroll("alex", b, pace.copy(easy = 8.0))
        val st = TrainingPlan.Store(dir).state("alex")          // re-read from disk
        assertEquals(b.copy(id = st.enrollment!!.id), st.enrollment)
        assertTrue(st.enrollment!!.id != aId)
        assertEquals(8.0, st.pace!!.easy, 0.0)
        assertEquals(listOf(a.copy(status = "stopped", id = aId)), st.past)

        s.stop("alex")
        assertNull(s.state("alex").enrollment)
        assertEquals(2, s.state("alex").past.size)
        dir.deleteRecursively()
    }

    @Test fun storeKeepsKeysItDoesNotKnowAndRefusesPathsAsIds() {
        val dir = Files.createTempDirectory("plans").toFile()
        java.io.File(dir, "alex.json").writeText(JSONObject().put("sessions", org.json.JSONArray().put(1)).toString())
        val s = TrainingPlan.Store(dir)
        s.savePace("alex", seed(5000.0, 1800.0))
        assertEquals(1, JSONObject(java.io.File(dir, "alex.json").readText()).getJSONArray("sessions").length())
        var refused = false
        try { s.state("../x") } catch (_: IllegalArgumentException) { refused = true }
        assertTrue(refused)
        dir.deleteRecursively()
    }

    // --- sessions and adherence (step 4) ---------------------------------------------

    private val byM = TrainingPlan.Planned(3200.0, 1300.0, true)
    private val bySec = TrainingPlan.Planned(4800.0, 1800.0, false)
    private fun sess(status: String, m: Double? = null, sec: Double? = null, date: String = "2026-12-22",
                     planned: TrainingPlan.Planned = byM, at: Long = 1L, week: Int = 2, weekday: Int = 1) =
        TrainingPlan.Session("s$at", "5k-beginner", 1, "2026-12-14", week, weekday, date, "treadmill", status,
            planned, m, sec, at = at)

    @Test fun ninetyPerCentOfTheDaysOwnMeasureIsDone() {
        assertEquals("done", tp.runStatus(byM, 2880.0, 10.0))       // 90 % of the metres, whatever the time
        assertEquals("partial", tp.runStatus(byM, 2879.0, 9999.0))
        assertEquals("done", tp.runStatus(bySec, 0.0, 1620.0))      // a time day goes by its seconds
        assertEquals("partial", tp.runStatus(bySec, 99999.0, 1619.0))
        assertEquals("partial", tp.runStatus(byM, null, null))      // nothing measured is not done
        assertEquals(0.5, tp.share(byM, 1600.0, null)!!, 1e-9)
    }

    @Test fun aRestDayIsDoneOnceItComesAndTheRestByTheirSessions() {
        val rest = PlanData.Entry.Off("rest")
        val easy = PlanData.Entry.Steady("easy", 2414.016, null)
        val today = day("2026-12-22")
        assertEquals("rest", tp.dayStatus(rest, today - 1, today, emptyList()).status)
        assertEquals("rest", tp.dayStatus(rest, today, today, emptyList()).status)
        assertEquals("planned", tp.dayStatus(rest, today + 1, today, emptyList()).status)
        assertEquals("skipped", tp.dayStatus(easy, today - 1, today, emptyList()).status)
        assertEquals("today", tp.dayStatus(easy, today, today, emptyList()).status)
        assertEquals("planned", tp.dayStatus(easy, today + 1, today, emptyList()).status)
        // A done run beats a partial one, and a run beats a move.
        val partial = sess("partial", 1000.0, at = 1)
        val done = sess("done", 3100.0, at = 2)
        val moved = sess("moved", date = "2026-12-24", at = 3)
        assertEquals("done", tp.dayStatus(easy, today, today, listOf(partial, done, moved)).status)
        assertEquals("partial", tp.dayStatus(easy, today - 3, today, listOf(partial, moved)).status)
        val m = tp.dayStatus(easy, today - 3, today, listOf(moved))
        assertEquals("moved", m.status); assertEquals("2026-12-24", m.movedTo)
    }

    @Test fun theWeekShareLeavesRestOut() {
        val rest = PlanData.Entry.Off("rest")
        val easy = PlanData.Entry.Steady("easy", 2000.0, null)
        val gym = PlanData.Entry.Off("strength")
        val entries = listOf(rest, easy, rest, easy, gym, easy, rest)
        fun st(s: String) = TrainingPlan.DayStatus(s, null, null)
        val statuses = listOf(st("rest"), st("done"), st("rest"), st("partial"), st("done"), st("planned"), st("rest"))
        assertEquals(0.5, tp.weekShare(entries, statuses)!!, 1e-9)      // 2 of 4
        assertNull(tp.weekShare(List(7) { rest }, List(7) { st("rest") }))
    }

    @Test fun aMoveIsToTodayOrLaterInsideThePlan() {
        val e = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-14", null, "active")
        val today = day("2026-12-22")
        assertNull(tp.checkMove(e, 8, today, "2026-12-22"))
        assertNull(tp.checkMove(e, 8, today, "2027-02-07"))             // the plan's last Sunday
        assertEquals("that is after the plan ends", tp.checkMove(e, 8, today, "2027-02-08"))
        assertEquals("that day has gone", tp.checkMove(e, 8, today, "2026-12-21"))
        assertEquals("not a date", tp.checkMove(e, 8, today, "soon"))
    }

    @Test fun anOutdoorRunNeedsDistanceAndTimeAndNothingElse() {
        assertNull(tp.checkOutdoor(5000.0, 1800.0, null, null, emptyList(), null))
        assertNull(tp.checkOutdoor(3200.0, 1100.0, 162, 7, listOf(95.0, null, 97.0), null))
        assertEquals("give the distance", tp.checkOutdoor(null, 1800.0, null, null, emptyList(), null))
        assertEquals("give the time", tp.checkOutdoor(5000.0, null, null, null, emptyList(), null))
        assertEquals("that distance and time are not a run", tp.checkOutdoor(5000.0, 60.0, null, null, emptyList(), null))
        assertEquals("effort is 1 to 10", tp.checkOutdoor(5000.0, 1800.0, null, 11, emptyList(), null))
        assertEquals("that heart rate is out of range", tp.checkOutdoor(5000.0, 1800.0, 0, null, emptyList(), null))
    }

    @Test fun aSessionRoundTripsWithBlanksStillBlank() {
        val s = TrainingPlan.Session("ab12cd34", "5k-beginner", 1, "2026-12-14", 2, 3, "2026-12-24", "outdoor_manual",
            "done", byM, 3210.0, 1250.0, avgHr = null, repSecs = listOf(96.0, null, 98.5), tempoSec = null,
            effort = 6, notes = "windy", at = 42L,
            segments = listOf(TrainingPlan.Segment("Rep", 300.0, 400.0, 900.0, 1300.0, 10.3)))
        val back = tp.parseSession(JSONObject(tp.json(s).toString()))!!
        assertEquals(s.copy(workout = null), back.copy(workout = null))
        assertNull(back.avgHr)                                          // blank, not 0
        assertNull(back.repSecs[1])
        assertNull(tp.parseSession(JSONObject(tp.json(s.copy(status = "maybe")).toString())))
    }

    @Test fun storeKeepsSessionsPerEnrolment() {
        val dir = Files.createTempDirectory("plans").toFile()
        val st = TrainingPlan.Store(dir)
        val e = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-14", null, "active")
        st.enroll("alex", e, seed(5000.0, 1800.0))
        st.addSession("alex", sess("done", 3200.0))
        st.addSession("alex", sess("partial", 100.0, at = 2).copy(planStart = "2026-10-05"))  // an earlier go at it
        assertEquals(2, TrainingPlan.Store(dir).sessions("alex").size)
        assertEquals(listOf("done"), st.sessions("alex", e).map { it.status })
        assertTrue(st.sessions("sam").isEmpty())
        dir.deleteRecursively()
    }

    /**
     * Stopping a plan and starting the same one again the same week made the
     * new enrolment inherit every run of the old (owner, 20 Dec 2026): plan,
     * version and week 1 Monday were all the same. Each enrolment now has an
     * id, and a session belongs to the enrolment it was logged under.
     */
    @Test fun theSamePlanStartedAgainStartsWithNoRuns() {
        val dir = Files.createTempDirectory("plans").toFile()
        val st = TrainingPlan.Store(dir)
        val e = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-14", null, "active")
        st.enroll("alex", e, seed(5000.0, 1800.0))
        val first = st.state("alex").enrollment!!
        assertEquals(8, first.id.length)
        st.addSession("alex", sess("done", 3200.0).copy(enrollmentId = first.id))
        assertEquals(1, st.sessions("alex", first).size)
        st.stop("alex")
        st.enroll("alex", e, seed(5000.0, 1800.0))
        val again = TrainingPlan.Store(dir).state("alex").enrollment!!
        assertTrue(again.id.isNotEmpty() && again.id != first.id)
        assertTrue(st.sessions("alex", again).isEmpty())
        assertEquals(1, st.sessions("alex").size)                 // the old run is kept, not deleted
        assertEquals(first.id, st.state("alex").past.single().id)
        dir.deleteRecursively()
    }

    /** An enrolment and its sessions from before ids keep matching as they did. */
    @Test fun storeRemovesOneSessionByIdAndNothingElse() {
        val dir = Files.createTempDirectory("plans").toFile()
        val st = TrainingPlan.Store(dir)
        st.addSession("alex", sess("done", 3200.0, at = 1))
        st.addSession("alex", sess("moved", date = "2026-12-24", at = 2))
        assertTrue(st.removeSession("alex", "s2"))
        assertEquals(listOf("s1"), st.sessions("alex").map { it.id })
        assertTrue(!st.removeSession("alex", "s2"))
        dir.deleteRecursively()
    }

    @Test fun anEnrolmentFromBeforeIdsKeepsItsRuns() {
        val dir = Files.createTempDirectory("plans").toFile()
        val st = TrainingPlan.Store(dir)
        val old = TrainingPlan.Enrollment("5k-beginner", 1, "2026-12-14", null, "active")   // no id
        st.addSession("alex", sess("done", 3200.0))                                         // no id either
        st.addSession("alex", sess("done", 100.0).copy(enrollmentId = "abcd1234"))           // a newer enrolment's
        assertEquals(listOf(3200.0), st.sessions("alex", old).map { it.actualM })
        dir.deleteRecursively()
    }

    @Test fun plannedFiguresComeFromTheBuiltDay() {
        val pace = TrainingPlan.PaceProfile(7.2, 9.0, 8.5, 10.0, 6.0, 5.0)
        val reps = PlanData.Day(PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null)), "")
        val p = tp.planned(PlanWorkout.build(reps, pace, "x")!!)
        assertEquals(6400.0, p.m, 1e-9)
        assertTrue(p.byDistance)
        assertEquals(8 * (400 / (10.0 / 3.6) + 400 / (6.0 / 3.6)), p.sec, 1e-6)
        val tempo = PlanData.Day(PlanData.Entry.Tempo(600, 1200, 600), "")
        val t = tp.planned(PlanWorkout.build(tempo, pace, "x")!!)
        assertEquals(false, t.byDistance)
        assertEquals(1800.0, t.sec, 1e-9)                               // the easy opening is the warm-up
    }

    @Test fun aSegmentKeepsHowItWasDrivenAndASessionItsZone() {
        val seg = TrainingPlan.Segment("Easy", 300.0, 2100.0, 800.0, 5800.0, 7.8, "guided", 1750.0)
        val s = TrainingPlan.Session(id = "g1", planId = "5k-beginner", planVersion = 1, planStart = "2026-12-07",
            week = 1, weekday = 2, date = "2026-12-09", source = "treadmill", status = "done",
            planned = TrainingPlan.Planned(5000.0, 0.0, true), actualM = 5000.0, actualSec = 1800.0,
            segments = listOf(seg), guidedZone = 2)
        val back = TrainingPlan.parseSession(JSONObject(TrainingPlan.json(s).toString()))!!
        assertEquals(seg, back.segments.single())
        assertEquals(2, back.guidedZone)
        // From before: no mode is fixed, no zone is null.
        val old = JSONObject(TrainingPlan.json(s).toString())
        old.getJSONArray("segments").getJSONObject(0).remove("mode")
        old.remove("guidedZone")
        val legacy = TrainingPlan.parseSession(old)!!
        assertEquals("fixed", legacy.segments.single().mode)
        assertNull(legacy.guidedZone)
    }
}
