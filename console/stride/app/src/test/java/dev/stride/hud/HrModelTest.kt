package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-walker heart model, learned against simulated hearts.
 *
 * Phase 1's claims, in the order the plan lists them: it recovers the heart
 * it is shown, it learns nothing from a walk that teaches nothing, it matures
 * across walks without freezing, and a guest is never written down.
 */
class HrModelTest {

    companion object {
        /** elapsedRealtime is never near zero on a console that has been up. */
        const val T0 = 5_000_000L

        /**
         * A normal walk with a few deliberate changes of pace — the walk gate
         * asks the owner for exactly this. Three up and one down, each held
         * four minutes so the slow heart has time to answer.
         */
        fun stepped(t: Double): Double = when {
            t < 240.0 -> 4.5
            t < 480.0 -> 5.5
            t < 720.0 -> 6.5
            t < 960.0 -> 5.0
            else -> 6.0
        }

        /** Drive one walk at 5 Hz. Returns the model so a test can ask it. */
        fun drive(
            model: HrModel,
            plant: HrPlant,
            seconds: Double,
            from: Double = 0.0,
            grade: (Double) -> Double = { 0.0 },
            kph: (Double) -> Double,
        ): HrModel {
            var t = from
            while (t < from + seconds) {
                val u = kph(t)
                val g = grade(t)
                val pulse = plant.step(u, g)
                model.sample(T0 + Math.round(t * 1000.0), pulse, u, g, moving = u > 0.0)
                t += 0.2
            }
            return model
        }
    }

    // --- recovery -------------------------------------------------------------

    @Test fun `recovers K, tau and theta of every preset from a stepped walk`() {
        for ((name, plant) in HrPlant.presets()) {
            val m = drive(HrModel(), plant, 1200.0, kph = ::stepped)
            val e = m.estimate()
            println("recovery %-9s K=%.2f (%.1f) tauUp=%.0f (%.0f) tauDown=%.0f (%.0f) theta=%.0f (%.0f) events=%d up=%d down=%d rms=%.2f".format(
                name, e.k, plant.k, e.tauUp, plant.tauUp, e.tauDown, plant.tauDown,
                e.theta, plant.theta, e.events, e.upEvents, e.downEvents, e.rms))
            assertTrue("$name: not learned", e.learned)
            assertEquals("$name: events", 4, e.events)
            assertEquals("$name: K", plant.k, e.k, plant.k * 0.15)
            assertEquals("$name: tauUp", plant.tauUp, e.tauUp, plant.tauUp * 0.35)
            assertEquals("$name: theta", plant.theta, e.theta, 5.0)
        }
    }

    @Test fun `learns the incline gain when there is a hill to learn it from`() {
        val plant = HrPlant.nominal()
        // Speed changes as usual, and the deck goes to 4% and back. Kg is
        // second-order for zone control and the tolerance says so.
        val m = drive(HrModel(), plant, 1440.0, kph = ::stepped, grade = { t ->
            if (t >= 1200.0 && t < 1320.0) 4.0 else 0.0
        })
        val e = m.estimate()
        println("grade Kg=%.2f (%.1f) gradeEvents=%d".format(e.kg, plant.kg, e.gradeEvents))
        assertTrue(e.gradeEvents >= 1)
        assertEquals(plant.kg, e.kg, 1.5)
    }

    // --- learning nothing from nothing ---------------------------------------

    @Test fun `a flat walk teaches nothing`() {
        val m = drive(HrModel(), HrPlant.nominal(), 1500.0) { 5.0 }
        val e = m.estimate()
        assertEquals(0, e.events)
        assertEquals(0, m.learningSeconds)
        assertFalse(e.learned)
        assertNull(HrModel.endOfWalk(HrModel.Stored.PRIOR, e, guest = false))
    }

