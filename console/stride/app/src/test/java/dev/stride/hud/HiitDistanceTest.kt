package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** HIIT phases that end at a distance (owner, D-4, 20 Dec 2026), and [Hiit.advance]. */
class HiitDistanceTest {

    private fun run(w: Hiit.Workout) = Hiit.expand(w, 1.6, 19.0, -3.0, 12.0)
    private fun dist(name: String, m: Double, kph: Double) = Hiit.Phase(name, 0, kph, 0.0, meters = m)
    private fun timed(name: String, sec: Int, kph: Double) = Hiit.Phase(name, sec, kph, 0.0)
    private fun ok(o: JSONObject) = (Hiit.parse(o) as Hiit.Result.Ok).workout
    private fun bad(o: JSONObject) = Hiit.parse(o) is Hiit.Result.Bad

    // --- the model and its JSON -------------------------------------------------

    @Test fun aDistancePhaseRoundTripsAtFullPrecision() {
        val quarter = 0.25 * 1609.344                                  // 402.336 m, typed in miles
        val w = Hiit.Workout("w1", "Reps", null, listOf(
            Hiit.Item.Single(dist("Rep", 400.0, 12.0)),
            Hiit.Item.Single(dist("Quarter", quarter, 12.0)),
            Hiit.Item.Single(timed("Walk", 90, 5.0)),
        ))
        val back = ok(Hiit.toJson(w))
        assertEquals(w, back)
        assertEquals(400.0, back.phases[0].meters!!, 0.0)
        assertEquals(quarter, back.phases[1].meters!!, 0.0)
        assertNull(back.phases[2].meters)
        // Written as m, never as seconds.
        assertTrue(Hiit.toJson(w).getJSONArray("items").getJSONObject(0).has("m"))
        assertFalse(Hiit.toJson(w).getJSONArray("items").getJSONObject(0).has("sec"))
    }

    @Test fun aWorkoutSavedBeforeDistancesLoadsUnchanged() {
        val old = JSONObject("""{"id":"w1","name":"Old","preset":null,"items":[
            {"type":"phase","name":"Jog","sec":30,"kph":8.0,"grade":0}]}""")
        val w = ok(old)
        assertNull(w.phases[0].meters)
        assertEquals(30, w.phases[0].sec)
    }

    @Test fun distancesOutOfRangeAndRampedDistancesAreRefused() {
        fun one(phase: String) = JSONObject("""{"name":"x","items":[$phase]}""")
        assertTrue(bad(one("""{"type":"phase","m":10,"kph":8}""")))
        assertTrue(bad(one("""{"type":"phase","m":60000,"kph":8}""")))
        assertTrue(bad(one("""{"type":"phase","m":400,"kph":8,"end_kph":10}""")))
        assertFalse(bad(one("""{"type":"phase","m":400,"kph":8}""")))
    }

    @Test fun aDistancePhaseIsTimedAtItsClampedSpeed() {
        // 400 m at 12 km/h is 120 s; at 25 km/h, clamped to 19, it is 75.8 s.
        val s = run(Hiit.Workout("", "x", null, listOf(
            Hiit.Item.Single(dist("Rep", 400.0, 12.0)),
            Hiit.Item.Single(dist("Fast", 400.0, 25.0)),
        )))
        assertEquals(120.0, s[0].endSec, 1e-9)
        assertEquals(400.0 / (19.0 / 3.6), s[1].endSec - s[1].startSec, 1e-9)
        assertEquals(400.0, s[0].meters!!, 0.0)
    }

    // --- advance ----------------------------------------------------------------

    private val reps = run(Hiit.Workout("", "8 x 400", null, listOf(
        Hiit.Item.Grouped(Hiit.Group("Intervals", 8, listOf(dist("Rep", 400.0, 12.0), dist("Recover", 400.0, 7.2)))),
    )))

