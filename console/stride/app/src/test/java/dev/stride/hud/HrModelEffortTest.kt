package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model's two splits of 28 Nov 2026, on simulated hearts.
 *
 * - **Walking and running K apart** ([HrModel.RUN_KPH]): on the owner's 28 Nov
 *   heart (9.5 bpm per km/h walking, 5 running), a run must leave the walking
 *   K alone, and the single K it replaced is printed beside it for the record.
 * - **A route walked at one pace teaches Kg** and nothing else, which needs K
 *   held while only the grade is teaching — without that the fit wandered out
 *   of bounds and the walk was thrown away.
 */
class HrModelEffortTest {

    private val T0 = HrModelTest.T0

    /** The owner's stored model on the console, 28 Nov 2026 17:10. */
    private val ownerModel = HrModel.Stored(k = 9.6025, kg = 3.0, tauUp = 103.3, tauDown = 99.6, theta = 5.9,
        walks = 4, conf = 17.0, confUp = 9.0, confDown = 11.0, confGrade = 0.0)

    /** The single-K merge this replaced (b785b23), for comparison. */
    private fun oldMerge(stored: HrModel.Stored, est: HrModel.Estimate): HrModel.Stored? {
        if (!est.learned || est.events < HrModel.MIN_EVENTS) return null
        val q = HrModel.quality(est.rms)
        val wK = est.events * q
        val cK = Math.min(stored.conf, HrModel.CONF_CAP)
        return stored.copy(k = (stored.k * cK + est.kAvg * wK) / (cK + wK),
            walks = stored.walks + 1, conf = Math.min(cK + wK, HrModel.CONF_CAP))
    }

    /** One walk from a stopped belt, on any heart, at 5 Hz. */
    private fun drive(model: HrModel, heart: Heart, seconds: Double,
                      grade: (Double) -> Double = { 0.0 }, kph: (Double) -> Double): HrModel.Estimate {
        var t = 0.0
        while (t < seconds) {
            val u = kph(t)
            val g = grade(t)
            val pulse = heart.step(u, g)
            model.sample(T0 + Math.round(t * 1000.0), pulse, u, g, moving = u > 0.0)
            t += 0.2
        }
        return model.estimate()
    }

    /** A walking walk: four changes, all under 7 km/h, 4 min each. */
    private fun walking(t: Double) = when {
        t < 240.0 -> 4.8; t < 480.0 -> 5.6; t < 720.0 -> 6.4; t < 960.0 -> 5.2; else -> 6.0
    }

    /** A run shaped like the loop's 28 Nov zone 4: 9.7 by hand, +1.0 twice,
     *  then −0.4 trims every 200 s. */
    private fun running(t: Double) = when {
        t < 60.0 -> 4.8; t < 300.0 -> 9.7; t < 500.0 -> 10.7; t < 700.0 -> 11.7
        t < 900.0 -> 11.3; t < 1100.0 -> 10.9; t < 1300.0 -> 10.5; else -> 10.1
    }

    private fun ownerFromRest(seed: Long): OwnerHeart {
        val h = OwnerHeart.nov28(seed)
        h.startAt(h.eqAt(0.0), 0.0)
        return h
    }

