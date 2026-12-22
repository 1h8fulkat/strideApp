package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ZONE control on a plan day (HR targets, owner 22 Dec 2026): the day runs
 * the plan's speeds, and on easy, long, fast and walk days the walker may pick
 * any zone during the run, as on a custom run. While a zone is set the plan
 * writes no speed; the zone loop, or the hand that took the belt from it, has it.
 *
 * The runtime is MainActivity.hiitTick and Bridge.resume; what they decide
 * comes from the pure rules pinned here. The zone loop itself is ZoneControl,
 * unchanged and pinned by ZoneControlTest and ZoneControlPlantTest.
 */
class PlanZoneTest {
    @Test fun onlyEasyLongFastAndWalkDaysOfferTheZone() {
        assertTrue(PlanWorkout.steerable(PlanData.Entry.Steady("easy", 3000.0, null)))
        assertTrue(PlanWorkout.steerable(PlanData.Entry.Steady("long", null, 3600)))
        assertTrue(PlanWorkout.steerable(PlanData.Entry.Steady("fast", 5000.0, null)))
        assertTrue(PlanWorkout.steerable(PlanData.Entry.Walk(1800)))
        assertFalse(PlanWorkout.steerable(PlanData.Entry.Interval(6, PlanData.Amount(400.0, null), PlanData.Amount(400.0, null), 5.0)))
        assertFalse(PlanWorkout.steerable(PlanData.Entry.Tempo(600, 1200, 600)))
        assertFalse(PlanWorkout.steerable(PlanData.Entry.Benchmark("test", 5000.0)))
        assertFalse(PlanWorkout.steerable(PlanData.Entry.Benchmark("race", 5000.0)))
    }

    @Test fun thePhaseSpeedAppliesOnlyWithNoZone() {
        assertTrue(SessionRules.phaseSpeedApplies(0))
        for (z in 1..HrZones.TOP) assertFalse(SessionRules.phaseSpeedApplies(z))
    }

    @Test fun resumeGoesBackToThePausedSpeedWhileAZoneIsSet() {
        // No zone: the phase's speed, as every HIIT run resumes.
        assertEquals(7.8, SessionRules.resumePhaseKph(0, 9.1, 7.8), 0.0)
        // A zone: where the belt was, which the loop or the hand chose.
        assertEquals(9.1, SessionRules.resumePhaseKph(2, 9.1, 7.8), 0.0)
        // Nothing to go back to: the phase's speed rather than a standing belt.
        assertEquals(7.8, SessionRules.resumePhaseKph(2, 0.0, 7.8), 0.0)
    }

    /**
     * A long run of two phases walked as hiitTick walks them: the plan writes
     * phase 1, a zone is picked mid-phase, phase 2 starts with the zone still
     * set and writes nothing, the zone goes off and the next phase edge writes again.
     */
    @Test fun aZonePickedMidRunStopsThePlansWritesUntilSwitchedOff() {
        val writes = mutableListOf<Double>()
        fun phaseStart(zone: Int, kph: Double) { if (SessionRules.phaseSpeedApplies(zone)) writes.add(kph) }
        phaseStart(0, 7.8)                  // phase 1, no zone
        var zone = 2                        // ZONE → Z2 at 10 min
        phaseStart(zone, 8.2)               // phase 2: the loop keeps the belt
        assertEquals(listOf(7.8), writes)
        zone = 0                            // ZONE → off
        phaseStart(zone, 7.0)               // phase 3: the plan's speed again
        assertEquals(listOf(7.8, 7.0), writes)
    }

    /** Steered at a zone: the run's metrics go under that zone's key, apart from the plan's fixed runs. */
    @Test fun aSteeredRunIsKeyedByItsZone() {
        val long = PlanData.Entry.Steady("long", null, 3600)
        assertEquals("long:z3", PlanMetrics.guidedKey(PlanMetrics.steerBase(long), 3))
        assertEquals("walk:z1", PlanMetrics.guidedKey(PlanMetrics.steerBase(PlanData.Entry.Walk(1800)), 1))
        assertEquals("", PlanMetrics.guidedKey(PlanMetrics.steerBase(PlanData.Entry.Tempo(600, 1200, 600)), 2))
        assertEquals(3, PlanMetrics.guidedZone("long:z3"))
    }
}