    @Test fun `a dead strap teaches nothing however much the belt changes`() {
        val plant = HrPlant.nominal()
        // A pulse for the settling minute and a half, then nothing at all
        // through every change of pace.
        plant.dropouts += 90.0..10_000.0
        val m = drive(HrModel(), plant, 1200.0, kph = ::stepped)
        assertEquals(0, m.learningSeconds)
        assertEquals(0, m.estimate().events)
        assertFalse(m.estimate().learned)
    }

    @Test fun `the walk's own start is not a lesson`() {
        // Standing, then walking. A step from 0 to 5 km/h is the largest
        // change of pace any walk has, and it is not the linear response the
        // model describes — it must not count.
        val m = drive(HrModel(), HrPlant.nominal(), 600.0) { t -> if (t < 30.0) 0.0 else 5.0 }
        assertEquals(0, m.estimate().events)
        assertEquals(0, m.learningSeconds)
    }

    /**
     * The first owner walk, 24 November 2026, in miniature: a heart at rest,
     * a belt that starts at 4.8 km/h, and a model created on the first moving
     * frame — as MainActivity does — that assumes the pulse is already where
     * that speed puts it. It is not: it climbs for minutes. With a fixed
     * 60 s start-up the first change of pace landed on that climb and the
     * fit took the climb for the step (K 13.7 on the console).
     */
    private fun fromRest(plant: HrPlant, seconds: Double, kph: (Double) -> Double): HrModel {
        val m = HrModel(fromRest = true)
        var t = 0.0
        while (t < 30.0) { plant.step(0.0, 0.0); t += 0.2 }   // standing, no model yet
        while (t < seconds) {
            val u = kph(t)
            m.sample(T0 + Math.round(t * 1000.0), plant.step(u, 0.0), u, 0.0, true)
            t += 0.2
        }
        return m
    }

    @Test fun `the start-up climb is not credited to the first change of pace`() {
        val plant = HrPlant(8.0, 3.0, 70.0, 110.0, 15.0, 76.0)
        // The walk the owner is now asked for: four easy minutes, then up,
        // up, down, three and a half minutes each.
        val m = fromRest(plant, 870.0) { t ->
            when { t < 240.0 -> 4.8; t < 450.0 -> 5.8; t < 660.0 -> 6.8; else -> 5.7 }
        }
        val e = m.estimate()
        println("from rest: K=%.2f (8) tauUp=%.0f (70) theta=%.0f (15) events=%d".format(e.k, e.tauUp, e.theta, e.events))
        assertTrue(m.settled)
        assertEquals(3, e.events)
        assertEquals(plant.k, e.k, plant.k * 0.15)
    }

    @Test fun `a change made while the pulse is still climbing does not count`() {
        val plant = HrPlant(8.0, 3.0, 70.0, 110.0, 15.0, 76.0)
        // The first owner walk's timing: up at two and a half minutes, while
        // the start-up climb is still under way.
        val m = fromRest(plant, 300.0) { t -> if (t < 150.0) 4.8 else 5.8 }
        assertEquals("a change inside the start-up counted", 0, m.estimate().events)
        assertEquals(0, m.learningSeconds)
    }

    @Test fun `a short dropout mid-walk does not spoil the fit`() {
        val plant = HrPlant.nominal()
        plant.dropouts += 500.0..560.0
        val e = drive(HrModel(), plant, 1200.0, kph = ::stepped).estimate()
        assertTrue(e.learned)
        assertEquals(plant.k, e.k, plant.k * 0.15)
    }

    @Test fun `a heart outside the bounds is discarded, not clamped into use`() {
        // K = 25 bpm per km/h, over K_MAX. The fit must not come back as 20
        // and be believed: a clamped estimate is a number nobody measured.
        val plant = HrPlant(25.0, 3.0, 45.0, 35.0, 10.0, 20.0)
        val e = drive(HrModel(), plant, 1200.0, kph = ::stepped).estimate()
        assertFalse("believed a heart outside the bounds: K=${e.k}", e.learned)
        assertNull(HrModel.endOfWalk(HrModel.Stored.PRIOR, e, guest = false))
    }

