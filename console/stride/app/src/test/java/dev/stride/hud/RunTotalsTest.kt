package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The run-only totals (cool-down excluded) and the Home Assistant `last_run`
 * payload built from them. Both are hand-built JSON, so every test parses the
 * output with a real JSON parser — a stray comma is a blank HUD.
 */
class RunTotalsTest {

    private val run = RunTotals(
        elapsed = 1800.0, distance = 5000.0, calories = 420.0, climbM = 34.2,
        avgSpeed = 10.0, maxSpeed = 11.3, avgIncline = 2.4, maxIncline = 6.0,
        avgPulse = 158, maxPulse = 172, zoneSecs = listOf(10, 20, 30, 200, 1500, 40),
    )
    private val whole = run.copy(elapsed = 2100.0, distance = 5335.0, calories = 450.0)

    private fun frame(speed: Double, distance: Double, elapsed: Double, session: Int) =
        Snapshot(speed = speed, incline = 1.0, targetSpeed = speed, targetIncline = 1.0,
            distance = distance, elapsed = elapsed, calories = 450.0, pulse = 120,
            fan = 0, session = session, workout = "route", dmk = false,
            runawayKph = 0.0, ramping = "", phaseLeft = 0.0, boardMode = 0,
            avgSpeed = 10.0, maxSpeed = 11.0, avgIncline = 2.0, maxIncline = 6.0)

    @Test fun paceIsMinutesPerUnit() {
        assertEquals(6.0, RunTotals.pace(10.0, "km"), 1e-9)
        // 10 km/h is 9:39 a mile.
        assertEquals(9.656, RunTotals.pace(10.0, "mi"), 1e-3)
    }

    @Test fun paceStandingStillIsZeroNotInfinity() {
        assertEquals(0.0, RunTotals.pace(0.0, "mi"), 0.0)
        assertEquals(0.0, RunTotals.pace(0.5, "km"), 0.0)
    }

    @Test fun runObjectParses() {
        val o = JSONObject(run.toJson())
        assertEquals(1800, o.getInt("elapsed"))
        assertEquals(5000, o.getInt("distance"))
        assertEquals(34.2, o.getDouble("climbM"), 1e-9)
        assertEquals(158, o.getInt("avgPulse"))
        assertEquals(6, o.getJSONArray("zoneSecs").length())
    }

    @Test fun snapshotCarriesRunClimbAndPace() {
        val snap = frame(speed = 10.0, distance = 5335.0, elapsed = 2100.0,
            session = Session.SUMMARY).copy(units = "mi", climbM = 34.2, run = run)
        val o = JSONObject(snap.toJson())
        // Live figures stay cumulative — HA's total_increasing depends on it.
        assertEquals(5335, o.getInt("distance"))
        assertEquals(5000, o.getJSONObject("run").getInt("distance"))
        assertEquals(34.2, o.getDouble("climbM"), 1e-9)
        assertEquals(9.66, o.getDouble("pace"), 1e-9)
    }

    @Test fun snapshotWithoutRunStillParses() {
        val snap = frame(speed = 0.0, distance = 0.0, elapsed = 0.0,
            session = Session.WELCOME)
        val o = JSONObject(snap.toJson())
        assertFalse(o.has("run"))
        assertEquals(0.0, o.getDouble("pace"), 0.0)
    }

    @Test fun lastRunSeparatesTheCooldown() {
        val o = JSONObject(RunTotals.lastRunJson(
            run = run, session = whole, who = "Alex \"A\"", haPerson = "person.ownerModel",
            startedAt = "2026-12-05T09:00:00-05:00", endedAt = "2026-12-05T09:35:00-05:00",
            plan = "", workout = "route", units = "mi", zoneTarget = 4, hrMax = 180))
        assertEquals("2026-12-05T09:35:00-05:00", o.getString("ended_at"))
        assertEquals("Alex \"A\"", o.getString("who"))
        assertEquals("casual", o.getString("plan"))
        assertEquals(1800, o.getInt("elapsed_s"))
        assertEquals(3.11, o.getDouble("distance_mi"), 1e-9)
        assertEquals(112, o.getInt("climb_ft"))
        assertEquals(9.66, o.getDouble("avg_pace_min_mi"), 1e-9)
        assertEquals(158, o.getInt("avg_hr"))
        assertEquals(1500, o.getInt("zone4_s"))
        assertEquals(300, o.getInt("cooldown_s"))
        assertEquals(335, o.getInt("cooldown_m"))
        assertEquals(5335, o.getInt("session_distance_m"))
        assertEquals(4, o.getInt("zone_target"))
    }

    @Test fun lastRunWithoutZonesOrCooldown() {
        val flat = run.copy(zoneSecs = emptyList(), avgPulse = 0, maxPulse = 0)
        val o = JSONObject(RunTotals.lastRunJson(
            run = flat, session = flat, who = "Sam", haPerson = "",
            startedAt = "", endedAt = "2026-12-05T09:35:00-05:00",
            plan = "Hilly 5k", workout = "route", units = "km", zoneTarget = 0, hrMax = 0))
        assertEquals(0, o.getInt("zone4_s"))
        assertEquals(0, o.getInt("cooldown_s"))
        assertEquals(0, o.getInt("avg_hr"))
        assertTrue(o.getString("started_at").isEmpty())
    }
}
