package dev.stride.hud

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Today's zone loop, closed around a simulated heart.
 *
 * The characterisation that phase 2 of `claudeDesign/HR_PREDICTIVE_CONTROL.md`
 * is measured against. `ZoneControlTest` pins the loop's rules with scripted
 * pulses, which cannot answer the belt and so cannot show what the owner
 * complained of on 24 November 2026: a climb to near-sprint before the zone,
 * then the pulse sailing past the zone's ceiling. This reproduces it, and the
 * numbers it prints are the "before" column of phase 2's commit message.
 *
 * These assertions pin the *fault*. When phase 2 replaces the decision, this
 * test is expected to fail and be turned round into the acceptance test.
 */
class ZoneControlPlantTest {

    /** The plan document's walker: floors 0/119/131/143/154/166, max 178. */
    private val floors = HrZones.floors(43, 60)

    class Metrics(
        val peakKph: Double,
        val neededKph: Double,
        val peakHr: Double,
        val ceiling: Int,
        val toZoneSec: Double,
        val reversals: Int,
    ) {
        override fun toString() =
            "peak %.1f km/h (zone needs %.1f), peak HR %.0f vs ceiling %d, in zone at %.0f s, %d reversals"
                .format(peakKph, neededKph, peakHr, ceiling, toZoneSec, reversals)
    }

    private fun run(plant: HrPlant, target: Int, startKph: Double, seconds: Double = 1200.0): Metrics {
        val c = ZoneControl()
        var kph = startKph
        var t = 0.0
        var peakKph = kph
        var peakHr = 0.0
        var toZone = -1.0
        var lastDir = 0
        var reversals = 0
        val floor = floors[target]
        val ceiling = if (target < HrZones.TOP) floors[target + 1] - 1 else HrZones.maxPulse(43, 0)
        while (t < seconds) {
            val now = Math.round(t * 1000.0)
            val pulse = plant.step(kph, 0.0)
            c.sample(now, pulse)
            val d = c.decide(now, pulse, floors, target, kph, 0.8, 19.31)
            if (d != null) {
                val dir = if (d.kph > kph) 1 else -1
                if (lastDir != 0 && dir != lastDir) reversals++
                lastDir = dir
                kph = d.kph
            }
            if (kph > peakKph) peakKph = kph
            if (plant.truth > peakHr) peakHr = plant.truth
            if (toZone < 0 && plant.truth >= floor) toZone = t
            t += 0.2
        }
        return Metrics(peakKph, plant.kphFor(floor.toDouble()), peakHr, ceiling, toZone, reversals)
    }

    @Test fun `before - zone 1 to target 3 overshoots on a slow heart`() {
        // 3.5 km/h settles at 120: zone 1, the owner's starting point. On the
        // sluggish heart — see HrPlant.sluggish for why that one and not the
        // textbook heart — the loop stacks steps for minutes before the pulse
        // answers any of them.
        val m = run(HrPlant.sluggish(), target = 3, startKph = 3.5)
        println("before sluggish z1->3: $m")
        assertTrue("no overshoot of speed: $m", m.peakKph > m.neededKph + 1.0)
        assertTrue("no overshoot of the ceiling: $m", m.peakHr > m.ceiling)
    }

    @Test fun `before - the textbook heart does not show the complaint`() {
        // Pinned so the finding cannot quietly change: against τ 45 s and
        // θ 10 s the phase 3 loop behaves, which is what the 23 September
        // walk reported. The fault needs a slower heart than the textbook's.
        val m = run(HrPlant.nominal(), target = 3, startKph = 3.5)
        println("before nominal z1->3: $m")
        assertTrue("the textbook heart overshot after all: $m", m.peakHr <= m.ceiling)
    }

    @Test fun `before - metrics across the presets`() {
        // Printed, not asserted: the table phase 2 is compared against.
        val corners = HrPlant.presets() + ("slowHighGain" to HrPlant.slowHighGain())
        for ((name, plant) in corners) {
            for (target in intArrayOf(2, 3, 4)) {
                val start = plant.kphFor(floors[1] + 2.0)  // low in zone 1
                println("before %-12s z1->%d: %s".format(name, target, run(plant, target, start)))
            }
        }
    }
}