    // --- across walks -----------------------------------------------------------

    @Test fun `guests are never persisted`() {
        val e = drive(HrModel(), HrPlant.nominal(), 1200.0, kph = ::stepped).estimate()
        assertTrue(e.learned && e.events >= HrModel.MIN_EVENTS)
        assertNull(HrModel.endOfWalk(HrModel.Stored.PRIOR, e, guest = true))
        assertNotNull(HrModel.endOfWalk(HrModel.Stored.PRIOR, e, guest = false))
    }

    @Test fun `the stored model converges over walks and still follows a changing heart`() {
        var stored = HrModel.Stored.PRIOR
        for (w in 1..5) {
            val plant = HrPlant.nominal(seed = w.toLong())
            val e = drive(HrModel(stored), plant, 1200.0, kph = ::stepped).estimate()
            stored = HrModel.endOfWalk(stored, e, guest = false) ?: stored
            println("walk %d K=%.2f tauUp=%.0f tauDown=%.0f theta=%.1f conf=%.1f".format(
                w, stored.k, stored.tauUp, stored.tauDown, stored.theta, stored.conf))
        }
        assertEquals(5, stored.walks)
        assertEquals(8.0, stored.k, 0.8)
        assertEquals(45.0, stored.tauUp, 12.0)
        assertEquals(10.0, stored.theta, 3.0)

        // The walker gets fitter: the same pace now costs fewer beats. The
        // capped confidence is what lets the stored model notice.
        for (w in 6..15) {
            val plant = HrPlant(6.0, 3.0, 45.0, 35.0, 10.0, 106.0, seed = w.toLong())
            val e = drive(HrModel(stored), plant, 1200.0, kph = ::stepped).estimate()
            stored = HrModel.endOfWalk(stored, e, guest = false) ?: stored
        }
        println("after the change K=%.2f".format(stored.k))
        assertEquals(15, stored.walks)
        assertTrue("stored K froze at ${stored.k}", stored.k < 6.7)
        assertTrue(stored.conf <= HrModel.CONF_CAP)
    }

    @Test fun `the merge takes the walk's time-averaged K, not where the fit ended`() {
        // 28 Nov 2026: the fit read about 5 through the run and 10.6 at the
        // very end. The end must not be what is kept.
        val e = HrModel.Estimate(k = 10.6, kg = 3.0, tauUp = 150.0, tauDown = 150.0, theta = 5.0,
            events = 8, upEvents = 2, downEvents = 6, gradeEvents = 0, rms = 1.9, learned = true,
            kAvg = 5.3)
        val stored = HrModel.Stored(k = 9.6, conf = 8.0, confUp = 4.0, confDown = 4.0, walks = 2)
        val after = HrModel.endOfWalk(stored, e, guest = false)!!
        assertTrue("stored K moved towards the end-of-walk 10.6: ${after.k}", after.k < 9.6)
        assertTrue(after.k > 5.3)
    }

    @Test fun `a run moves only the running K, a walk only the walking K`() {
        val stored = HrModel.Stored(k = 9.6, conf = 17.0, confUp = 9.0, confDown = 11.0, walks = 4)
        val run = HrModel.Estimate(k = 10.6, kg = 3.0, tauUp = 150.0, tauDown = 150.0, theta = 5.0,
            events = 8, upEvents = 2, downEvents = 6, gradeEvents = 0, rms = 1.9, learned = true,
            kAvg = 4.8, kAvgWalk = 9.6, kAvgRun = 4.8, walkSecs = 0, runSecs = 1100, walkEvents = 0, runEvents = 8)
        val a = HrModel.endOfWalk(stored, run, guest = false)!!
        assertEquals(9.6, a.k, 1e-9)
        assertEquals("an unlearned running K is replaced, not averaged with 0", 4.8, a.kRun, 1e-9)
        assertEquals(1, a.runWalks)
        assertEquals(5, a.walks)
        val walk = HrModel.Estimate(k = 9.0, kg = 3.0, tauUp = 30.0, tauDown = 30.0, theta = 10.0,
            events = 4, upEvents = 3, downEvents = 1, gradeEvents = 0, rms = 1.5, learned = true,
            kAvg = 9.0, kAvgWalk = 9.0, kAvgRun = 9.6, walkSecs = 600, runSecs = 0, walkEvents = 4, runEvents = 0)
        val b = HrModel.endOfWalk(a, walk, guest = false)!!
        assertEquals(4.8, b.kRun, 1e-9)
        assertTrue(b.k < 9.6 && b.k > 9.0)
        assertEquals(1, b.runWalks)
    }

