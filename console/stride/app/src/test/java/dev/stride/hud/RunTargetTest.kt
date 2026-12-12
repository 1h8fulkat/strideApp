package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The casual run's Target step: time, distance, clock. The rule the owner
 * stated outright — time and distance count only after the warm-up — is the
 * one most worth pinning, so the "still warming up" case (null work) gets a
 * test of its own for each.
 */
class RunTargetTest {
    private val now = 1_700_000_000_000L

    @Test fun timeDoesNotCountTheWarmUp() {
        val t = RunTarget(RunTarget.Kind.TIME, 45 * 60.0)
        // Warming up: nothing has come off, nothing can end it.
        assertEquals(2700.0, t.left(null, null, now), 0.0)
        assertFalse(t.reached(null, null, now))
        assertEquals(2700.0 - 600, t.left(600.0, 1500.0, now), 0.0)
        assertFalse(t.reached(2699.0, 0.0, now))
        assertTrue(t.reached(2700.0, 0.0, now))
        assertEquals(0.0, t.left(2800.0, 0.0, now), 0.0)
    }

    @Test fun distanceDoesNotCountTheWarmUp() {
        val t = RunTarget(RunTarget.Kind.DISTANCE, 5000.0)
        // However far the warm-up went, it is not on the target.
        assertEquals(5000.0, t.left(null, null, now), 0.0)
        assertFalse(t.reached(null, null, now))
        assertEquals(1000.0, t.left(9999.0, 4000.0, now), 0.0)
        assertTrue(t.reached(0.0, 5000.0, now))
    }

    @Test fun clockCanEndAWarmUp() {
        val t = RunTarget(RunTarget.Kind.CLOCK, now + 90_000.0)
        assertEquals(90.0, t.left(null, null, now), 0.0)
        assertFalse(t.reached(null, null, now + 89_999))
        // Seven-thirty arrives whether or not the warm-up has finished.
        assertTrue(t.reached(null, null, now + 90_000))
        assertEquals(90.0, t.total(now), 0.0)
    }

    @Test fun parseRefusesNonsenseAsStandard() {
        assertNull(RunTarget.parse("time", 0.0, now))
        assertNull(RunTarget.parse("time", -5.0, now))
        assertNull(RunTarget.parse("time", Double.NaN, now))
        assertNull(RunTarget.parse("distance", 1e7, now))
        assertNull(RunTarget.parse("bogus", 60.0, now))
        // A clock in the past or more than a day out is a mistake, not a run.
        assertNull(RunTarget.parse("clock", now - 1.0, now))
        assertNull(RunTarget.parse("clock", now + 25 * 3600_000.0, now))
        assertEquals(RunTarget.Kind.CLOCK, RunTarget.parse("clock", now + 3600_000.0, now)!!.kind)
        assertEquals(RunTarget.Kind.TIME, RunTarget.parse("TIME", 60.0, now)!!.kind)
    }

    @Test fun describeUsesTheConsoleUnits() {
        assertEquals("time 0:45", RunTarget(RunTarget.Kind.TIME, 2700.0).describe(true))
        assertEquals("time 1:30", RunTarget(RunTarget.Kind.TIME, 5400.0).describe(true))
        assertEquals("distance 5.00 km", RunTarget(RunTarget.Kind.DISTANCE, 5000.0).describe(true))
        assertEquals("distance 3.11 mi", RunTarget(RunTarget.Kind.DISTANCE, 5000.0).describe(false))
    }
}
