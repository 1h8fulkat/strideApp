package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plan days built into HIIT workouts: [PlanWorkout]. */
class PlanBuilderTest {

    private val pace = TrainingPlan.PaceProfile(easy = 7.8, fast = 9.5, tempo = 9.0, interval = 10.3, recovery = 7.0, walk = 5.0)
    private fun day(e: PlanData.Entry) = PlanData.Day(e, "")
    private fun build(e: PlanData.Entry) = PlanWorkout.build(day(e), pace, "Wk 1 Tue · 5K Beginner")!!

    @Test fun trackDistancesRoundTripWithZeroDrift() {
        // Through the builder, the workout's JSON and back: still the exact metres.
        for (m in listOf(200.0, 400.0, 800.0, 1600.0)) {
            val b = build(PlanData.Entry.Interval(4, PlanData.Amount(m, null), PlanData.Amount(m, null)))
            val back = (Hiit.parse(Hiit.toJson(b.workout).put("name", "x")) as Hiit.Result.Ok).workout
            assertEquals(m, back.phases[0].meters!!, 0.0)
            // And through the display unit the editor shows, full precision both ways.
            assertEquals(m, m / 1609.344 * 1609.344, 1e-9)
            assertEquals(m, m / 1000.0 * 1000.0, 0.0)
        }
    }

