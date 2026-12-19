package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Splits and the cool-down's recovery, pinned (19 Dec 2026).
 *
 * The things worth a test: a 5k in miles is three whole miles and a part one
 * of 0.11; a split's time is interpolated to the crossing rather than rounded
 * to a frame; a pause costs nothing because moving time stops with it; the
 * part split ends at the run's end, not wherever the frames stopped; and the
 * recovery is a second at a time and ignores "no reading".
 */
class RunDetailTest {

    /** 5 Hz at a steady [kph] from [t0]/[m0] for [secs], as the poll loop feeds. */
    private fun run(s: RunDetail.Splits, kph: Double, secs: Double, t0: Double = 0.0, m0: Double = 0.0,
                    bpm: (Double) -> Int = { 150 }): Pair<Double, Double> {
        var t = t0; var m = m0
        val step = 0.2
        while (t <= t0 + secs + 1e-9) {
            s.add(t, m, bpm(t))
            t += step; m += kph / 3.6 * step
        }
        return Pair(t - step, m - kph / 3.6 * step)
    }

    @Test fun `a 5k in miles is three miles and a part mile`() {
        val s = RunDetail.Splits(RunTotals.M_PER_MI)
        val secs = 5000.0 / (10.0 / 3.6)
        run(s, 10.0, secs)
        val out = s.result(secs, 5000.0)
        assertEquals(4, out.size)
        for (i in 0..2) {
            assertEquals(RunTotals.M_PER_MI, out[i].metres, 1e-9)
            assertEquals(RunTotals.M_PER_MI / (10.0 / 3.6), out[i].secs, 0.05)
        }
        assertEquals(5000.0 - 3 * RunTotals.M_PER_MI, out[3].metres, 0.01)
        assertEquals(0.107, out[3].metres / RunTotals.M_PER_MI, 0.001)
        assertEquals(10.0, out[3].kph, 0.05)
    }

    @Test fun `the crossing is interpolated, not rounded to a frame`() {
        val s = RunDetail.Splits(1000.0)
        // Frames a second apart at 3 m/s: 999 m at 333 s, 1002 m at 334 s.
        s.add(0.0, 0.0, 0)
        s.add(333.0, 999.0, 0)
        s.add(334.0, 1002.0, 0)
        assertEquals(333.333, s.result(334.0, 1002.0)[0].secs, 0.001)
    }

    @Test fun `a pause costs a split nothing, since moving time stops with it`() {
        val s = RunDetail.Splits(1000.0)
        val (t, m) = run(s, 12.0, 150.0)            // 500 m in 150 s
        // Paused: no frames at all, and moving time resumes where it stopped.
        run(s, 12.0, 150.0, t0 = t, m0 = m)
        assertEquals(300.0, s.result(300.0, 1000.0)[0].secs, 0.3)
    }

    @Test fun `the part split stops at the run's end, not at the last frame`() {
        val s = RunDetail.Splits(1000.0)
        run(s, 12.0, 450.0)                          // 1500 m
        // The cool-down's frames never reach Splits, but say the result is
        // asked with the frozen totals from earlier than the last frame.
        val out = s.result(420.0, 1400.0)
        assertEquals(2, out.size)
        assertEquals(400.0, out[1].metres, 0.01)
        assertEquals(120.0, out[1].secs, 0.3)
    }

    @Test fun `a sliver past the last marker is not a row`() {
        val s = RunDetail.Splits(1000.0)
        run(s, 12.0, 301.0)
        assertEquals(1, s.result(301.0, 1003.0).size)
    }

    @Test fun `each split's pulse is its own frames, and a split with none is 0`() {
        val s = RunDetail.Splits(1000.0)
        run(s, 12.0, 600.0) { t -> if (t < 300.0) 140 else 0 }
        val out = s.result(600.0, 2000.0)
        assertEquals(140, out[0].avgPulse)
        assertEquals(0, out[1].avgPulse)
    }

    @Test fun `each split has the climb gained in it, shared at the crossing`() {
        val s = RunDetail.Splits(1000.0)
        // 1 m of climb per 100 m for the first 1500 m, flat after.
        var t = 0.0
        while (t <= 600.0 + 1e-9) {
            val m = t * 10.0 / 3.0
            s.add(t, m, 150, Math.min(m, 1500.0) / 100.0)
            t += 0.2
        }
        val out = s.result(600.0, 2000.0, 15.0)
        assertEquals(10.0, out[0].climbM, 0.01)
        assertEquals(5.0, out[1].climbM, 0.01)
    }

    @Test fun `a distance that goes backwards is ignored`() {
        val s = RunDetail.Splits(1000.0)
        s.add(0.0, 0.0, 0); s.add(100.0, 500.0, 0); s.add(101.0, 3.0, 0); s.add(200.0, 1000.0, 0)
        val out = s.result(200.0, 1000.0)
        assertEquals(1, out.size)
        assertEquals(200.0, out[0].secs, 1e-9)
    }

    @Test fun `miles and km are fed the same frames`() {
        val p = RunDetail.Pair()
        var t = 0.0
        while (t <= 1000.0) { p.add(t, t * 3.0, 150); t += 0.2 }
        assertEquals(1, p.mi.result(1000.0, 3000.0).count { it.metres == RunTotals.M_PER_MI })
        assertEquals(3, p.km.result(1000.0, 3000.0).size)
        p.clear()
        assertTrue(p.mi.result(0.0, 0.0).isEmpty())
    }

    @Test fun `recovery is a point a second and leaves out no-reading`() {
        val r = RunDetail.Recovery()
        var t = 0.0
        while (t < 3.0) { r.add(t, if (t < 1.0) 170 else if (t < 2.0) 0 else 160); t += 0.2 }
        val pts = r.samples()
        assertEquals(listOf(0, 170, 2, 160), pts.flatMap { it.toList() })
    }

    @Test fun `recovery ignores time before the cool-down and stops at the cap`() {
        val r = RunDetail.Recovery()
        r.add(-0.5, 150)
        r.add(RunDetail.RECOVERY_CAP + 1.0, 150)
        assertTrue(r.samples().isEmpty())
    }
}
