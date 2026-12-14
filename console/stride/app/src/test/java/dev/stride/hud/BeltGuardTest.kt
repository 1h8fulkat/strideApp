package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The coast grace before a runaway is declared (fork-merge E12); see [CoastGrace]. */
class BeltGuardTest {

    /** Polls at 5 Hz, as the loop does, from [from] for [ms]; the times a runaway was declared. */
    private fun poll(g: CoastGrace, from: Long, ms: Long, kph: (Long) -> Double): List<Long> {
        val out = ArrayList<Long>()
        var t = from
        while (t < from + ms) { if (g.moving(t, kph(t))) out.add(t); t += 200 }
        return out
    }

    @Test fun graceGrowsWithSpeedAndIsCapped() {
        assertEquals(3_000L, CoastGrace.graceMs(0.0))
        assertEquals(6_920L, CoastGrace.graceMs(5.6))
        assertEquals(12_000L, CoastGrace.graceMs(17.6))
        assertEquals(3_000L, CoastGrace.graceMs(-1.0))
    }

    @Test fun aBeltRunningDownInsideTheGraceIsNoIncident() {
        // The 12 Dec end of a walk: stopped from 5.6 km/h, the estimate trailing
        // it down over about 4 s.
        val g = CoastGrace()
        g.commanded(10_000, 5.6)
        val declared = poll(g, 10_000, 4_000) { t -> 5.6 * (1 - (t - 10_000) / 4_000.0) }
        assertTrue(declared.isEmpty())
        assertFalse(g.stopped())          // nothing to close
    }

    @Test fun aBeltStillMovingAfterItIsDeclaredExactlyOnce() {
        val g = CoastGrace()
        g.commanded(10_000, 5.6)
        val declared = poll(g, 10_000, 20_000) { 4.3 }   // the 12 Sep board: Pause taken, belt on
        assertEquals(listOf(16_920L + 80), declared)     // the first poll at or past 16 920
        assertTrue(g.stopped())
    }

    @Test fun noCommandedStopMeansNoGrace() {
        // Started from the treadmill's keys against the welcome screen.
        val g = CoastGrace()
        assertEquals(listOf(10_000L), poll(g, 10_000, 3_000) { 4.9 })
    }

    @Test fun aBeltSpeedingUpIsNotCoasting() {
        val g = CoastGrace()
        g.commanded(10_000, 5.0)
        val declared = poll(g, 10_000, 10_000) { t -> if (t < 11_000) 5.0 else 6.0 }
        assertEquals(listOf(11_000L), declared)
    }

    @Test fun graceEndsWithTheStopAndBuysADeclaredRunawayNothing() {
        val g = CoastGrace()
        g.commanded(0, 10.0)
        assertFalse(g.moving(1_000, 3.0))
        assertFalse(g.stopped())
        // Moving again later, with no new stop behind it: at once.
        assertTrue(g.moving(2_000, 3.0))
        // STOP pressed during a declared runaway does not hide it again.
        g.commanded(2_200, 3.0)
        assertTrue(g.declared)
        assertFalse(g.moving(2_400, 3.0))   // declared once, not again
        assertTrue(g.stopped())
    }
}
