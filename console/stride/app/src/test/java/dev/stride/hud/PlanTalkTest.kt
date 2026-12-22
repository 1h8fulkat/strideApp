package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlanTalkTest {

    private val pt = PlanTalk

    /** The real 5K beginner plan: Mon rest, Tue easy, Wed rest, Thu easy, Fri rest, Sat long, Sun walk; race week 8 Sunday. */
    private val plan = (PlanData.parsePlan(JSONObject(File("src/main/assets/plans/5k-beginner.json").readText()))
        as PlanData.Result.Ok).value
    private val entry = PlanData.IndexEntry("5k-beginner", "5k", "beginner", null, 8, 4, 4000.0, plan.version, "")
    private val enr = TrainingPlan.Enrollment("5k-beginner", plan.version, "2026-12-07", null, "active", "e1")
    private val start = TrainingPlan.epochDay("2026-12-07")!!

    private var n = 0
    private fun session(week: Int, weekday: Int, key: String, type: String, eff: Double? = null, kph: Double? = 10.0,
                        sec: Double = 1800.0, m: Double = 5000.0, hr: Int? = 150, status: String = "done"): TrainingPlan.Session {
        n++
        return TrainingPlan.Session(
            id = "s$n", planId = plan.id, planVersion = plan.version, planStart = "2026-12-07",
            week = week, weekday = weekday, date = TrainingPlan.iso(start + (week - 1) * 7L + weekday),
            source = "treadmill", status = status, planned = TrainingPlan.Planned(m, sec, true),
            actualM = m, actualSec = sec, avgHr = hr, at = n * 1000L, enrollmentId = "e1",
            metrics = PlanMetrics.Metrics(key, type, "treadmill", sec, m, kph, hr, null, eff, flat = true),
        )
    }

    @Test fun distancesReadAsThePageWritesThem() {
        assertEquals("400 m", pt.distance(400.0, true))          // a track rep stays in metres
        assertEquals("400 m", pt.distance(400.0, false))
        assertEquals("1600 m", pt.distance(1600.0, true))
        assertEquals("1.6 km", pt.distance(1600.0, false))
        assertEquals("3.1 mi", pt.distance(5000.0, true))
        assertEquals("5.0 km", pt.distance(5000.0, false))
        assertEquals("29:12", pt.clock(1752.0))
        assertEquals("1:02:05", pt.clock(3725.0))
        assertEquals("6:00 /km", pt.pace(10.0, false))
        assertEquals("9:39 /mi", pt.pace(10.0, true))
    }

    @Test fun daysAndKindsInWords() {
        assertEquals("Intervals · 8 × 400 m, 400 m recovery", pt.describe(
            PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null)), true))
        assertEquals("Hill reps · 6 × 400 m at 5% incline, 400 m recovery", PlanTalk.describe(
            PlanData.Entry.Interval(6, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null), 5.0), false))
        assertEquals("400 m hill reps", PlanTalk.kindOf("interval:400m@5%", false))
        assertEquals("Tempo · 35:00, building to tempo pace and easing off", pt.describe(PlanData.Entry.Tempo(600, 1200, 300), false))
        assertEquals("Long run · 2.8 km", pt.describe(PlanData.Entry.Steady("long", 2800.0, null), false))
        assertEquals("Rest", pt.describe(PlanData.Entry.Off("rest"), false))
        assertEquals("400 m reps", pt.kindOf("interval:400m", true))
        assertEquals("1:30 reps", pt.kindOf("interval:90s", false))
        assertEquals("5.0 km test", pt.kindOf("benchmark:5000m", false))
        assertEquals("easy run", pt.kindOf("easy", false))
        assertEquals("yesterday", pt.age(1))
        assertEquals("9 days ago", pt.age(9))
    }

    @Test fun nobodysPlanIsNoneWithNothingMadeUp() {
        val o = pt.status(null, null, null, emptyList(), start, false)
        assertEquals("none", o.getString("state"))
        assertEquals("None", o.getString("plan"))
        assertTrue(o.isNull("week") && o.isNull("today") && o.isNull("week_adherence") && o.isNull("easy_efficiency"))
    }

    private fun moveOf(week: Int, weekday: Int, to: Long): TrainingPlan.Session {
        n++
        return TrainingPlan.Session("m$n", plan.id, plan.version, "2026-12-07", week, weekday, TrainingPlan.iso(to),
            "move", "moved", TrainingPlan.Planned(0.0, 0.0, false), null, null, at = n * 1000L, enrollmentId = "e1")
    }

    @Test fun todayFollowsMovesLikeTheConsolesUpNextCard() {
        // Week 2 Tuesday's run moved to Wednesday: Tuesday reads as moved,
        // Wednesday names the run moved in.
        val tue = start + 7 + 1
        val s = listOf(moveOf(2, 1, tue + 1))
        assertEquals("Rest (moved)", pt.status(entry, plan, enr, s, tue, false).getString("today"))
        assertEquals(pt.describe(plan.weeks[1].days[1].entry, false),
            pt.status(entry, plan, enr, s, tue + 1, false).getString("today"))
    }

    @Test fun anActivePlanSaysWhereTheWalkerIsAndWhatIsNext() {
        // Thursday of week 2, Tuesday's easy run done.
        val today = start + 7 + 3
        val s = listOf(session(2, 1, "easy", "easy", eff = 1.05))
        val o = pt.status(entry, plan, enr, s, today, false)
        assertEquals("active", o.getString("state"))
        assertEquals("5K Beginner", o.getString("plan"))
        assertEquals(2, o.getInt("week"))
        assertEquals(8, o.getInt("weeks"))
        assertEquals(pt.describe(plan.weeks[1].days[3].entry, false), o.getString("today"))
        assertEquals(50, o.getInt("week_adherence"))               // Tue done, Thu not yet: 1 of 2
        // The long run on Saturday is the next key day.
        assertEquals("Sat 19 Dec · " + pt.describe(plan.weeks[1].days[5].entry, false), o.getString("next_key"))
        assertEquals("2026-12-19", o.getString("next_key_date"))
        assertTrue(o.isNull("last_benchmark"))
        assertEquals(1.05, o.getDouble("easy_efficiency"), 1e-9)
        assertTrue(o.isNull("easy_efficiency_change"))              // one run is not a trend
    }

    @Test fun theEfficiencyChangeIsTheLastThreeAgainstTheFirstThree() {
        val today = start + 7 * 4
        val s = listOf(1.00, 1.02, 1.03, 1.05, 1.08, 1.10).mapIndexed { i, v ->
            session(i / 2 + 1, if (i % 2 == 0) 1 else 3, "easy", "easy", eff = v)
        }
        val o = pt.status(entry, plan, enr, s, today, false)
        val first = (1.00 + 1.02 + 1.03) / 3
        val last = (1.05 + 1.08 + 1.10) / 3
        assertEquals(Math.round((last - first) / first * 1000) / 10.0, o.getDouble("easy_efficiency_change"), 1e-9)
        assertEquals(6, o.getInt("easy_runs"))
    }

    @Test fun aRaceRunWholeEndsThePlanAndIsTheLastBenchmark() {
        val raceDay = start + 7 * 7 + 6
        val s = listOf(session(8, 6, "benchmark:5000m", "race", sec = 1712.0))
        val o = pt.status(entry, plan, enr, s, raceDay + 2, true)
        assertEquals("finished", o.getString("state"))
        assertTrue(o.isNull("week") && o.isNull("today") && o.isNull("next_key"))
        assertEquals("3.1 mi race in 28:32", o.getString("last_benchmark"))
        assertEquals(2, o.getInt("last_benchmark_days_ago"))
    }

    @Test fun beforeWeekOneThePlanIsUpcoming() {
        val o = pt.status(entry, plan, enr, emptyList(), start - 3, false)
        assertEquals("upcoming", o.getString("state"))
        assertTrue(o.isNull("week"))
    }

    @Test fun theCoachIsToldTheLastRunLikeThisOneAndHowOldItIs() {
        val reps = PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null))
        val older = session(1, 3, "interval:400m", "interval", kph = 12.0, hr = 172)
        val last = session(2, 3, "interval:400m", "interval", kph = 12.4, hr = 171)
        val easy = session(2, 5, "easy", "easy", eff = 1.0)
        val today = start + 7 * 2 + 3                               // week 3 Thursday
        val c = pt.context(3, 3, reps, "interval:400m", listOf(older, last, easy), today, false)
        assertEquals(last.id, c.then!!.id)
        assertEquals(7L, c.thenDaysAgo)
        assertEquals("your week 2 400 m reps, 7 days ago", c.thenPhrase())
        assertEquals("4:50 /km, 171 bpm", c.thenFigures())
        assertEquals("Week 3, Thursday: Intervals · 8 × 400 m, 400 m recovery. " +
            "Your week 2 400 m reps, 7 days ago: 4:50 /km, 171 bpm.", pt.opening(c))
        assertEquals("Week 3, Thursday done. The summary sets it against your week 2 400 m reps, 7 days ago.",
            pt.closing(c))
        val j = c.json()
        assertEquals(3, j.getInt("week"))
        assertEquals("Thursday", j.getString("day"))
        assertEquals("your week 2 400 m reps, 7 days ago", j.getString("last_like_it"))
    }

    @Test fun theFirstOfAKindHasNothingToBeSetAgainst() {
        val c = pt.context(1, 1, PlanData.Entry.Steady("easy", 2400.0, null), "easy", emptyList(), start + 1, false)
        assertNull(c.then)
        assertEquals("Week 1, Tuesday: Easy run · 2.4 km. The first of these on the plan — settle in.", pt.opening(c))
        assertEquals("Week 1, Tuesday done. The first of these on the plan, so this one sets the mark.", pt.closing(c))
        assertTrue(c.json().isNull("last_like_it"))
    }

    @Test fun aHillyRunIsNotTheOneTheCoachComparesWith() {
        val flat = session(1, 1, "easy", "easy", eff = 1.0)
        val hill = session(2, 1, "easy", "easy", eff = 1.2).let { it.copy(metrics = it.metrics!!.copy(flat = false)) }
        val c = pt.context(3, 1, PlanData.Entry.Steady("easy", 2400.0, null), "easy", listOf(flat, hill), start + 15, false)
        assertEquals(flat.id, c.then!!.id)
        assertEquals(14L, c.thenDaysAgo)
    }
}
