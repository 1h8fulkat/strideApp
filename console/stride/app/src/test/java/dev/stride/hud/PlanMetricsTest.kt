package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanMetricsTest {

    private val pm = PlanMetrics

    /** A trace in 5 s buckets: [bpm] and [grade] as functions of time. */
    private fun trace(toSec: Int, bpm: (Double) -> Int, grade: (Double) -> Double = { 0.0 }) =
        (0 until toSec step 5).map { HrTrace.Sample(it.toDouble(), bpm(it.toDouble()), 10.0, grade(it.toDouble())) }

    private fun seg(label: String, s0: Double, s1: Double, m0: Double, m1: Double) =
        TrainingPlan.Segment(label, s0, s1, m0, m1, 10.0)

    /** 4 × 400 m reps after a 300 s warm-up, 90 s recoveries of 200 m each. */
    private fun reps(repSecs: List<Double>): List<TrainingPlan.Segment> {
        val out = mutableListOf<TrainingPlan.Segment>()
        var t = 300.0; var m = 800.0
        repSecs.forEachIndexed { i, r ->
            out.add(seg("Rep", t, t + r, m, m + 400)); t += r; m += 400
            if (i < repSecs.size - 1) { out.add(seg("Recover", t, t + 90, m, m + 200)); t += 90; m += 200 }
        }
        return out
    }

    @Test fun keysGroupLikeWithLike() {
        assertEquals("interval:400m", pm.keyFor(PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null))))
        assertEquals("interval:90s", pm.keyFor(PlanData.Entry.Interval(6, PlanData.Amount(null, 90), PlanData.Amount(null, 60))))
        assertEquals("easy", pm.keyFor(PlanData.Entry.Steady("long", 8000.0, null)))   // long runs are easy running
        assertEquals("fast", pm.keyFor(PlanData.Entry.Steady("fast", 3000.0, null)))
        assertEquals("benchmark:5000m", pm.keyFor(PlanData.Entry.Benchmark("race", 5000.0)))
        assertEquals("", pm.keyFor(PlanData.Entry.Off("rest")))
    }

    @Test fun intervalsMeasureTheRepsTheirSpreadAndTheRecovery() {
        val segs = reps(listOf(100.0, 96.0, 98.0, 104.0))
        // 170 bpm on the reps; in each rest it falls 1 bpm every 2 s.
        val t = trace(1200, { s ->
            val rest = segs.firstOrNull { it.label == "Recover" && s >= it.startSec && s < it.endSec }
            if (rest != null) (170 - (s - rest.startSec) / 2).toInt() else 170
        })
        val m = pm.ofTreadmill("interval:400m", "interval", segs, t)
        assertEquals(listOf(100.0, 96.0, 98.0, 104.0), m.reps)
        assertEquals(8.0, m.spread!!, 1e-9)
        assertEquals(1600.0 / 398.0 * 3.6, m.kph!!, 1e-9)           // the reps' own pace, rests left out
        assertEquals(170, m.avgHr)
        // Read at the start of the rest and in the bucket holding its 60th
        // second: 30 bpm in 60 s, give or take the 5 s bucket either end
        // falls in (these rests do not start on a bucket's edge).
        assertEquals(30.0, m.recovery!!, 2.5)
        assertEquals(true, m.flat)
        assertNull(m.eff)
    }

    /**
     * Hill reps (owner, 20 Dec 2026: 5%) are their own key, so they never
     * meet flat 400s, and "on the planned incline" means the reps climb and
     * the recoveries do not.
     */
    @Test fun hillRepsAreTheirOwnKeyAndCountWhenTheyHoldTheHill() {
        val hill = PlanData.Entry.Interval(6, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null), 5.0)
        assertEquals("interval:400m@5%", pm.keyFor(hill))
        assertEquals(5.0, pm.workGrade("interval:400m@5%"), 0.0)
        assertEquals(0.0, pm.workGrade("interval:400m"), 0.0)
        val segs = reps(listOf(100.0, 96.0, 98.0, 104.0))
        val onReps = { s: Double -> if (segs.any { it.label == "Rep" && s >= it.startSec && s < it.endSec }) 5.0 else 0.0 }
        assertEquals(true, pm.ofTreadmill("interval:400m@5%", "interval", segs, trace(1200, { 170 }, onReps)).flat)
        // Run flat, a hill day is off its plan; climbed, a flat day is.
        assertEquals(false, pm.ofTreadmill("interval:400m@5%", "interval", segs, trace(1200, { 170 })).flat)
        assertEquals(false, pm.ofTreadmill("interval:400m", "interval", segs, trace(1200, { 170 }, onReps)).flat)
        // A recovery left on the hill is off the plan too.
        assertEquals(false, pm.ofTreadmill("interval:400m@5%", "interval", segs, trace(1200, { 170 }, { 5.0 })).flat)
    }

    @Test fun aMissingPulseIsMissingNotZero() {
        val segs = listOf(seg("Easy run", 300.0, 1500.0, 800.0, 3200.0))
        val m = pm.ofTreadmill("easy", "easy", segs, trace(1600, { 0 }))
        assertNull(m.avgHr); assertNull(m.peakHr); assertNull(m.eff)
        assertEquals(2400.0 / 1200.0 * 3.6, m.kph!!, 1e-9)
    }

    @Test fun easyRunsGoByMetresPerBeatAndHillsAreFlagged() {
        val segs = listOf(seg("Easy run", 300.0, 1500.0, 800.0, 3200.0))
        val m = pm.ofTreadmill("easy", "easy", segs, trace(1600, { 140 }))
        assertEquals(7.2 * 1000 / 60 / 140, m.eff!!, 1e-9)            // 7.2 km/h at 140 bpm
        val hill = pm.ofTreadmill("easy", "easy", segs, trace(1600, { 140 }, { 2.0 }))
        assertEquals(false, hill.flat)
        assertNull(pm.ofTreadmill("easy", "easy", segs, emptyList()).flat)   // no trace: not known
    }

    @Test fun theTempoRunIsItsTempoPart() {
        val segs = listOf(seg("Tempo", 600.0, 1800.0, 1500.0, 4500.0), seg("Ease off", 1800.0, 2400.0, 4500.0, 5700.0))
        val m = pm.ofTreadmill("tempo", "tempo", segs, trace(2500, { s -> if (s < 1800) 165 else 130 }))
        assertEquals(3000.0 / 1200.0 * 3.6, m.kph!!, 1e-9)
        assertEquals(165, m.avgHr)
    }

    private fun session(id: String, at: Long, m: PlanMetrics.Metrics?, status: String = "done", swapped: Boolean = false,
                        date: String = "2026-12-15") =
        TrainingPlan.Session(id, "5k-beginner", 1, "2026-12-14", 1, 1, date, "treadmill", status,
            TrainingPlan.Planned(2400.0, 1200.0, true), 2400.0, 1200.0, swapped = swapped, at = at, metrics = m)

    private fun easy(kph: Double, hr: Int?, flat: Boolean? = true) =
        PlanMetrics.Metrics("easy", "easy", "treadmill", 1200.0, 2400.0, kph, hr, hr, if (hr == null) null else kph * 1000 / 60 / hr, flat = flat)

    @Test fun theLastLikeSessionIsTheOneComparedWith() {
        val a = session("a", 1, easy(7.0, 150))
        val hill = session("b", 2, easy(7.0, 160, flat = false))
        val swap = session("c", 3, easy(7.5, 150), swapped = true)
        val tempo = session("d", 4, PlanMetrics.Metrics("tempo", "tempo", "treadmill", 1200.0, 3000.0, 9.0, 165, 170, null))
        val now = session("e", 5, easy(7.2, 146), date = "2026-12-22")
        val all = listOf(a, hill, swap, tempo, now)
        assertEquals("a", pm.previous(now, all)!!.id)
        val c = pm.compareJson(now, all, TrainingPlan.epochDay("2026-12-22"))!!
        assertEquals(7L, c.getJSONObject("then").getLong("daysAgo"))
        val rows = c.getJSONArray("rows")
        assertEquals(listOf("pace", "hr", "eff"), (0 until rows.length()).map { rows.getJSONObject(it).getString("k") })
        assertEquals(146.0, rows.getJSONObject(1).getDouble("now"), 0.0)
        assertEquals(150.0, rows.getJSONObject(1).getDouble("then"), 0.0)
        // The first of its kind has nothing to be compared with.
        assertNull(pm.compareJson(a, all, null))
    }

    @Test fun aRowNeedsBothSessionsToHaveMeasuredIt() {
        val rows = pm.rows(easy(7.2, null), easy(7.0, 150))
        assertEquals(listOf("pace"), rows.map { it.k })
    }

    @Test fun aBenchmarkIsComparedOnlyWithAWholeOne() {
        val bm = { kph: Double -> PlanMetrics.Metrics("benchmark:5000m", "race", "treadmill", 5000 / kph * 3.6, 5000.0, kph, 160, 175, null) }
        val partial = session("a", 1, bm(10.0), status = "partial")
        val now = session("b", 2, bm(10.5))
        assertNull(pm.previous(now, listOf(partial, now)))
        assertFalse(pm.comparable(partial, partial.metrics))
    }

    @Test fun outdoorRunsMeasureWhatWasTyped() {
        val m = pm.ofOutdoor("interval:400m", "interval", 5200.0, 1800.0, null, listOf(96.0, null, 99.0))
        assertEquals(listOf(96.0, 99.0), m.reps)
        assertEquals(3.0, m.spread!!, 1e-9)
        assertNull(m.flat)                                             // the console cannot know
        assertTrue(pm.comparable(session("x", 1, m), m))
        val e = pm.ofOutdoor("easy", "long", 8000.0, 3600.0, 140, emptyList())
        assertEquals(8.0 * 1000 / 60 / 140, e.eff!!, 1e-9)
    }

    @Test fun metricsRoundTripInsideTheirSession() {
        val m = pm.ofOutdoor("interval:400m", "interval", 5200.0, 1800.0, 150, listOf(96.0, 99.0))
        val s = session("a", 1, m)
        val back = TrainingPlan.parseSession(JSONObject(TrainingPlan.json(s).toString()))!!
        assertEquals(m, back.metrics)
        assertNull(TrainingPlan.parseSession(JSONObject(TrainingPlan.json(s.copy(metrics = null)).toString()))!!.metrics)
    }

    // --- pace at a zone (HR targets, step 6) ------------------------------------------

    /** A 30-minute guided easy run: 5000 m, one segment, the mode and pulse given. */
    private fun guidedRun(mode: String = "guided", validHrSec: Double = 1800.0,
                          more: List<TrainingPlan.Segment> = emptyList()) =
        listOf(TrainingPlan.Segment("Easy", 300.0, 2100.0, 800.0, 5800.0, 7.8, mode, validHrSec)) + more

    @Test fun guidedKeysAreTheirOwnWithLongApartFromEasy() {
        fun k(e: PlanData.Entry, z: Int) = pm.guidedKey(pm.steerBase(e), z)
        assertEquals("easy:z2", k(PlanData.Entry.Steady("easy", 5000.0, null), 2))
        assertEquals("long:z2", k(PlanData.Entry.Steady("long", 12000.0, null), 2))
        assertEquals("fast:z4", k(PlanData.Entry.Steady("fast", 3000.0, null), 4))
        assertEquals("walk:z1", k(PlanData.Entry.Walk(1800), 1))
        // No ZONE control, so no steered key: rest, intervals, tempo, tests.
        assertEquals("", k(PlanData.Entry.Off("rest"), 2))
        assertEquals("", k(PlanData.Entry.Interval(8, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null)), 2))
        assertEquals("", k(PlanData.Entry.Benchmark("race", 5000.0), 2))
        assertEquals(2, pm.guidedZone("long:z2"))
        assertNull(pm.guidedZone("easy"))
        assertNull(pm.guidedZone("interval:400m"))
    }

    @Test fun aSegmentIsOneModeOrMixed() {
        assertEquals("fixed", pm.modeOf(0.0, 0.0, 0.0, 0.0))
        assertEquals("guided", pm.modeOf(0.0, 1790.0, 0.0, 0.0))
        assertEquals("guided", pm.modeOf(0.4, 1790.0, 0.0, 0.0))    // a frame either side is rounding
        assertEquals("mixed", pm.modeOf(0.0, 1500.0, 290.0, 0.0))  // a hand part-way
        assertEquals("mixed", pm.modeOf(0.0, 1700.0, 0.0, 90.0))   // a strap off part-way
        assertEquals("lost", pm.modeOf(0.0, 0.0, 0.0, 30.0))
    }

    @Test fun aWholeGuidedRunWithItsPulseQualifiesOnMeasuredPace() {
        val m = pm.ofTreadmill("easy:z2", "easy", guidedRun(), trace(2200, { 140 }))
        assertEquals(true, m.guided)
        // The board's metres over the run's seconds, not the 7.8 fallback.
        assertEquals(5000.0 / 1800.0 * 3.6, m.kph!!, 1e-9)
        assertEquals(140, m.avgHr)
        assertTrue(pm.comparable(sess(m), m))
    }

    @Test fun aManualOrLostPortionMeansNoPoint() {
        for (mode in listOf("mixed", "manual", "lost", "fixed")) {
            val m = pm.ofTreadmill("easy:z2", "easy", guidedRun(mode), trace(2200, { 140 }))
            assertEquals(mode, false, m.guided)
            assertFalse(mode, pm.comparable(sess(m), m))
        }
        // Two segments, one of them not steered: the whole work must be.
        val two = guidedRun(more = listOf(TrainingPlan.Segment("Easy", 2100.0, 2400.0, 5800.0, 6600.0, 7.8, "manual", 300.0)))
        assertEquals(false, pm.ofTreadmill("easy:z2", "easy", two, trace(2500, { 140 })).guided)
    }

    @Test fun aSparsePulseMeansNoPoint() {
        val thin = pm.ofTreadmill("easy:z2", "easy", guidedRun(validHrSec = 0.79 * 1800), trace(2200, { 140 }))
        assertEquals(false, thin.guided)
        val enough = pm.ofTreadmill("easy:z2", "easy", guidedRun(validHrSec = 0.80 * 1800), trace(2200, { 140 }))
        assertEquals(true, enough.guided)
    }

    @Test fun aHillyGuidedRunIsLeftOutLikeAnyOther() {
        val m = pm.ofTreadmill("easy:z2", "easy", guidedRun(), trace(2200, { 140 }, { 3.0 }))
        assertEquals(false, m.flat)
        assertFalse(pm.comparable(sess(m), m))
    }

    @Test fun guidedFiguresSurviveTheirJson() {
        val m = pm.ofTreadmill("easy:z2", "easy", guidedRun(), trace(2200, { 140 }))
        assertEquals(m, pm.parse(JSONObject(pm.json(m).toString())))
        val old = pm.ofTreadmill("easy", "easy", guidedRun("fixed"), trace(2200, { 140 }))
        assertNull(pm.parse(JSONObject(pm.json(old).toString()))!!.guided)
    }

    private fun sess(m: PlanMetrics.Metrics) = TrainingPlan.Session(
        id = "g", planId = "p", planVersion = 1, planStart = "2026-12-07", week = 1, weekday = 2, date = "2026-12-09",
        source = "treadmill", status = "done", planned = TrainingPlan.Planned(5000.0, 0.0, true),
        actualM = 5000.0, actualSec = 1800.0, metrics = m)
}
