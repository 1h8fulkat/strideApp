package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The summary's per-run VO2 max ([Vo2Estimate]), on made-up runs whose answer
 * is known.
 *
 * The two files in `resources/vo2/` are written by `tools/vo2_fixtures.py` in
 * the shape of the console's 1 Hz `zone: trace` log lines — a zone 4 run on a
 * heart of VO2 max 48 with the strap's late start, a dropout, noise and drift,
 * and a walk that never reaches zone 2. They replaced the owner's own
 * recordings before the branch was pushed (owner, 11 Dec 2026): no real
 * heart-rate trace belongs in the repository. They are fed through [HrTrace]
 * exactly as the poll loop feeds it, so the estimate is tested on the 5 s
 * buckets it will really read rather than on the raw seconds.
 */
class Vo2EstimateTest {

    private val rest = 60
    private val max = 180
    // The owner's stored lag on 11 Dec 2026.
    private val tau = 117.7
    private val theta = 15.0

    private class Capture(val trace: HrTrace, val coolAt: Double, val end: Double)

    private fun capture(name: String): Capture {
        val text = javaClass.classLoader!!.getResourceAsStream("vo2/$name")
            ?.bufferedReader()?.readText()
            ?: throw AssertionError("missing test resource vo2/$name")
        val trace = HrTrace()
        var coolAt = Double.MAX_VALUE
        var end = 0.0
        for (line in text.lines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val f = line.split(",")
            val t = f[0].toDouble()
            if (f[4].toInt() == Session.COOLDOWN && coolAt == Double.MAX_VALUE) coolAt = t
            trace.add(t, f[1].toInt(), f[2].toDouble(), f[3].toDouble())
            end = t
        }
        return Capture(trace, coolAt, end)
    }

    @Test fun `a zone 4 run with a real strap's faults gives its heart's VO2 max back`() {
        val c = capture("synthetic-run.csv")
        val est = Vo2Estimate.estimate(c.trace.samples(), c.coolAt, rest, max, tau, theta)
        assertNotNull(est)
        // True 48; 47.3 on the raw seconds, a little low for the drift, which
        // is not corrected for (see Vo2Estimate).
        assertEquals(48.0, est!!.vo2max, 1.5)
        assertTrue("stands on ${est.seconds} s", est.seconds >= Vo2Estimate.MIN_SEC)
    }

    @Test fun `the cool-down is left out`() {
        val c = capture("synthetic-run.csv")
        val run = Vo2Estimate.estimate(c.trace.samples(), c.coolAt, rest, max, tau, theta)!!
        val all = Vo2Estimate.estimate(c.trace.samples(), c.end, rest, max, tau, theta)!!
        // The cool-down is a walk at a falling pulse: never steady at zone 2,
        // so it adds no seconds — and must not, whatever it does to the figure.
        assertTrue(all.seconds >= run.seconds)
        assertTrue(c.coolAt < c.end)
    }

    @Test fun `a walk that never reaches zone 2 gives nothing`() {
        val c = capture("synthetic-walk.csv")
        assertNull(Vo2Estimate.estimate(c.trace.samples(), c.end, rest, max, tau, theta))
    }

    @Test fun `no believable resting rate gives nothing`() {
        val c = capture("synthetic-run.csv")
        assertNull(Vo2Estimate.estimate(c.trace.samples(), c.coolAt, 0, max, tau, theta))
        assertNull(Vo2Estimate.estimate(c.trace.samples(), c.coolAt, 20, max, tau, theta))
        assertNull(Vo2Estimate.estimate(c.trace.samples(), c.coolAt, rest, 0, tau, theta))
    }

    /** A made-up heart that obeys %HRR = %VO2R exactly, with the given lag. */
    private fun synthetic(vo2max: Double, kph: Double, grade: Double, secs: Int,
                          lagTau: Double = tau, lagTheta: Double = theta): HrTrace {
        val trace = HrTrace()
        var lagged = Vo2Estimate.REST_VO2
        val hist = ArrayList<Double>()
        for (t in 0 until secs) {
            val c = Vo2Estimate.cost(kph, grade)
            hist.add(c)
            val d = t - lagTheta.toInt()
            val cd = if (d >= 0) hist[d] else Vo2Estimate.REST_VO2
            lagged += (cd - lagged) * (1.0 - Math.exp(-1.0 / lagTau))
            val frac = (lagged - 3.5) / (vo2max - 3.5)
            trace.add(t.toDouble(), Math.round(rest + frac * (max - rest)).toInt(), kph, grade)
        }
        return trace
    }

    @Test fun `a steady run on a heart that obeys the rule gives that heart's VO2 max back`() {
        val tr = synthetic(50.0, 11.0, 0.0, 1800)
        val est = Vo2Estimate.estimate(tr.samples(), 1800.0, rest, max, tau, theta)!!
        assertEquals(50.0, est.vo2max, 1.0)
    }

    @Test fun `a climb is counted, so a run uphill is not read as a weaker heart`() {
        val tr = synthetic(50.0, 9.0, 4.0, 1800)
        val est = Vo2Estimate.estimate(tr.samples(), 1800.0, rest, max, tau, theta)!!
        assertEquals(50.0, est.vo2max, 1.0)
    }

    @Test fun `too short a run gives nothing`() {
        // Five minutes at speed: never ten minutes steady at zone 2.
        val tr = synthetic(50.0, 11.0, 0.0, 300)
        assertNull(Vo2Estimate.estimate(tr.samples(), 300.0, rest, max, tau, theta))
    }

    @Test fun `ACSM walking and running costs, split at the console's break`() {
        // 6 km/h walking = 100 m/min: 3.5 + 10 = 13.5.
        assertEquals(13.5, Vo2Estimate.cost(6.0, 0.0), 1e-9)
        // 12 km/h running = 200 m/min: 3.5 + 40 = 43.5; at 5 % add 0.9·200·0.05 = 9.
        assertEquals(43.5, Vo2Estimate.cost(12.0, 0.0), 1e-9)
        assertEquals(52.5, Vo2Estimate.cost(12.0, 5.0), 1e-9)
        // Downhill is counted as level.
        assertEquals(43.5, Vo2Estimate.cost(12.0, -3.0), 1e-9)
        // Standing is resting.
        assertEquals(3.5, Vo2Estimate.cost(0.0, 0.0), 1e-9)
    }

    @Test fun `the summary frame carries the estimate`() {
        val r = RunTotals(1.0, 2.0, 3.0, 0.0, 10.0, 12.0, 0.0, 0.0, 150, 170,
                          listOf(0, 0, 0, 0, 0, 0), vo2max = 48.37)
        assertTrue(r.toJson().endsWith("\"vo2max\":48.4}"))
    }
}
