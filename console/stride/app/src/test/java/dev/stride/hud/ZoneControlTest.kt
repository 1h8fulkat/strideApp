package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The loop that drives the belt, driven through scripted walks.
 *
 * This is the test that matters most on this branch, because it is the only
 * place the belt-commanding logic can be wrung out without somebody standing
 * on a moving treadmill. The treadmill gate is still mandatory — see the phase
 * 3 section of `claudeDesign/HEART_RATE_ZONES.md` — but the gate confirms a
 * feel, and these confirm the arithmetic that produces it.
 *
 * Three groups, in descending order of how much they would cost to get wrong:
 * the holds (a dropped strap, a stopped belt, the board's limits), the ramp
 * (one small step, then a real wait), and the override handshake.
 */
class ZoneControlTest {

    /** A 43-year-old resting at 60, with Tanaka's 178: the walker the plan
     *  document works its examples through. Floors land at 0/119/131/143/154/166. */
    private val floors = HrZones.floors(43, 60)

    /** One thing the loop did: when, and what it asked the belt for. */
    private class Move(val at: Double, val kph: Double, val why: String = "")

    /** Drive a walk through the loop at the poll loop's real 5 Hz, applying
     *  every adjustment to the setpoint the way MainActivity does.
     *
     *  Returns every adjustment with the second it happened on, so a test can
     *  assert on the shape of a ramp — and on when it stopped — rather than on
     *  one frame of it. */
    private fun walk(
        c: ZoneControl,
        seconds: Double,
        targetZone: Int,
        startKph: Double = 5.0,
        minKph: Double = 0.8,
        maxKph: Double = 19.31,
        gain: ZoneControl.Gain = ZoneControl.Gain.PRIOR,
        topPulse: Int = 0,
        autoMax: Double = 0.0,
        hand: (Double) -> Double? = { null },
        bpm: (Double) -> Int,
    ): MutableList<Move> {
        val moves = mutableListOf<Move>()
        var kph = startKph
        var at = 0.0
        while (at <= seconds) {
            val now = Math.round(at * 1000.0)
            // The walker's own buttons, when the test scripts them. Every
            // frame then tells the loop the setpoint, as driveZone does — so
            // every test here also checks the loop's own moves are never
            // mistaken for a change by hand.
            hand(at)?.let { kph = it }
            c.noteSetpoint(now, kph)
            val pulse = bpm(at)
            c.sample(now, pulse)
            val d = c.decide(now, pulse, floors, targetZone, kph, minKph, maxKph, gain, topPulse, autoMax)
            if (d != null) { kph = d.kph; moves.add(Move(at, kph, d.why)) }
            at += 0.2
        }
        return moves
    }

    // --- the holds ------------------------------------------------------------

    @Test fun `a strap that drops out holds the belt where it is`() {
        val c = ZoneControl()
        // A minute in zone 1 with a target of 3 — the loop is climbing, so it
        // is in exactly the state where a bug would keep it climbing — and
        // then the strap comes off for two minutes. This is the treadmill
        // gate's own test: removing the strap mid-walk must hold the belt,
        // not accelerate it.
        val moves = walk(c, 180.0, targetZone = 3) { t -> if (t < 60.0) 120 else 0 }
        assertTrue("never started climbing, so the test proves nothing", moves.isNotEmpty())
        assertTrue(
            "the loop went on adjusting after the strap died, last at ${moves.last().at}s",
            moves.last().at < 60.0,
        )
    }

    @Test fun `zero bpm never reads as far below the zone`() {
        val c = ZoneControl()
        // The whole walk with no reading at all. A loop that took 0 bpm for a
        // very low heart rate would wind the belt up the entire time.
        val moves = walk(c, 300.0, targetZone = 5) { 0 }
        assertTrue("accelerated on a dead strap: $moves", moves.isEmpty())
    }

    @Test fun `a belt below the board minimum is never stepped up into it`() {
        val c = ZoneControl()
        // Setpoint 0.0 with a board minimum of 0.8: the walk is not running.
        // Starting it is not this loop's job.
        val moves = walk(c, 120.0, targetZone = 4, startKph = 0.0) { 100 }
        assertTrue("started a stopped belt: $moves", moves.isEmpty())
    }

    @Test fun `the loop is off unless a real zone is targeted`() {
        val c = ZoneControl()
        for (z in intArrayOf(0, -1, 6, 99)) {
            val moves = walk(ZoneControl(), 120.0, targetZone = z) { 100 }
            assertTrue("target $z drove the belt: $moves", moves.isEmpty())
        }
        assertFalse(c.atLimit)
    }

    @Test fun `inside the target zone it does nothing at all`() {
        val c = ZoneControl()
        // 148 bpm is zone 3 for this walker (143..153).
        val moves = walk(c, 600.0, targetZone = 3) { 148 }
        assertTrue("adjusted a walk already in the zone: $moves", moves.isEmpty())
    }

    @Test fun `the board ceiling stops the ramp and says so`() {
        val c = ZoneControl()
        // Target zone 5 with a pulse that will not rise: the loop climbs to
        // the board's maximum and then has to stop.
        val moves = walk(c, 1800.0, targetZone = 5, startKph = 19.0, maxKph = 19.31) { 100 }
        assertTrue("never reached the ceiling", moves.isNotEmpty())
        assertEquals(19.31, moves.last().kph, 0.001)
        assertTrue("at the ceiling and not saying so", c.atLimit)
    }

    @Test fun `the board floor stops the climb down and says so`() {
        val c = ZoneControl()
        val moves = walk(c, 1800.0, targetZone = 1, startKph = 1.0, minKph = 0.8) { 175 }
        assertEquals(0.8, moves.last().kph, 0.001)
        assertTrue("at the floor and not saying so", c.atLimit)
    }

    @Test fun `atLimit clears once the belt has room again`() {
        val c = ZoneControl()
        walk(c, 600.0, targetZone = 5, startKph = 19.31, maxKph = 19.31) { 100 }
        assertTrue(c.atLimit)
        // Same controller, a lower setpoint: there is room, so the complaint
        // goes away rather than sticking for the rest of the walk.
        walk(c, 60.0, targetZone = 5, startKph = 10.0) { 100 }
        assertFalse("atLimit stuck after the belt had room", c.atLimit)
    }

    // --- the move: sized from K, then a real wait ------------------------------

    /** The owner's stored model: K 9.6 from two walks, so the full cap. */
    private val owner = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)

    @Test fun `the first move comes one dwell after engaging, and not before`() {
        val early = walk(ZoneControl(), 19.0, targetZone = 3) { 120 }
        assertTrue("moved inside the first dwell: $early", early.isEmpty())
        val moves = walk(ZoneControl(), 21.0, targetZone = 3) { 120 }
        assertEquals("expected one move by 21 s: $moves", 1, moves.size)
    }

    @Test fun `the move is sized from the walker's K towards the zone middle`() {
        // 140 is zone 2 on this ladder; zone 3 is 143..153, so the aim is
        // 148. (148 − 140) / 9.6 = 0.83, which is 0.8 on the board's 0.1.
        val moves = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 6.0, gain = owner) { 140 }
        assertEquals(1, moves.size)
        assertEquals(6.8, moves[0].kph, 0.001)
        // A walker whose heart answers half as much gets twice the move.
        val soft = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 6.0,
            gain = ZoneControl.Gain(4.8, ZoneControl.CAP_KPH)) { 144 }
        // 144 is inside zone 3 but under the 2 bpm inset: (148 − 144) / 4.8 = 0.83.
        assertEquals(6.8, soft[0].kph, 0.001)
    }

    @Test fun `a move is capped, and capped harder on the textbook prior`() {
        // 120 is far under zone 3: (148 − 120) / 9.6 = 2.9 km/h uncapped.
        val learned = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 6.0, gain = owner) { 120 }
        assertEquals(6.0 + ZoneControl.CAP_KPH, learned[0].kph, 0.001)
        val guest = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 6.0) { 120 }
        assertEquals(6.0 + ZoneControl.CAP_PRIOR_KPH, guest[0].kph, 0.001)
    }

    @Test fun `a move is at least one step of the board`() {
        // 152 is over the inset top (151) of zone 3 by a beat. With an
        // absurdly large K the sized move rounds to nothing; it is one step.
        val moves = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 6.0,
            gain = ZoneControl.Gain(100.0, 1.0)) { 152 }
        assertEquals(5.9, moves[0].kph, 0.001)
    }

    @Test fun `the pulse on a boundary is steered off it, inside the zone`() {
        // 143 is zone 3's floor — "in the zone" to the phase 3 loop, which
        // stopped there and hunted across the boundary for the rest of the
        // walk. Aiming at the middle means the 2 bpm inset moves it.
        val moves = walk(ZoneControl(), 30.0, targetZone = 3, gain = owner) { 143 }
        assertEquals(1, moves.size)
        assertTrue(moves[0].kph > 5.0)
    }

    @Test fun `no second move inside the minimum wait, even when levelled`() {
        // A pulse that never moves is as level as a pulse gets. One move at
        // the dwell, the next not until 100 s after it.
        val moves = walk(ZoneControl(), 130.0, targetZone = 3, gain = owner) { 150 - 30 }
        assertEquals("expected two moves: ${moves.map { it.at }}", 2, moves.size)
        assertEquals(20.0, moves[0].at, 0.3)
        assertEquals(120.0, moves[1].at, 0.3)
    }

    @Test fun `a pulse still climbing holds the next move until it levels or 180 s pass`() {
        // The first move at 20 s; then a pulse climbing 3 bpm every 30 s —
        // over the 2 bpm level-off test — but still far under the zone. The
        // second move waits the full three minutes.
        val moves = walk(ZoneControl(), 260.0, targetZone = 3, gain = owner) { t ->
            if (t < 20.0) 100 else 100 + ((t - 20.0) / 10.0).toInt()
        }
        assertEquals("expected two moves: ${moves.map { it.at }}", 2, moves.size)
        assertEquals(200.0, moves[1].at, 0.3)
    }

    @Test fun `a pulse that levels early is moved on at the minimum wait`() {
        // Climbs for 40 s after the first move, then flat: level by 100 s.
        val moves = walk(ZoneControl(), 200.0, targetZone = 3, gain = owner) { t ->
            if (t < 20.0) 110 else 110 + Math.min(8.0, (t - 20.0) / 5.0).toInt()
        }
        assertEquals(120.0, moves[1].at, 0.3)
    }

    @Test fun `down is the same rule as up - no larger, no quicker`() {
        // Mirror images either side of zone 3's aim of 148: 120 under it
        // and 176 over it, both 28 bpm off. Same sizes, same times.
        val up = walk(ZoneControl(), 230.0, targetZone = 3, startKph = 8.0, gain = owner) { 120 }
        val down = walk(ZoneControl(), 130.0, targetZone = 3, startKph = 8.0, gain = owner) { 176 }
        assertEquals(up.map { it.at }, down.map { it.at })
        for (i in up.indices) {
            assertEquals(up[i].kph - 8.0, 8.0 - down[i].kph, 0.001)
        }
    }

    @Test fun `a pulse that never answers stops the climb and says so`() {
        // The runaway case: target zone 3 with a reading stuck at 120 — a
        // strap on somebody else. The phase 3 loop climbed at up to 1.8 km/h
        // a minute for as long as this went on. Now: 1.5 km/h of climb, one
        // more capped move, then NO RESPONSE and nothing more for half an
        // hour. The figure is the one quoted in SAFETY.md.
        val c = ZoneControl()
        val moves = walk(c, 1800.0, targetZone = 3, startKph = 5.0, gain = owner) { 120 }
        val gained = moves.last().kph - 5.0
        assertTrue("gained ${"%.1f".format(gained)} km/h unanswered",
            gained <= ZoneControl.GUARD_CLIMB_KPH + ZoneControl.CAP_KPH + 1e-9)
        assertTrue("still climbing at ${moves.last().at} s", moves.last().at < 400.0)
        assertTrue("stopped without saying why", c.noResponse)
        for (i in 1 until moves.size) {
            assertTrue("moves closer than the minimum wait",
                moves[i].at - moves[i - 1].at >= ZoneControl.MIN_WAIT_MS / 1000.0 - 0.3)
        }
    }

    // --- the first move after a change by hand (28 Nov 2026) --------------------

    /** The owner's 28 Nov start: 4.8 → 9.7 km/h by hand at 10 s, the loop
     *  already on; the pulse climbs from 105 to 150 over 90 s, then holds. */
    private fun handStep(t: Double): Double? = if (t >= 10.0 && t < 10.2) 9.7 else null
    private fun answersHandStep(t: Double): Int = when {
        t < 10.0 -> 105
        t < 100.0 -> 105 + ((t - 10.0) / 2.0).toInt()
        else -> 150
    }

    @Test fun `the first move after a change by hand waits for the heart to answer it`() {
        val moves = walk(ZoneControl(), 200.0, targetZone = 4, startKph = 4.8, gain = owner,
            hand = ::handStep, bpm = ::answersHandStep)
        assertTrue("never moved: $moves", moves.isNotEmpty())
        // Not the 20 s dwell: at least the minimum wait after the change,
        // and not before the pulse has levelled off (about 145 s here).
        assertTrue("first move at ${moves[0].at} s, inside the wait after the hand change",
            moves[0].at >= 10.0 + ZoneControl.MIN_WAIT_MS / 1000.0)
        assertTrue("first move at ${moves[0].at} s, before the pulse levelled", moves[0].at >= 140.0)
        // Sized from the settled 150, not a reading half-way up the climb:
        // zone 4 here is 154..165, aim 159.5, (159.5 − 150) / 9.6 = 1.0.
        assertEquals(10.7, moves[0].kph, 0.001)
        assertTrue(moves[0].why, moves[0].why.contains("after a change by hand"))
    }

    @Test fun `a change by hand that never levels is moved on at 180 s`() {
        // Still climbing 1 bpm every 10 s after the change, far under the zone.
        val moves = walk(ZoneControl(), 220.0, targetZone = 4, startKph = 4.8, gain = owner,
            hand = ::handStep) { t -> if (t < 10.0) 105 else 105 + ((t - 10.0) / 10.0).toInt() }
        assertEquals(10.0 + ZoneControl.MAX_WAIT_MS / 1000.0, moves[0].at, 0.3)
    }

    @Test fun `the guard counts the rise from the settled pulse, not the walker's own step`() {
        // The pulse answers the walker's step and then nothing the loop
        // does. Measured from the first move's reading, the 45 bpm of the
        // walker's own step would satisfy the guard for ever. Measured from
        // the settled pulse, two moves without an answer stop the climb.
        val c = ZoneControl()
        val moves = walk(c, 900.0, targetZone = 4, startKph = 4.8, gain = owner,
            hand = ::handStep, bpm = ::answersHandStep)
        assertTrue("climbed without an answer and never said so: ${moves.map { it.kph }}", c.noResponse)
        assertEquals(2, moves.size)
        assertEquals(11.7, moves.last().kph, 0.001)
    }

    @Test fun `the loop's own move is not a change by hand`() {
        // Move at the dwell, then RESUME: the next first move is one dwell
        // after it, not the minimum wait after the loop's own move.
        val c = ZoneControl()
        var kph = 5.0
        var at = 0.0
        val moves = mutableListOf<Double>()
        while (at <= 60.0) {
            val now = Math.round(at * 1000.0)
            if (at >= 30.0 && at < 30.2) c.reset(now)
            c.noteSetpoint(now, kph)
            c.sample(now, 120)
            val d = c.decide(now, 120, floors, 3, kph, 0.8, 19.31, owner)
            if (d != null) { kph = d.kph; moves.add(at) }
            at += 0.2
        }
        assertEquals(listOf(20.0, 50.0).toString(), moves.map { Math.round(it) .toDouble() }.toString())
    }

    @Test fun `a move after the pulse sat in the band says so in the log`() {
        // Over the zone, one move down; the pulse drops into the band for
        // four minutes, then creeps back out. That move is not the 180 s
        // wait running out, and the log should not call it "not levelled".
        val moves = walk(ZoneControl(), 400.0, targetZone = 3, startKph = 8.0, gain = owner) { t ->
            when { t < 60.0 -> 158; t < 360.0 -> 148; else -> 155 }
        }
        assertEquals(2, moves.size)
        assertTrue(moves[1].why, moves[1].why.contains("back out of the band"))
    }

    @Test fun `a speed set on the treadmill's own keys is a hand on the belt`() {
        // The 28 Nov gate walk: 7.2 -> 6.6 on the console keys, quick keys
        // to 6.4 and 8.0, and a single press of 0.1.
        assertTrue(ZoneControl.isHandEcho(6.6, 7.2))
        assertTrue(ZoneControl.isHandEcho(8.0, 7.2))
        assertTrue(ZoneControl.isHandEcho(7.1, 7.2))
        assertTrue(ZoneControl.isHandEcho(7.3, 7.2))
        // The board's echo of a speed the loop asked for off its 0.1 grid —
        // a max auto speed of 4.5 mph is 7.242 km/h — is not a press.
        assertFalse(ZoneControl.isHandEcho(7.2, 7.242))
        assertFalse(ZoneControl.isHandEcho(8.9, 8.851))
        assertFalse(ZoneControl.isHandEcho(7.2, 7.2))
        // A stopped belt is the safety key or a pause, handled elsewhere.
        assertFalse(ZoneControl.isHandEcho(0.0, 7.2))
    }

    @Test fun `NO RESPONSE clears on reset and when the pulse catches up`() {
        val c = ZoneControl()
        walk(c, 600.0, targetZone = 3, startKph = 5.0, gain = owner) { 120 }
        assertTrue(c.noResponse)
        c.reset(600_000L)
        assertFalse("RESUME did not clear NO RESPONSE", c.noResponse)

        val d = ZoneControl()
        walk(d, 600.0, targetZone = 3, startKph = 5.0, gain = owner) { 120 }
        assertTrue(d.noResponse)
        // The pulse finally answers: 2 km/h of climb at K 9.6 expects 19 bpm,
        // 30 % of it is 6. Thirty seconds at 128 is enough.
        var at = 600_200L
        while (at <= 640_000L) {
            d.sample(at, 128)
            d.decide(at, 128, floors, 3, 7.0, 0.8, 19.31, owner)
            at += 200L
        }
        assertFalse("the pulse caught up and NO RESPONSE stuck", d.noResponse)
    }

    @Test fun `a pause does not clear NO RESPONSE`() {
        // Pausing for a drink and carrying on is not "try again": the strap
        // is still on somebody else. Only RESUME (reset) clears it.
        val c = ZoneControl()
        val moves = walk(c, 600.0, targetZone = 3, startKph = 5.0, gain = owner) { 120 }
        assertTrue(c.noResponse)
        c.rearm(600_000L)
        var at = 600_200L
        var moved = false
        while (at <= 1_200_000L) {
            c.sample(at, 120)
            if (c.decide(at, 120, floors, 3, moves.last().kph, 0.8, 19.31, owner) != null) moved = true
            at += 200L
        }
        assertFalse("a pause re-opened the climb", moved)
        assertTrue(c.noResponse)
    }

    @Test fun `the walker's max auto speed caps upward moves only`() {
        val c = ZoneControl()
        val up = walk(c, 300.0, targetZone = 3, startKph = 7.5, gain = owner, autoMax = 8.0) { 120 }
        assertEquals(8.0, up.last().kph, 0.001)
        assertTrue("at the walker's ceiling and not saying so", c.atLimit)
        // Running by hand above the ceiling and over the zone: cut as normal.
        val down = walk(ZoneControl(), 30.0, targetZone = 3, startKph = 10.0, gain = owner, autoMax = 8.0) { 160 }
        assertEquals(9.0, down[0].kph, 0.001)
        // Above the ceiling and under the zone: refuse, and leave it alone.
        val stay = ZoneControl()
        assertTrue(walk(stay, 60.0, targetZone = 3, startKph = 10.0, gain = owner, autoMax = 8.0) { 120 }.isEmpty())
        assertTrue(stay.atLimit)
    }

    @Test fun `zone 5 aims at the middle of floor to the walker's maximum`() {
        // Zone 5 is 166..178 here: aim 172. From 160 at K 10: +1.2, capped 1.0.
        // With no maximum given it takes zone 4's width (166..177, aim 171.5).
        val moves = walk(ZoneControl(), 30.0, targetZone = 5, startKph = 10.0,
            gain = ZoneControl.Gain(20.0, 1.0), topPulse = 178) { 160 }
        // (172 − 160) / 20 = 0.6
        assertEquals(10.6, moves[0].kph, 0.001)
    }

    // --- the levelled pulse --------------------------------------------------

    @Test fun `a one frame spike does not move the belt`() {
        val c = ZoneControl()
        // A walk sitting comfortably in zone 3 with a single 200 bpm frame in
        // it — an arm swing against the strap. The mean barely notices, and
        // the belt must not.
        val moves = walk(c, 300.0, targetZone = 3) { t -> if (Math.abs(t - 100.0) < 0.1) 200 else 148 }
        assertTrue("a single bad frame moved the belt: $moves", moves.isEmpty())
    }

    @Test fun `the mean ignores dropped frames rather than averaging them in`() {
        val c = ZoneControl()
        // Alternating 148 and 0 at 5 Hz. The mean of the valid half is 148;
        // a mean that counted the zeroes would read 74 and the loop would
        // conclude the walker had nearly stopped.
        var n = 0
        walk(c, 60.0, targetZone = 3) { _ -> n++; if (n % 2 == 0) 148 else 0 }
        assertEquals(148.0, c.levelPulse(60_000L), 0.001)
    }

    @Test fun `too few readings is not an average`() {
        val c = ZoneControl()
        c.sample(1000L, 150)
        c.sample(1200L, 150)
        assertEquals("two frames should not constitute a level", 0.0, c.levelPulse(1400L), 0.0)
    }

    @Test fun `readings age out of the window`() {
        val c = ZoneControl()
        var at = 0L
        while (at <= 30_000L) { c.sample(at, 100); at += 200L }
        assertEquals(100.0, c.levelPulse(30_000L), 0.001)
        // A minute later, with nothing since, the window is empty and there
        // is no level to act on.
        assertEquals(0.0, c.levelPulse(90_000L), 0.0)
    }

    // --- the override handshake -----------------------------------------------

    @Test fun `resume gives the walker a full dwell before anything moves`() {
        val c = ZoneControl()
        // Warm the window up, then hand the belt back at t=60s.
        walk(c, 60.0, targetZone = 3) { 120 }
        c.reset(60_000L)
        // Nineteen seconds of the same low pulse: the loop must sit on its
        // hands. Pressing RESUME should not be felt through the belt.
        var at = 60_200L
        var moved = false
        while (at < 79_000L) {
            c.sample(at, 120)
            if (c.decide(at, 120, floors, 3, 5.0, 0.8, 19.31) != null) moved = true
            at += 200L
        }
        assertFalse("RESUME moved the belt inside the first dwell", moved)
        // And then it does act, once the dwell has actually passed.
        c.sample(81_000L, 120)
        assertTrue(
            "still frozen a dwell after RESUME",
            c.decide(81_000L, 120, floors, 3, 5.0, 0.8, 19.31) != null,
        )
    }

    @Test fun `the first move after resume is sized only from readings after it`() {
        // A minute standing at 100 — a pause, a hand on the belt — then
        // RESUME and twenty seconds at 140. A 30 s mean reaching back past
        // the resume would read 127 and move 1.0; the readings since say 140,
        // and (148 − 140) / 9.6 is 0.8.
        val c = ZoneControl()
        val k = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)
        var at = 0L
        while (at <= 60_000L) { c.sample(at, 100); at += 200L }
        c.reset(60_000L)
        var moved: ZoneControl.Decision? = null
        while (at <= 81_000L && moved == null) {
            c.sample(at, 140)
            moved = c.decide(at, 140, floors, 3, 5.0, 0.8, 19.31, k)
            at += 200L
        }
        assertEquals(5.8, moved!!.kph, 0.001)
    }

    @Test fun `reset keeps the window, because the heart did not restart`() {
        val c = ZoneControl()
        walk(c, 60.0, targetZone = 3) { 148 }
        c.reset(60_000L)
        assertEquals("reset threw away readings that were still true", 148.0, c.levelPulse(60_000L), 0.001)
    }

    @Test fun `clear throws the window away, because a new walk is a new walker`() {
        val c = ZoneControl()
        walk(c, 60.0, targetZone = 3) { 148 }
        c.clear()
        assertEquals(0.0, c.levelPulse(60_000L), 0.0)
    }

    // --- the ladder it is handed ---------------------------------------------

    @Test fun `it follows whatever maximum settings holds, override or formula`() {
        // The same walk, the same pulse, two ladders: Tanaka's 178 and a
        // measured 175. The loop has no opinion about which is right — the
        // walker's settings are the answer and the belt follows them — but the
        // two ladders do put 144 bpm in different places, and the loop must act
        // on the one it was handed.
        val tanaka = HrZones.floors(43, 60)          // z3 starts at 143
        val measured = HrZones.floors(43, 60, 175)   // z3 starts at 141

        assertEquals(143, tanaka[3])
        assertEquals(141, measured[3])

        // 144 bpm, target zone 3. On Tanaka's ladder zone 3 is 143..153, and
        // 144 is inside the zone but under the 2 bpm inset, so the belt is
        // eased up towards the middle. On the measured ladder zone 3 is
        // 141..151 and 144 is well inside: nothing to do.
        val a = ZoneControl()
        var at = 0L
        while (at <= 30_000L) { a.sample(at, 144); at += 200L }
        assertTrue(
            "should have eased towards zone 3's middle on Tanaka's ladder",
            a.decide(30_000L, 144, tanaka, 3, 5.0, 0.8, 19.31) != null,
        )

        val b = ZoneControl()
        at = 0L
        while (at <= 30_000L) { b.sample(at, 144); at += 200L }
        assertNull(
            "well inside zone 3 on the measured ladder — nothing to do",
            b.decide(30_000L, 144, measured, 3, 5.0, 0.8, 19.31),
        )
    }

    @Test fun `a walker with no zones is never steered`() {
        val c = ZoneControl()
        // No age and no override: floors() returns empty and zoneOf returns
        // -1 for everything. The console does not invent a ladder and the belt
        // does not move.
        val none = HrZones.floors(0, 0)
        assertEquals(0, none.size)
        var at = 0L
        var moved = false
        while (at <= 120_000L) {
            c.sample(at, 140)
            if (c.decide(at, 140, none, 3, 5.0, 0.8, 19.31) != null) moved = true
            at += 200L
        }
        assertFalse("steered a walker who has no zones", moved)
    }

    // --- walking and running K (28 Nov 2026) -------------------------------

    @Test fun `a move is sized along both gains when it crosses the break`() {
        val g = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 5.0)
        // All walking, all running, and across 7 km/h both ways.
        assertEquals(1.0, g.kphFor(5.0, 9.6), 1e-9)
        assertEquals(1.0, g.kphFor(9.0, 5.0), 1e-9)
        assertEquals(-1.0, g.kphFor(9.0, -5.0), 1e-9)
        // 6.5 -> 7.0 is 4.8 bpm of walking; the other 5.2 is running: +1.04.
        assertEquals(0.5 + 5.2 / 5.0, g.kphFor(6.5, 10.0), 1e-9)
        // 7.5 -> 7.0 is 2.5 bpm of running; the other 7.1 is walking.
        assertEquals(-0.5 - 7.1 / 9.6, g.kphFor(7.5, -9.6), 1e-9)
        // One K is the old straight line, whichever side of the break.
        val one = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)
        assertEquals(10.0 / 9.6, one.kphFor(6.5, 10.0), 1e-9)
    }

    @Test fun `the running K is used only once two walks have taught it`() {
        val base = HrModel.Stored(k = 9.6, walks = 5, conf = 17.0)
        assertEquals(9.6, ZoneControl.gainFor(base).kRun, 1e-9)
        assertEquals(9.6, ZoneControl.gainFor(base.copy(kRun = 5.0, runWalks = 1)).kRun, 1e-9)
        assertEquals(5.0, ZoneControl.gainFor(base.copy(kRun = 5.0, runWalks = 2)).kRun, 1e-9)
        // Not before the walking K itself has earned the full cap.
        val young = base.copy(walks = 1, kRun = 5.0, runWalks = 2)
        assertEquals(ZoneControl.CAP_PRIOR_KPH, ZoneControl.gainFor(young).capKph, 1e-9)
        assertEquals(9.6, ZoneControl.gainFor(young).kRun, 1e-9)
    }

    @Test fun `a low running K does not loosen the no-answer guard`() {
        // The guard keeps the walking K: a reading stuck at 120 from a run
        // stops the climb exactly where it did with one K, however low the
        // running K was learned. The worst case in SAFETY.md depends on it.
        val one = walk(ZoneControl(), 1800.0, targetZone = 3, startKph = 8.0,
            gain = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)) { 120 }
        val split = walk(ZoneControl(), 1800.0, targetZone = 3, startKph = 8.0,
            gain = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = HrModel.K_MIN)) { 120 }
        val gained = split.last().kph - 8.0
        assertTrue("gained ${"%.1f".format(gained)} km/h unanswered",
            gained <= ZoneControl.GUARD_CLIMB_KPH + ZoneControl.CAP_KPH + 1e-9)
        assertEquals(one.last().kph, split.last().kph, 1e-9)
        assertTrue("the log names both gains: ${split[0].why}", split[0].why.contains("K 9.6/3.0"))
    }
}