    @Test fun `runs leave the walking K alone, and teach a running K of their own`() {
        val plan = listOf("run", "walk", "run", "run", "walk", "run", "run", "walk")
        var old = ownerModel
        var split = ownerModel
        println("  (a) owner heart nov28: walking K 9.5 below 7 km/h, running K 5 above")
        println("  %-5s %-4s %7s %7s %7s %7s %4s %4s | %8s | %8s %8s".format(
            "walk", "kind", "kAvg", "kWalk", "kRun", "evW/R", "", "", "old K", "split K", "split Kr"))
        for ((i, kind) in plan.withIndex()) {
            val seed = 100L + i
            val prof: (Double) -> Double = if (kind == "run") ::running else ::walking
            val secs = if (kind == "run") 1500.0 else 1200.0
            val eOld = drive(HrModel(old, fromRest = true), ownerFromRest(seed), secs, kph = prof)
            old = oldMerge(old, eOld) ?: old
            val e = drive(HrModel(split, fromRest = true), ownerFromRest(seed), secs, kph = prof)
            split = HrModel.endOfWalk(split, e, guest = false) ?: split
            println("  %-5d %-4s %7.2f %7.2f %7.2f %4d/%-2d %4ds %4ds | %8.2f | %8.2f %8.2f (%d run walks)".format(
                i + 1, kind, e.kAvg, e.kAvgWalk, e.kAvgRun, e.walkEvents, e.runEvents, e.walkSecs, e.runSecs,
                old.k, split.k, split.kRun, split.runWalks))
        }
        // The single K this replaced ratchets down with every run.
        assertTrue("one K: ${old.k}", old.k < 8.0)
        assertEquals("walking K", 9.5, split.k, 0.5)
        // Learned high (true 5): the fit starts from, and is held to, the
        // stored walking K. High is the safe side — moves come out smaller.
        assertTrue("running K ${split.kRun}", split.kRun in 5.0..7.5)
        assertEquals(5, split.runWalks)
        assertEquals(ownerModel.walks + 8, split.walks)
    }

    @Test fun `each walk's K lands in its own regime`() {
        // Same two profiles from the textbook prior, to see what the bank
        // learns with nothing stored.
        for ((name, prof, secs) in listOf(Triple("walking", ::walking, 1200.0), Triple("running", ::running, 1500.0))) {
            val e = drive(HrModel(fromRest = true), ownerFromRest(7L), secs, kph = prof)
            println("  prior, %-8s kAvg %.2f walk %.2f (%d s, %d ev) run %.2f (%d s, %d ev) end K %.2f τ %.0f/%.0f θ %.0f".format(
                name, e.kAvg, e.kAvgWalk, e.walkSecs, e.walkEvents, e.kAvgRun, e.runSecs, e.runEvents,
                e.k, e.tauUp, e.tauDown, e.theta))
            if (name == "walking") {
                assertEquals(0, e.runEvents); assertEquals(0, e.runSecs)
                assertEquals(9.5, e.kAvgWalk, 1.0)
            } else {
                assertEquals(0, e.walkEvents); assertEquals(0, e.walkSecs)
                assertTrue("running ${e.kAvgRun}", e.kAvgRun in 4.5..7.5)
            }
        }
    }

    // --- (b) routes -------------------------------------------------------------

    /** "Big loop 3x" from the console's routes.json, first 15
     *  segments: [startM, endM, incline %]. */
    private val bigLoopStart = listOf(
        0.0 to 2.0, 150.0 to -0.5, 450.0 to -2.0, 600.0 to 1.5, 750.0 to 3.0, 900.0 to 0.5,
        1050.0 to -1.5, 1200.0 to 2.5, 1350.0 to 4.0, 1500.0 to 7.0, 1650.0 to 3.0, 1800.0 to 0.0,
        1950.0 to -2.0, 2100.0 to 1.0, 2250.0 to -1.0,
    )

    /** The deck as `driveIncline` moves it: 1 % per 3 s towards the segment's
     *  grade, at a constant walking pace. */
    private fun routeGrade(kph: Double): (Double) -> Double {
        var g = 0.0
        var lastT = -1.0
        var lastMove = -99.0
        return { t ->
            if (t != lastT) {
                lastT = t
                val m = Math.max(0.0, t - 60.0) * kph / 3.6
                val goal = bigLoopStart.last { it.first <= m }.second
                if (Math.abs(g - goal) > 0.05 && t - lastMove >= 3.0) {
                    g = if (g < goal) Math.min(g + 1.0, goal) else Math.max(g - 1.0, goal)
                    lastMove = t
                }
            }
            g
        }
    }