    @Test fun eightFourHundredsEndAtExactlyTheirMarksWhateverTheReadingsSay() {
        // A 200 ms poll at 12 km/h moves 0.67 m, and the board counts whole
        // metres: every phase is found a little past its mark. Readings of
        // whole metres, one per 0.2 s, at the phase's speed.
        var idx = 0; var steps = reps; var startM = 0.0; var t = 0.0; var exact = 0.0
        val endsAt = ArrayList<Double>()
        while (idx < steps.size) {
            exact += steps[idx].kph / 3.6 * 0.2
            t += 0.2
            val p = Hiit.advance(steps, idx, t, Math.floor(exact), startM, false)
            if (p.changed) endsAt.add(p.phaseStartM)
            idx = p.idx; steps = p.steps; startM = p.phaseStartM
        }
        // Every boundary is measured from the mark, not the reading that found it.
        assertEquals((1..16).map { it * 400.0 }, endsAt)
        assertEquals(6400.0, startM, 0.0)
    }

    @Test fun aDistancePhaseFinishedEarlyMovesTheRestUp() {
        // 400 m done at 100 s rather than the 120 s it was timed at.
        val p = Hiit.advance(reps, 0, 100.0, 400.0, 0.0, false)
        assertEquals(1, p.idx)
        assertTrue(p.changed)
        assertEquals(100.0, p.steps[0].endSec, 1e-9)
        assertEquals(100.0, p.steps[1].startSec, 1e-9)
        assertEquals(reps.last().endSec - 20.0, p.steps.last().endSec, 1e-9)
    }

    @Test fun aDistancePhaseStillShortIsStretchedNotEnded() {
        // 121 s gone, past the 120 s estimate, and only 350 m: 50 m more at
        // 12 km/h is 15 s, plus slack.
        val p = Hiit.advance(reps, 0, 121.0, 350.0, 0.0, false)
        assertEquals(0, p.idx)
        assertFalse(p.changed)
        assertEquals(121.0 + 15.0 + Hiit.STRETCH_SLACK_SEC, p.steps[0].endSec, 1e-9)
        // And then left alone until the new estimate runs out.
        val q = Hiit.advance(p.steps, 0, 126.0, 370.0, 0.0, false)
        assertSame(p.steps, q.steps)
    }

    @Test fun timedPhasesKeepTheirTimetable() {
        val s = run(Hiit.Workout("", "x", null, listOf(
            Hiit.Item.Single(timed("A", 60, 8.0)), Hiit.Item.Single(timed("B", 60, 8.0)))))
        val p = Hiit.advance(s, 0, 60.4, 140.0, 0.0, false)
        assertEquals(1, p.idx)
        assertSame(s, p.steps)                 // not retimed: it ended on its second
        assertEquals(140.0, p.phaseStartM, 0.0)
        assertEquals(2, Hiit.advance(s, 1, 120.0, 270.0, 140.0, false).idx)
    }

    @Test fun nextEndsAnyPhaseNowAndTheNextStartsWhereTheBeltIs() {
        val p = Hiit.advance(reps, 0, 30.0, 97.0, 0.0, true)
        assertEquals(1, p.idx)
        assertEquals(97.0, p.phaseStartM, 0.0)
        assertEquals(30.0, p.steps[1].startSec, 1e-9)
        // NEXT on the last phase finishes the workout.
        val last = reps.size - 1
        assertEquals(reps.size, Hiit.advance(reps, last, 10.0, 0.0, 0.0, true).idx)
    }

    @Test fun mixedWorkoutsCarryOnFromTimeToDistance() {
        val s = run(Hiit.Workout("", "x", null, listOf(
            Hiit.Item.Single(timed("Walk", 60, 5.0)), Hiit.Item.Single(dist("Run", 1000.0, 10.0)))))
        val p = Hiit.advance(s, 0, 60.0, 83.0, 0.0, false)
        assertEquals(83.0, p.phaseStartM, 0.0)  // the distance counts from where the walk left the belt
        assertEquals(1, Hiit.advance(p.steps, 1, 300.0, 1082.0, 83.0, false).idx)
        assertEquals(2, Hiit.advance(p.steps, 1, 300.0, 1083.0, 83.0, false).idx)
    }
}
