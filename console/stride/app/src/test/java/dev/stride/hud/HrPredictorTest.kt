package dev.stride.hud

import dev.stride.hud.HrModelTest.Companion.drive
import dev.stride.hud.HrModelTest.Companion.stepped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The prediction phase 2 will steer on: where the pulse is going, not where
 * it is.
 */
class HrPredictorTest {

    /** A model that has learned the nominal heart, mid-walk at 6 km/h, and
     *  the plant it learned it from — so a test can carry on the same walk. */
    private fun learned(): Pair<HrModel, HrPlant> {
        val plant = HrPlant.nominal()
        val m = drive(HrModel(), plant, 1200.0, kph = ::stepped)
        assertTrue(m.estimate().learned)
        return m to plant
    }

    @Test fun `the predicted settling pulse leads the measured one after a step`() {
        val (m, plant) = learned()
        // Step 6.0 -> 7.0 at t=1200 and watch.
        val target = 7.0
        var t = 1200.0
        var early = 0
        var measuredEarly = 0
        val lag = plant.theta + plant.tauUp / 2.0
        while (t < 1200.0 + lag + 0.1) {
            val p = plant.step(target, 0.0)
            m.sample(HrModelTest.T0 + Math.round(t * 1000.0), p, target, 0.0, true)
            t += 0.2
            if (Math.abs(t - 1205.0) < 0.1) {
                early = HrPredictor.predictedEq(m.fit(), m.recentHr(), target, 0.0)
                measuredEarly = m.recentHr()
            }
        }
        val atLag = HrPredictor.predictedEq(m.fit(), m.recentHr(), target, 0.0)
        val settles = plant.eqAt(target, 0.0)
        println("predict: settles=%.1f early eq=%d (measured %d) eq@θ+τ/2=%d".format(
            settles, early, measuredEarly, atLag))
        // Five seconds after the step the heart has not moved at all — it is
        // still inside its dead time — and the prediction is already most of
        // the way there. That lead is the whole point.
        assertTrue("measured had already moved", settles - measuredEarly > 6.0)
        assertEquals("early prediction", settles, early.toDouble(), 3.0)
        assertEquals("prediction at θ+τ/2", settles, atLag.toDouble(), 3.0)
    }

    @Test fun `predictedAt tracks the real heart a minute out`() {
        val (m, plant) = learned()
        val target = 7.0
        var t = 1200.0
        // Two seconds into the step, ask for a minute ahead.
        while (t < 1202.0) {
            m.sample(HrModelTest.T0 + Math.round(t * 1000.0), plant.step(target, 0.0), target, 0.0, true)
            t += 0.2
        }
        val ahead = HrPredictor.predictedAt(m.fit(), m.recentHr(), target, 0.0, 60)
        while (t < 1262.0) {
            m.sample(HrModelTest.T0 + Math.round(t * 1000.0), plant.step(target, 0.0), target, 0.0, true)
            t += 0.2
        }
        println("predictAt: +60s predicted=%d truth=%.1f".format(ahead, plant.truth))
        assertEquals(plant.truth, ahead.toDouble(), 4.0)
    }

    @Test fun `no reading means no prediction`() {
        val (m, _) = learned()
        assertEquals(0, HrPredictor.predictedEq(m.fit(), 0, 7.0, 0.0))
        assertEquals(0, HrPredictor.predictedAt(m.fit(), 0, 7.0, 0.0, 30))
        assertEquals(0, HrPredictor.predictedEq(null, 140, 7.0, 0.0))
    }

    @Test fun `a strap that has gone quiet stops the prediction within seconds`() {
        val plant = HrPlant.nominal()
        plant.dropouts += 600.0..10_000.0
        val m = drive(HrModel(), plant, 610.0, kph = ::stepped)
        assertEquals(0, m.recentHr())
    }

    @Test fun `a new walker on the prior still gets a sensible prediction`() {
        // No learning yet — a flat five minutes. The prior's K is the
        // nominal plant's, but c has to have come from this walk's pulse.
        val plant = HrPlant.nominal()
        val m = drive(HrModel(), plant, 300.0) { 5.0 }
        val eq = HrPredictor.predictedEq(m.fit(), m.recentHr(), 5.0, 0.0)
        assertEquals(plant.eqAt(5.0, 0.0), eq.toDouble(), 4.0)
    }
}