    @Test fun `a route walked at one pace teaches Kg, and only Kg`() {
        val stored = HrModel.Stored(k = 8.5, kg = 3.0, conf = 12.0, walks = 3)
        println("  (b) 5.0 km/h, the big loop grades, 32 min; stored K 8.5, Kg 3.0 (prior)")
        for ((name, plant) in HrPlant.presets()) {
            val e = drive(HrModel(stored, fromRest = true), plant, 1920.0, grade = routeGrade(5.0)) { 5.0 }
            val after = HrModel.endOfWalk(stored, e, guest = false)
            println("  %-12s true Kg %.1f τ %.0f/%.0f θ %.0f | fit Kg %.2f τ %.0f/%.0f θ %.0f rms %.2f events %d grade %d".format(
                name, plant.kg, plant.tauUp, plant.tauDown, plant.theta, e.kg, e.tauUp, e.tauDown, e.theta, e.rms,
                e.events, e.gradeEvents))
            assertTrue("$name: not learned", e.learned)
            assertEquals("$name: speed events", 0, e.events)
            assertTrue("$name: grade events ${e.gradeEvents}", e.gradeEvents >= HrModel.MIN_EVENTS)
            assertNotNull("$name: not merged", after)
            after!!
            assertEquals("$name: Kg", plant.kg, after.kg, 0.6)
            assertEquals("$name: K moved", stored.k, after.k, 1e-9)
            assertEquals("$name: τ_up moved", stored.tauUp, after.tauUp, 1e-9)
            assertEquals("$name: θ moved", stored.theta, after.theta, 1e-9)
            assertEquals("$name: counted as a walk that taught K", stored.walks, after.walks)
            assertEquals(1, after.gradeWalks)
        }
        // Over several route walks, from the prior.
        var s = HrModel.Stored.PRIOR
        for (w in 1..4) {
            val e = drive(HrModel(s, fromRest = true), HrPlant.nominal(seed = w.toLong()), 1920.0, grade = routeGrade(5.0)) { 5.0 }
            s = HrModel.endOfWalk(s, e, guest = false) ?: s
            println("  nominal, route walk %d: Kg %.2f (true 3.0) K %.2f walks %d gradeWalks %d confGrade %.1f".format(
                w, s.kg, s.k, s.walks, s.gradeWalks, s.confGrade))
        }
        assertEquals(4, s.gradeWalks)
        assertEquals(0, s.walks)
        assertEquals(3.0, s.kg, 0.5)
        // A heart whose Kg is not the prior's: does it move there?
        var s2 = HrModel.Stored.PRIOR
        for (w in 1..4) {
            val plant = HrPlant(8.0, 6.0, 45.0, 35.0, 10.0, 92.0, seed = w.toLong())
            val e = drive(HrModel(s2, fromRest = true), plant, 1920.0, grade = routeGrade(5.0)) { 5.0 }
            s2 = HrModel.endOfWalk(s2, e, guest = false) ?: s2
            println("  Kg-6 heart, route walk %d: Kg %.2f K %.2f (untouched) gradeWalks %d".format(w, s2.kg, s2.k, s2.gradeWalks))
        }
        // From the prior's 3.0 to a heart twice that: the stored Kg follows.
        assertEquals(6.0, s2.kg, 0.8)
        assertEquals(HrModel.PRIOR_K, s2.k, 1e-9)
    }

    @Test fun `K is right on a route walk with the walker's own changes of speed`() {
        // The owner's Hilly 5k runs had speed changes on top of the grades: both
        // gains at once.
        val plant = HrPlant.nominal()
        val e = drive(HrModel(fromRest = true), plant, 1920.0, grade = routeGrade(5.5), kph = { t ->
            when { t < 400.0 -> 5.0; t < 800.0 -> 5.8; t < 1200.0 -> 6.5; t < 1600.0 -> 5.4; else -> 6.0 }
        })
        println("  route + speed: K %.2f (8) kAvg %.2f walk %.2f Kg %.2f (3) events %d grade %d".format(
            e.k, e.kAvg, e.kAvgWalk, e.kg, e.events, e.gradeEvents))
        // Before K was held through grade-only stretches this read 9.3.
        assertEquals(8.0, e.kAvgWalk, 0.6)
        assertEquals(3.0, e.kg, 0.6)
    }
}
