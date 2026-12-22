package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlanProgressTest {

    private val pp = PlanProgress

    /** The real 5K beginner plan: 8 weeks, Monday rest, the race on its last Sunday. */
    private val plan = (PlanData.parsePlan(JSONObject(File("src/main/assets/plans/5k-beginner.json").readText()))
        as PlanData.Result.Ok).value
    private val start = TrainingPlan.epochDay("2026-12-07")!!

    private fun iso(week: Int, weekday: Int) = TrainingPlan.iso(start + (week - 1) * 7L + weekday)

    private var n = 0
    private fun session(week: Int, weekday: Int, key: String, type: String, status: String = "done",
                        source: String = "treadmill", kph: Double? = 10.0, eff: Double? = null, sec: Double = 1800.0,
                        m: Double = 5000.0, flat: Boolean? = true, swapped: Boolean = false,
                        edited: Boolean = false, hr: Int? = 150): TrainingPlan.Session {
        n++
        return TrainingPlan.Session(
            id = "s$n", planId = plan.id, planVersion = plan.version, planStart = "2026-12-07",
            week = week, weekday = weekday, date = iso(week, weekday), source = source, status = status,
            planned = TrainingPlan.Planned(m, sec, true), actualM = m, actualSec = sec,
            edited = edited, swapped = swapped, avgHr = hr, at = n * 1000L,
            metrics = PlanMetrics.Metrics(key, type, if (source == "treadmill") "treadmill" else "outdoor",
                sec, m, kph, hr, null, eff, flat = flat),
        )
    }

    private val pace = TrainingPlan.PaceProfile(easy = 7.8, fast = 9.5, tempo = 9.0, interval = 10.3, recovery = 7.0, walk = 5.0)

    @Test fun eachKindOfRunIsItsOwnSeriesInDateOrder() {
        val s = listOf(
            session(2, 3, "easy", "easy", eff = 1.10),
            session(1, 1, "easy", "easy", eff = 1.05),
            session(2, 5, "easy", "long", eff = 1.12),
            session(2, 2, "interval:400m", "interval", kph = 12.0),
        )
        val got = pp.series(s, withOutdoor = false)
        assertEquals(listOf("easy", "interval:400m"), got.map { it.key })
        assertEquals("eff", got[0].measure)
        assertEquals(listOf(1.05, 1.10, 1.12), got[0].points.map { it.value })
        assertEquals("pace", got[1].measure)
        assertEquals(12.0, got[1].points.single().value, 1e-9)
    }

    @Test fun hillySwappedAndPulselessRunsAreNotPointsOnTheirChart() {
        val s = listOf(
            session(1, 1, "easy", "easy", eff = 1.05),
            session(1, 3, "easy", "easy", eff = 1.40, flat = false),        // climbed
            session(1, 5, "easy", "easy", eff = 1.30, swapped = true),      // the walker's own workout
            session(2, 1, "easy", "easy", eff = null, hr = null),           // no strap: no efficiency
        )
        assertEquals(listOf(1.05), pp.series(s, false).single().points.map { it.value })
    }

    @Test fun outdoorRunsAreAToggleButOutdoorTestsAlwaysCount() {
        val s = listOf(
            session(1, 1, "easy", "easy", eff = 1.05),
            session(1, 3, "easy", "easy", eff = 1.08, source = "outdoor_manual", flat = null),
            session(4, 6, "benchmark:5000m", "test", sec = 1700.0, source = "outdoor_manual", flat = null),
        )
        val without = pp.series(s, false)
        assertEquals(1, without.first { it.key == "easy" }.points.size)
        assertEquals(1700.0, without.first { it.key == "benchmark:5000m" }.points.single().value, 1e-9)
        val with = pp.series(s, true).first { it.key == "easy" }.points
        assertEquals(listOf(false, true), with.map { it.outdoor })
    }

    @Test fun partialAndEditedRunsStayOnTheTrendAndSaySo() {
        val s = listOf(
            session(1, 2, "tempo", "tempo", kph = 9.0, status = "partial"),
            session(2, 2, "tempo", "tempo", kph = 9.2, edited = true),
        )
        val p = pp.series(s, false).single().points
        assertEquals(listOf(true, false), p.map { it.partial })
        assertEquals(listOf(false, true), p.map { it.edited })
    }

    @Test fun weeksCountDaysGoneByAndLeaveOutRest() {
        // Thursday of week 2: week 1 whole, week 2 to today, weeks 3-8 ahead.
        val today = start + 7 + 3
        val wk1 = plan.weeks[0].days.indices.filter { !(plan.weeks[0].days[it].entry is PlanData.Entry.Off &&
            (plan.weeks[0].days[it].entry as PlanData.Entry.Off).type == "rest") }
        val first = wk1.first()
        val got = pp.weeks(plan, start, today, listOf(session(1, first, "easy", "easy", eff = 1.0)))
        assertEquals(8, got.size)
        assertEquals(wk1.size, got[0].asked)
        assertEquals(1, got[0].done)
        assertEquals(1.0 / wk1.size, got[0].share!!, 1e-9)
        val wk2SoFar = (0..3).count { d -> !(plan.weeks[1].days[d].entry.let { it is PlanData.Entry.Off && it.type == "rest" }) }
        assertEquals(wk2SoFar, got[1].asked)
        assertFalse(got[1].ahead)
        assertTrue(got.drop(2).all { it.ahead && it.share == null })
    }

    @Test fun aWholeTestProposesPacesFromItsOwnDistance() {
        // 3 km in 15:00 is 12 km/h; carried to 5 km by Riegel, then shared out.
        val s = listOf(session(4, 6, "benchmark:3000m", "test", m = 3000.0, sec = 900.0))
        val p = pp.proposal(s, emptySet(), pace)!!
        val want = (TrainingPlan.seedFromRun(3000.0, 900.0, 5.0) as TrainingPlan.Result.Ok).value
        assertEquals(want, p.proposed)
        assertEquals(5.0, p.proposed.walk, 0.0)          // a run says nothing about walking
        assertEquals("s$n", p.from.sessionId)
        // Answered either way, it is not asked again.
        assertNull(pp.proposal(s, setOf("s$n"), pace))
    }

    @Test fun onlyTheLatestWholeTestProposesAndNotWhenNothingChanges() {
        val half = session(4, 6, "benchmark:5000m", "test", status = "partial", m = 3000.0, sec = 900.0)
        assertNull(pp.proposal(listOf(half), emptySet(), pace))
        val older = session(2, 6, "benchmark:5000m", "test", sec = 1800.0)
        val newer = session(6, 6, "benchmark:5000m", "test", sec = 1650.0)
        assertEquals(newer.id, pp.proposal(listOf(older, newer), setOf(), pace)!!.from.sessionId)
        // The newest answered: the older one is history, not asked instead.
        assertNull(pp.proposal(listOf(older, newer), setOf(newer.id), pace))
        // A test that gives back the paces already held proposes nothing.
        val same = (TrainingPlan.seedFromRun(5000.0, 1650.0, 5.0) as TrainingPlan.Result.Ok).value
        assertNull(pp.proposal(listOf(newer), emptySet(), same))
    }

    @Test fun aShortDashSetsNoPaces() {
        assertTrue(TrainingPlan.seedFromRun(800.0, 180.0, 5.0) is TrainingPlan.Result.Bad)
        assertTrue(TrainingPlan.seedFromRun(1000.0, 300.0, 5.0) is TrainingPlan.Result.Ok)
        // The race form is unchanged: race distances only.
        assertTrue(TrainingPlan.seedFromRace(3000.0, 900.0) is TrainingPlan.Result.Bad)
    }

    @Test fun gainsAreSignedSoBetterIsAlwaysPositive() {
        val s = listOf(
            session(1, 1, "easy", "easy", eff = 1.00),
            session(8, 1, "easy", "easy", eff = 1.08),
            session(2, 6, "benchmark:5000m", "test", sec = 1800.0),
            session(8, 6, "benchmark:5000m", "race", sec = 1620.0),
            session(1, 2, "tempo", "tempo", kph = 9.0),
            session(7, 2, "tempo", "tempo", kph = 8.82),
        )
        val g = pp.gains(pp.series(s, true))
        assertEquals(listOf("benchmark:5000m", "easy", "tempo"), g.map { it.key })
        assertEquals(0.10, g[0].gain, 1e-9)              // 180 s off 1800 s
        assertEquals(0.08, g[1].gain, 1e-9)
        assertEquals(-0.02, g[2].gain, 1e-9)             // slower: a loss, not a gain
    }

    @Test fun thePlanIsOverAtItsEndOrOnceTheLastWeeksRaceIsRun() {
        val lastDay = start + plan.weeks.size * 7L - 1
        assertFalse(pp.finished(plan, start, lastDay, emptyList()))
        assertTrue(pp.finished(plan, start, lastDay + 1, emptyList()))
        val race = session(8, 6, "benchmark:5000m", "race", sec = 1700.0)
        assertTrue(pp.finished(plan, start, lastDay, listOf(race)))
        assertFalse(pp.finished(plan, start, lastDay, listOf(race.copy(status = "partial"))))
    }

    @Test fun theReportCountsDaysRunsAndDistance() {
        val end = start + plan.weeks.size * 7L
        val runDays = plan.weeks.sumOf { w -> w.days.count { !(it.entry is PlanData.Entry.Off && (it.entry as PlanData.Entry.Off).type == "rest") } }
        val s = listOf(
            session(1, 1, "easy", "easy", eff = 1.0, m = 2000.0, sec = 900.0),
            session(1, 3, "easy", "easy", eff = 1.0, m = 1000.0, sec = 500.0, status = "partial"),
        )
        val r = pp.report(plan, start, end + 30, s)
        assertEquals(runDays, r.asked)
        assertEquals(1, r.done)
        assertEquals(1, r.partial)
        assertEquals(runDays - 2, r.missed)
        assertEquals(3000.0, r.m, 1e-9)
        assertEquals(1400.0, r.sec, 1e-9)
        assertEquals(2, r.runs)
        assertEquals(8, r.weeks.size)
    }

    // --- pace at a zone (HR targets, step 6) ------------------------------------------

    private fun guided(week: Int, weekday: Int, kph: Double, whole: Boolean = true) =
        session(week, weekday, "easy:z2", "easy", kph = kph).let {
            it.copy(guidedZone = 2, metrics = it.metrics!!.copy(guided = whole))
        }

    @Test fun paceAtAZoneIsItsOwnSeriesFirstAndByPace() {
        val s = listOf(session(1, 1, "easy", "easy", eff = 1.05), guided(1, 3, 9.6), guided(2, 3, 9.9))
        val series = PlanProgress.series(s, withOutdoor = false)
        assertEquals(listOf("easy:z2", "easy"), series.map { it.key })
        assertEquals("pace", series[0].measure)
        assertEquals(listOf(9.6, 9.9), series[0].points.map { it.value })
        assertEquals(1, series[1].points.size)                     // fixed runs untouched
    }

    @Test fun oneQualifyingRunIsABaselineAndNoneIsNoSeries() {
        assertEquals(1, PlanProgress.series(listOf(guided(1, 3, 9.6)), false).single().points.size)
        assertEquals(emptyList<PlanProgress.Series>(),
            PlanProgress.series(listOf(guided(1, 3, 9.6, whole = false)), false))
    }
}