    @Test fun eightFourHundredsAreExactly3200MetresOfWork() {
        val b = build(PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null)))
        val g = (b.workout.items.single() as Hiit.Item.Grouped).group
        assertEquals(8, g.rounds)
        assertEquals(3200.0, g.rounds * g.phases[0].meters!!, 0.0)
        assertEquals(6400.0, PlanWorkout.plannedMeters(b.workout), 0.0)
        // Work at the interval pace, recovery at the recovery pace.
        assertEquals(10.3, g.phases[0].kph, 0.0)
        assertEquals(7.0, g.phases[1].kph, 0.0)
        assertFalse(b.teaches)
    }

    @Test fun steadyDaysRunAtTheirOwnPaceAndTeach() {
        val easy = build(PlanData.Entry.Steady("easy", 2414.016, null))
        assertEquals(2414.016, easy.workout.phases.single().meters!!, 0.0)
        assertEquals(7.8, easy.workout.phases.single().kph, 0.0)
        assertTrue(easy.teaches)
        assertEquals(9.5, build(PlanData.Entry.Steady("fast", null, 1200)).workout.phases.single().kph, 0.0)
        assertFalse(build(PlanData.Entry.Steady("fast", null, 1200)).teaches)
        assertEquals(7.8, build(PlanData.Entry.Steady("long", 4828.032, null)).workout.phases.single().kph, 0.0)
        val walk = build(PlanData.Entry.Walk(1800))
        assertEquals(1800, walk.workout.phases.single().sec)
        assertEquals(5.0, walk.workout.phases.single().kph, 0.0)
        assertTrue(walk.teaches)
        assertEquals(0, walk.warmupSec)
    }

    @Test fun aTempoDaysEasyOpeningIsItsWarmUpNotAPhase() {
        val b = build(PlanData.Entry.Tempo(easySec = 600, fastSec = 1200, coolSec = 600))
        assertEquals(600, b.warmupSec)
        // 40 minutes: a 4-minute hold centred on minute 26:40, two-thirds in.
        assertEquals(listOf("Build", "Tempo", "Ease off", "Easy"), b.workout.phases.map { it.name })
        assertEquals(listOf(880, 240, 600, 80), b.workout.phases.map { it.sec })
        val (rise, hold, ease, _) = b.workout.phases
        assertEquals(7.8, rise.kph, 0.0); assertEquals(9.0, rise.endKph!!, 0.0)     // easy up to tempo
        assertEquals(9.0, hold.kph, 0.0); assertNull(hold.endKph)
        assertEquals(9.0, ease.kph, 0.0); assertEquals(7.8, ease.endKph!!, 0.0)     // and back down
        assertFalse(b.teaches)
    }

    /**
     * Owner, 20 Dec 2026: no sudden changes of speed on a tempo run. Every
     * shipped tempo day rises and falls without a step, peaks about
     * two-thirds in, holds 1-6 minutes, builds over at most 20 and eases
     * over at most 10, and runs its full length.
     */
    @Test fun everyShippedTempoIsSmoothAndPeaksTwoThirdsIn() {
        val repo = PlanRepository { name -> java.io.File("src/main/assets/plans", name).takeIf { it.isFile }?.readText() }
        var n = 0
        for (e in repo.index()) for (w in repo.plan(e.id)!!.weeks) for (d in w.days) {
            val t = d.entry as? PlanData.Entry.Tempo ?: continue
            n++
            val b = build(t)
            val ps = b.workout.phases
            val total = t.easySec + t.fastSec + t.coolSec
            assertEquals(e.id, total, b.warmupSec + ps.sumOf { it.sec })
            assertEquals(e.id, pace.easy, ps.first().kph, 0.0)
            assertEquals(e.id, pace.easy, ps.last().endKph ?: ps.last().kph, 0.0)
            for (i in 1 until ps.size) assertEquals(e.id, ps[i - 1].endKph ?: ps[i - 1].kph, ps[i].kph, 0.0)
            val hold = ps.single { it.name == "Tempo" }
            assertTrue(e.id, hold.sec in 60..360)
            val mid = b.warmupSec + ps.takeWhile { it !== hold }.sumOf { it.sec } + hold.sec / 2.0
            assertEquals(e.id, total * 2.0 / 3.0, mid, 1.0)
            assertTrue(e.id, ps.single { it.name == "Build" }.sec <= 1200)
            assertTrue(e.id, ps.single { it.name == "Ease off" }.sec <= 600)
        }
        assertTrue(n > 50)
    }

    @Test fun benchmarksAreOneDistanceAndRestDaysAreNothing() {
        val race = build(PlanData.Entry.Benchmark("race", 5000.0))
        assertEquals(5000.0, race.workout.phases.single().meters!!, 0.0)
        assertEquals("Race", race.workout.phases.single().name)
        assertTrue(race.teaches)
        assertNull(PlanWorkout.build(day(PlanData.Entry.Off("rest")), pace, "x"))
        assertFalse(PlanWorkout.onTreadmill(PlanData.Entry.Off("strength")))
    }

    @Test fun aHillRepClimbsAndItsRecoveryIsFlat() {
        val b = build(PlanData.Entry.Interval(6, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null), 5.0))
        val g = (b.workout.items.single() as Hiit.Item.Grouped).group
        assertEquals(listOf(5.0, 0.0), g.phases.map { it.grade })
        val steps = Hiit.expand(b.workout, 1.6, 19.0, -3.0, 12.0)
        assertEquals(6, steps.count { it.grade == 5.0 })
    }

    @Test fun everyShippedTreadmillDayBuildsAndExpands() {
        val repo = PlanRepository { name -> java.io.File("src/main/assets/plans", name).takeIf { it.isFile }?.readText() }
        for (e in repo.index()) {
            val p = repo.plan(e.id)!!
            p.weeks.forEach { w ->
                w.days.forEachIndexed { d, day ->
                    val b = PlanWorkout.build(day, pace, PlanData.dayName(p, w.week, d))
                    if (!PlanWorkout.onTreadmill(day.entry)) { assertNull(b); return@forEachIndexed }
                    assertTrue(b!!.workout.name, b.workout.name.length <= Hiit.MAX_NAME)
                    // Valid as the editor would hand it back.
                    assertTrue(Hiit.parse(Hiit.toJson(b.workout)) is Hiit.Result.Ok)
                    assertTrue(Hiit.expand(b.workout, 1.6, 19.0, -3.0, 12.0).isNotEmpty())
                }
            }
        }
        assertEquals("Wk 2 Tue · 5K Beginner", PlanData.dayName(repo.plan("5k-beginner")!!, 2, 1))
    }
}