    @Test fun `the time-averaged K recovers the heart on a walk`() {
        val e = drive(HrModel(), HrPlant.nominal(), 1200.0, kph = ::stepped).estimate()
        println("end K=%.2f averaged K=%.2f".format(e.k, e.kAvg))
        assertEquals(8.0, e.kAvg, 1.5)
    }

    @Test fun `a walk with no hill and no slowing leaves Kg and tauDown alone`() {
        val stored = HrModel.Stored(kg = 4.2, tauDown = 52.0, conf = 8.0, confDown = 8.0, confGrade = 8.0, walks = 3)
        val e = drive(HrModel(stored), HrPlant.nominal(), 1200.0) { t ->
            when { t < 240.0 -> 4.5; t < 480.0 -> 5.3; t < 720.0 -> 6.1; else -> 6.9 }
        }.estimate()
        assertEquals(0, e.downEvents)
        assertEquals(0, e.gradeEvents)
        val after = HrModel.endOfWalk(stored, e, guest = false)!!
        assertEquals(4.2, after.kg, 1e-9)
        assertEquals(52.0, after.tauDown, 1e-9)
        assertEquals(4, after.walks)
    }

    @Test fun `the stored model survives the person list, and a bad one does not`() {
        val m = HrModel.Stored(k = 7.3, kg = 2.6, tauUp = 61.0, tauDown = 44.0, theta = 12.5,
            walks = 4, conf = 14.0, confUp = 11.0, confDown = 3.0, confGrade = 1.0,
            kRun = 5.1, confRun = 6.0, runWalks = 2, gradeWalks = 1)
        assertEquals(m, hrModelFrom(hrModelJson(m)))
        // Hand-edited, or written by a future version with wider bounds:
        // dropped, so the walker starts from the prior rather than from it.
        assertNull(hrModelFrom(hrModelJson(m).put("tau_up", 400.0)))
        // Missing fields are the prior's.
        assertEquals(HrModel.Stored(walks = 2), hrModelFrom(org.json.JSONObject().put("walks", 2)))
        // A model stored before 28 Nov 2026 keeps its K as the walking K, and
        // the running K starts unlearned rather than at zero bpm per km/h.
        val old = hrModelJson(HrModel.Stored(k = 9.6, walks = 4, conf = 17.0))
        listOf("k_run", "conf_run", "run_walks", "grade_walks").forEach { old.remove(it) }
        val read = hrModelFrom(old)!!
        assertEquals(9.6, read.k, 1e-9)
        assertEquals(0.0, read.kRun, 1e-9)
        assertEquals(9.6, ZoneControl.gainFor(read).kRun, 1e-9)
        // A running K outside the bounds is as insane as any other field.
        assertNull(hrModelFrom(hrModelJson(m).put("k_run", 1.0)))
    }

    @Test fun `an insane stored model is ignored for the textbook prior`() {
        val bad = HrModel.Stored(k = 90.0)
        assertFalse(bad.sane())
        val m = HrModel(bad)
        assertEquals(HrModel.PRIOR_K, m.estimate().k, 1e-9)
    }
}
