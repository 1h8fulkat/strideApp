package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Zone loops closed around simulated hearts: the phase 3 loop
 * ([ZoneControlPhase3], the "before") against the level-off controller
 * ([ZoneControl], phase 2 of `claudeDesign/HR_PREDICTIVE_CONTROL.md`).
 *
 * `ZoneControlTest` pins the rules with scripted pulses, which cannot answer
 * the belt and so cannot show overshoot. These can. The acceptance criteria
 * are the plan's:
 * - the pulse never more than [OVER_BPM] past the zone's ceiling once it has
 *   been under it, nor more than [OVER_BPM] under the floor once it has been
 *   over it;
 * - no move ever commands more than [OVERSPEED_KPH] past the speed the zone's
 *   ceiling needs (or, downwards, under what its floor needs);
 * - at most 2 direction reversals in the 20 minutes after the first ten;
 * - no NO RESPONSE on a heart that is answering.
 * Time to zone is printed, not gated: waiting for the level-off is slower
 * from far away, and that is the trade the owner chose.
 */
class ZoneControlPlantTest {

    companion object {
        const val OVER_BPM = 4.0
        const val OVERSPEED_KPH = 0.5
        const val MIN_KPH = 0.8
        const val MAX_KPH = 19.31
    }

    /** The plan document's walker: floors 0/119/131/143/154/166, max 178. */
    private val planFloors = HrZones.floors(43, 60)
    private val planTop = HrZones.maxPulse(43, 0)

    /** The owner: 43, resting 60, measured max 180 — floors 0/120/132/144/156/168. */
    private val ownerFloors = HrZones.floors(43, 60, 180)
    private val ownerTop = 180

    /** The owner's stored model as on the console on 25 Nov 2026: K 9.6, 2 walks. */
    private val ownerGain = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)

    /** One loop under test, reduced to "given this, what speed?". */
    private interface Loop {
        fun step(nowMs: Long, pulse: Int, kph: Double): Double?
        val noResponse: Boolean get() = false
        val atLimit: Boolean
    }

    private class Old(val floors: IntArray, val target: Int) : Loop {
        val c = ZoneControlPhase3()
        override fun step(nowMs: Long, pulse: Int, kph: Double): Double? {
            c.sample(nowMs, pulse)
            return c.decide(nowMs, pulse, floors, target, kph, MIN_KPH, MAX_KPH)?.kph
        }
        override val atLimit get() = c.atLimit
    }

    private class New(
        val floors: IntArray, val target: Int, val gain: ZoneControl.Gain,
        val top: Int, val autoMax: Double = 0.0,
    ) : Loop {
        val c = ZoneControl()
        override fun step(nowMs: Long, pulse: Int, kph: Double): Double? {
            c.noteSetpoint(nowMs, kph)
            c.sample(nowMs, pulse)
            return c.decide(nowMs, pulse, floors, target, kph, MIN_KPH, MAX_KPH, gain, top, autoMax)?.kph
        }
        override val noResponse get() = c.noResponse
        override val atLimit get() = c.atLimit
    }

    class Metrics(
        val toZoneSec: Double,
        val overCeil: Double,
        val underFloor: Double,
        val overspeed: Double,
        val peakKph: Double,
        val minKph: Double,
        val moves: Int,
        val reversals: Int,
        val noResponse: Boolean,
        val atLimit: Boolean,
        val endKph: Double,
        val endHr: Double,
    ) {
        override fun toString() =
            "zone@%5s  over %4.1f  under %4.1f  overspd %+4.1f  kph %4.1f..%4.1f  moves %2d  rev %d%s  end %4.1f km/h %3.0f bpm"
                .format(
                    if (toZoneSec < 0) "never" else "%.0fs".format(toZoneSec),
                    overCeil, underFloor, overspeed, minKph, peakKph, moves, reversals,
                    (if (noResponse) " NORESP" else "") + (if (atLimit) " LIMIT" else ""),
                    endKph, endHr,
                )
    }

    /**
     * [handSec] seconds at [handKph] by hand, then the loop engaged for
     * [seconds] from the same speed. Metrics cover the engaged part only.
     */
    private fun run(
        heart: Heart, loop: Loop, floors: IntArray, top: Int, target: Int,
        handKph: Double, handSec: Double = 0.0, seconds: Double = 1800.0,
    ): Metrics {
        var kph = handKph
        var t = 0.0
        while (t < handSec) { heart.step(kph, 0.0); t += 0.2 }
        val floor = floors[target]
        val ceil = if (target < HrZones.TOP) floors[target + 1] - 1 else top
        var beenUnder = false
        var beenOver = false
        var over = 0.0
        var under = 0.0
        var overspeed = -99.0
        var peak = kph
        var low = kph
        var moves = 0
        var lastDir = 0
        var reversals = 0
        var toZone = -1.0
        var noResp = false
        var e = 0.0
        while (e < seconds) {
            val now = Math.round(e * 1000.0)
            val pulse = heart.step(kph, 0.0)
            val d = loop.step(now, pulse, kph)
            if (d != null && Math.abs(d - kph) > 1e-6) {
                val dir = if (d > kph) 1 else -1
                if (lastDir != 0 && dir != lastDir && e >= 600.0) reversals++
                lastDir = dir
                overspeed = Math.max(
                    overspeed,
                    if (dir > 0) d - heart.kphFor(ceil.toDouble()) else heart.kphFor(floor.toDouble()) - d,
                )
                kph = d
                moves++
            }
            val h = heart.truth
            if (h <= ceil) beenUnder = true
            if (h >= floor) beenOver = true
            if (beenUnder) over = Math.max(over, h - ceil)
            if (beenOver) under = Math.max(under, floor - h)
            if (toZone < 0 && h >= floor && h <= ceil) toZone = e
            if (loop.noResponse) noResp = true
            peak = Math.max(peak, kph)
            low = Math.min(low, kph)
            e += 0.2
        }
        return Metrics(toZone, over, under, if (moves == 0) 0.0 else overspeed, peak, low,
            moves, reversals, noResp, loop.atLimit, kph, heart.truth)
    }

    /** A scenario both loops are run on. */
    private class Scenario(
        val name: String,
        val heart: () -> Heart,
        val floors: IntArray,
        val top: Int,
        val target: Int,
        val handKph: Double,
        val handSec: Double,
        val gain: ZoneControl.Gain,
        /** Held to the pass criteria. False for the presets' corners kept
         *  only to be printed. */
        val gated: Boolean = true,
    )

    private fun scenarios(): List<Scenario> {
        val list = mutableListOf<Scenario>()
        // The owner, from the start of a walk: the 60 s warm-up at 4.8 by
        // hand, then the loop. The worst overshoot the owner reported.
        for (z in intArrayOf(2, 3, 4)) {
            list += Scenario("owner rest->z$z", { OwnerHeart() }, ownerFloors, ownerTop, z, 4.8, 60.0, ownerGain)
        }
        // The owner's failure: set mid-run while above the zone, with drift.
        // 25 min at 12 km/h by hand drifts into zone 4; then zone 3.
        list += Scenario("owner midrun z4->z3", { OwnerHeart() }, ownerFloors, ownerTop, 3, 12.0, 1500.0, ownerGain)
        // The 25 Nov run itself: 25 min at 9.7 (zone 3 by then), then zone 2.
        list += Scenario("owner midrun z3->z2", { OwnerHeart() }, ownerFloors, ownerTop, 2, 9.7, 1500.0, ownerGain)
        // Switched on inside the zone: 10 min at 9.7 is zone 2.
        list += Scenario("owner inside z2", { OwnerHeart() }, ownerFloors, ownerTop, 2, 9.7, 600.0, ownerGain)
        // The slower heart of walk 3, and the FitRec running gain.
        list += Scenario("walk3 midrun z4->z3", { OwnerHeart.walk3() }, ownerFloors, ownerTop, 3, 12.0, 1500.0, ownerGain)
        list += Scenario("walk3 rest->z3", { OwnerHeart.walk3() }, ownerFloors, ownerTop, 3, 4.8, 60.0, ownerGain)
        list += Scenario("fitrecK midrun z4->z3", { OwnerHeart.fitrecGain() }, ownerFloors, ownerTop, 3, 12.0, 1500.0, ownerGain)
        list += Scenario("fitrecK rest->z4", { OwnerHeart.fitrecGain() }, ownerFloors, ownerTop, 4, 4.8, 60.0, ownerGain)
        // The phase 1 presets, low in zone 1, with the K learned and capped
        // as for a confident walker.
        for ((name, mk) in presetMakers()) {
            val probe = mk()
            val learned = ZoneControl.Gain(probe.k, ZoneControl.CAP_KPH)
            for (z in intArrayOf(2, 3, 4)) {
                list += Scenario("$name z1->$z", mk, planFloors, planTop, z, probe.kphFor(planFloors[1] + 2.0), 0.0, learned)
            }
        }
        // A new walker or guest on the textbook prior (K 8, cap 0.5) whose
        // real K is 14: the moves are too big by 1.75x. The dangerous corner.
        for ((name, mk) in listOf("highGain" to { HrPlant.highGain() }, "slowHighGain" to { HrPlant.slowHighGain() })) {
            val probe = mk()
            for (z in intArrayOf(2, 3, 4)) {
                list += Scenario("$name prior z1->$z", mk, planFloors, planTop, z, probe.kphFor(planFloors[1] + 2.0), 0.0, ZoneControl.Gain.PRIOR)
            }
        }
        return list
    }

    private fun presetMakers(): List<Pair<String, () -> HrPlant>> = listOf(
        "nominal" to { HrPlant.nominal() }, "slow" to { HrPlant.slow() }, "fast" to { HrPlant.fast() },
        "lowGain" to { HrPlant.lowGain() }, "highGain" to { HrPlant.highGain() },
        "sluggish" to { HrPlant.sluggish() }, "slowHighGain" to { HrPlant.slowHighGain() },
    )

    private fun runOld(s: Scenario) =
        run(s.heart(), Old(s.floors, s.target), s.floors, s.top, s.target, s.handKph, s.handSec)

    private fun runNew(s: Scenario, autoMax: Double = 0.0) =
        run(s.heart(), New(s.floors, s.target, s.gain, s.top, autoMax), s.floors, s.top, s.target, s.handKph, s.handSec)

    // --- the owner heart is the 25 November run --------------------------------

    @Test fun `the owner heart reproduces the 25 November run`() {
        // The run's 30 s means at the points the fit used, against the
        // simulated heart driven through the same belt: 66 s at 4.8 from
        // the watch's first reading of 90, 1856 s at 9.7, 300 s at 4.8.
        val h = OwnerHeart(noiseSd = 0.0)
        h.startAt(90.0, 4.8)
        val profile = listOf(66.0 to 4.8, 1856.0 to 9.7, 300.0 to 4.8)
        val trace = mutableListOf<Pair<Double, Double>>()
        var t = 0.0
        for ((dur, kph) in profile) {
            var s = 0.0
            while (s < dur) { h.step(kph, 0.0); t += 0.2; s += 0.2; trace += t to h.truth }
        }
        fun mean(a: Double) = trace.filter { it.first >= a && it.first < a + 30 }.map { it.second }.average()
        val measured = listOf(
            150.0 to 126.6, 300.0 to 131.5, 600.0 to 138.1, 900.0 to 141.0, 1200.0 to 143.5,
            1500.0 to 146.3, 1860.0 to 148.5, 1982.0 to 127.0, 2012.0 to 124.0, 2072.0 to 120.4,
            2212.0 to 115.0,
        )
        var sq = 0.0
        for ((at, bpm) in measured) {
            val sim = mean(at)
            println("owner fit  t=%5.0f s  run %5.1f  sim %5.1f".format(at, bpm, sim))
            assertEquals("at $at s", bpm, sim, 3.0)
            sq += (sim - bpm) * (sim - bpm)
        }
        val rms = Math.sqrt(sq / measured.size)
        println("owner fit rms %.2f bpm".format(rms))
        assertTrue("fit drifted: rms $rms", rms < 1.5)
    }

    // --- before: the phase 3 loop ----------------------------------------------

    @Test fun `before - zone 1 to target 3 overshoots on a slow heart`() {
        val plant = HrPlant.sluggish()
        val need = plant.kphFor(planFloors[3].toDouble())
        val m = run(plant, Old(planFloors, 3), planFloors, planTop, 3, 3.5)
        println("before sluggish z1->3: $m")
        assertTrue("no overshoot of speed: $m", m.peakKph > need + 1.0)
        assertTrue("no overshoot of the ceiling: $m", m.overCeil > 0.0)
    }

    @Test fun `before - the textbook heart does not show the complaint`() {
        val m = run(HrPlant.nominal(), Old(planFloors, 3), planFloors, planTop, 3, 3.5)
        println("before nominal z1->3: $m")
        assertTrue("the textbook heart overshot after all: $m", m.overCeil <= 0.0)
    }

    @Test fun `before - on the owner heart, mid-run, the old loop cuts to walking`() {
        // The first half of the owner's complaint: from a run, zone 2 set
        // while in zone 3, the old loop stacks 0.2 km/h cuts every 20 s
        // down to walking pace inside six minutes.
        val m = run(OwnerHeart(), Old(ownerFloors, 2), ownerFloors, ownerTop, 2, 9.7, 1500.0)
        println("before owner midrun z3->z2: $m")
        assertTrue("old loop did not stack cuts: $m", m.moves >= 15 && m.minKph < 6.0)
    }

    // --- after: the level-off controller ---------------------------------------

    @Test fun `old against new, every scenario`() {
        // Printed for the commit message; the gated rows are then asserted.
        val failures = mutableListOf<String>()
        println("%-26s %-4s %s".format("scenario", "", ""))
        for (s in scenarios()) {
            val o = runOld(s)
            val n = runNew(s)
            println("%-26s old  %s".format(s.name, o))
            println("%-26s new  %s".format("", n))
            if (!s.gated) continue
            if (n.overCeil > OVER_BPM) failures += "${s.name}: ${"%.1f".format(n.overCeil)} bpm over the ceiling"
            if (n.underFloor > OVER_BPM) failures += "${s.name}: ${"%.1f".format(n.underFloor)} bpm under the floor"
            if (n.overspeed > OVERSPEED_KPH) failures += "${s.name}: commanded ${"%.1f".format(n.overspeed)} km/h past need"
            if (n.reversals > 2) failures += "${s.name}: ${n.reversals} reversals"
            if (n.noResponse) failures += "${s.name}: NO RESPONSE on an answering heart"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `owner mid-run - no cut past the zone, no ramp back`() {
        // The walk gate's own words, on the measured heart: zone 3 set from
        // zone 4 mid-run. Over half an hour the pace that holds zone 3 really
        // does fall — the heart drifts 0.6 bpm a minute — so the belt ends
        // slower. What must not happen is a cut past what the zone's floor
        // needs at the time, the pulse falling out under the zone, and the
        // loop turning round to climb back.
        val n = run(OwnerHeart(), New(ownerFloors, 3, ownerGain, ownerTop), ownerFloors, ownerTop, 3, 12.0, 1500.0)
        val o = run(OwnerHeart(), Old(ownerFloors, 3), ownerFloors, ownerTop, 3, 12.0, 1500.0)
        println("owner midrun z4->z3  old: $o")
        println("owner midrun z4->z3  new: $n")
        assertTrue("cut past what the zone needs: $n", n.overspeed <= OVERSPEED_KPH)
        assertTrue("fell out under the zone: $n", n.underFloor <= OVER_BPM)
        assertEquals("turned round: $n", 0, n.reversals)
        assertTrue("no fewer moves than the old loop: $n vs $o", n.moves * 2 <= o.moves)
    }

    /** The 28 Nov run's start on its refitted heart: 62 s at 4.8, 9.7 by
     *  hand, zone 4 two seconds later, 22 min. [seeHand] false is the loop
     *  as walked, which never heard about the walker's step. */
    private fun nov28Start(seeHand: Boolean): Triple<Metrics, Double, Double> {
        val heart = OwnerHeart.nov28()
        val c = ZoneControl()
        val floor = ownerFloors[4]
        val ceil = ownerFloors[5] - 1
        var kph = 4.8
        var e = 0.0
        var firstAt = -1.0
        var firstKph = 0.0
        var over = 0.0
        var beenUnder = false
        var overspeed = -99.0
        var peak = kph
        var moves = 0
        var noResp = false
        var toZone = -1.0
        while (e < 1400.0) {
            val now = Math.round(e * 1000.0)
            if (e >= 62.0 && e < 62.2) kph = 9.7
            if (seeHand || e >= 64.0) c.noteSetpoint(now, kph)
            val pulse = heart.step(kph, 0.0)
            c.sample(now, pulse)
            if (e >= 64.0 && e < 64.2) c.reset(now)
            if (e >= 64.0) {
                val d = c.decide(now, pulse, ownerFloors, 4, kph, MIN_KPH, MAX_KPH, ownerGain, ownerTop)
                if (d != null && Math.abs(d.kph - kph) > 1e-6) {
                    if (d.kph > kph) overspeed = Math.max(overspeed, d.kph - heart.kphFor(ceil.toDouble()))
                    if (firstAt < 0) { firstAt = e; firstKph = d.kph }
                    kph = d.kph
                    moves++
                }
                if (c.noResponse) noResp = true
                val h = heart.truth
                if (h <= ceil) beenUnder = true
                if (beenUnder) over = Math.max(over, h - ceil)
                if (toZone < 0 && h >= floor) toZone = e - 64.0
                peak = Math.max(peak, kph)
            }
            e += 0.2
        }
        val m = Metrics(toZone, over, 0.0, overspeed, peak, 9.7, moves, 0, noResp, c.atLimit, kph, heart.truth)
        return Triple(m, firstAt, firstKph)
    }

    @Test fun `28 Nov start - the first move waits for the walker's own step`() {
        val (was, wasAt, wasKph) = nov28Start(seeHand = false)
        val (now, nowAt, nowKph) = nov28Start(seeHand = true)
        println("28 Nov start, as walked:  first move %4.0f s -> %4.1f  %s".format(wasAt, wasKph, was))
        println("28 Nov start, hand seen:  first move %4.0f s -> %4.1f  %s".format(nowAt, nowKph, now))
        assertEquals("the walked loop's first move was the 20 s dwell", 84.0, wasAt, 0.5)
        assertTrue("first move inside the wait after the hand change: $nowAt",
            nowAt >= 62.0 + ZoneControl.MIN_WAIT_MS / 1000.0)
        assertTrue("over the ceiling: $now", now.overCeil <= OVER_BPM)
        assertTrue("past need: $now", now.overspeed <= OVERSPEED_KPH)
        assertFalse("NO RESPONSE on an answering heart", now.noResponse)
    }

    @Test fun `a stored K pulled down by running walks still holds walking zones`() {
        // Merging the time-averaged K, the 28 Nov run would have taken the
        // owner's stored K from 9.6 to about 7.2 — right for running (5–6),
        // too small for walking (9.5), so walking moves come out about a
        // third too big. The cap is what bounds that; check it does, on the
        // walking-effort scenarios and on a preset with K a quarter low.
        val low = ZoneControl.Gain(7.2, ZoneControl.CAP_KPH)
        val cases = listOf(
            Scenario("owner rest->z2, K 7.2", { OwnerHeart() }, ownerFloors, ownerTop, 2, 4.8, 60.0, low),
            Scenario("owner rest->z3, K 7.2", { OwnerHeart() }, ownerFloors, ownerTop, 3, 4.8, 60.0, low),
            Scenario("owner inside z2, K 7.2", { OwnerHeart() }, ownerFloors, ownerTop, 2, 9.7, 600.0, low),
            Scenario("owner midrun z3->z2, K 7.2", { OwnerHeart() }, ownerFloors, ownerTop, 2, 9.7, 1500.0, low),
            Scenario("nov28 rest->z2, K 7.2", { OwnerHeart.nov28() }, ownerFloors, ownerTop, 2, 4.8, 60.0, low),
            Scenario("nominal z1->3, K 6", { HrPlant.nominal() }, planFloors, planTop, 3,
                HrPlant.nominal().kphFor(planFloors[1] + 2.0), 0.0, ZoneControl.Gain(6.0, ZoneControl.CAP_KPH)),
            Scenario("highGain z1->3, K 10.5", { HrPlant.highGain() }, planFloors, planTop, 3,
                HrPlant.highGain().kphFor(planFloors[1] + 2.0), 0.0, ZoneControl.Gain(10.5, ZoneControl.CAP_KPH)),
        )
        val failures = mutableListOf<String>()
        for (sc in cases) {
            val n = runNew(sc)
            println("%-28s %s".format(sc.name, n))
            if (n.overCeil > OVER_BPM) failures += "${sc.name}: ${"%.1f".format(n.overCeil)} bpm over the ceiling"
            if (n.underFloor > OVER_BPM) failures += "${sc.name}: ${"%.1f".format(n.underFloor)} bpm under the floor"
            if (n.overspeed > OVERSPEED_KPH) failures += "${sc.name}: ${"%.1f".format(n.overspeed)} km/h past need"
            if (n.reversals > 2) failures += "${sc.name}: ${n.reversals} reversals"
            if (n.noResponse) failures += "${sc.name}: NO RESPONSE"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `the walker's max auto speed is respected and shown`() {
        // Zone 4 from rest on the owner's heart needs far more than his
        // running pace. With a ceiling of 11 km/h the loop stops there, says
        // AT LIMIT, and never commands past it.
        val loop = New(ownerFloors, 4, ownerGain, ownerTop, autoMax = 11.0)
        val m = run(OwnerHeart(), loop, ownerFloors, ownerTop, 4, 4.8, 60.0)
        println("after owner rest->z4, max auto 11: $m")
        assertTrue("passed the walker's ceiling: $m", m.peakKph <= 11.0 + 1e-9)
        assertTrue("at the ceiling and not saying so", loop.atLimit)
    }

    @Test fun `a walker already above max auto speed is not slowed by it`() {
        // Running by hand at 12 with a ceiling of 10, zone 4 asked for and
        // the pulse under it: the loop refuses to climb, and does not cut.
        val loop = New(ownerFloors, 4, ownerGain, ownerTop, autoMax = 10.0)
        val m = run(OwnerHeart(), loop, ownerFloors, ownerTop, 4, 12.0, 300.0, seconds = 600.0)
        assertEquals("touched a belt above the ceiling: $m", 0, m.moves)
        assertTrue(loop.atLimit)
        assertFalse(loop.noResponse)
    }

    // --- walking and running K apart (28 Nov 2026) ---------------------------
    /**
     * Four owner hearts, six cases each, four gains: the stored 9.6 alone; 7.2,
     * where merging runs into one K was taking it; 9.6 walking / 5 running;
     * and a running K learned wrong-low, at its bound. The cap is what makes
     * the last one safe; the split's gain is fewer, larger moves at running
     * effort (mid-run zone 4 -> 3 on the 25 Nov heart: 67 s and 8 moves
     * against 153 s and 13).
     */
    @Test fun `walking and running K apart hold every owner zone`() {
        val gains = listOf(
            "K 9.6 (today)" to ZoneControl.Gain(9.6, ZoneControl.CAP_KPH),
            "K 7.2 (today's merge after runs)" to ZoneControl.Gain(7.2, ZoneControl.CAP_KPH),
            "K 9.6 / run 5 (split)" to ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 5.0),
            "K 9.6 / run 3 (split, K_MIN)" to ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 3.0),
        )
        val hearts = listOf<Pair<String, () -> Heart>>(
            "nov28 (run K 5)" to { OwnerHeart.nov28() },
            "25Nov (run K 3)" to { OwnerHeart() },
            "nov28 run K 7" to { OwnerHeart(c = 72.0, kRun = 7.0, theta = 25.0) },
            "walk3 slow" to { OwnerHeart.walk3() },
        )
        val cases = listOf(
            Triple("rest->z2", 2, 4.8 to 60.0), Triple("rest->z3", 3, 4.8 to 60.0),
            Triple("rest->z4", 4, 4.8 to 60.0), Triple("midrun z4->z3", 3, 12.0 to 1500.0),
            Triple("midrun z3->z2", 2, 9.7 to 1500.0), Triple("inside z2", 2, 9.7 to 600.0),
        )
        val failures = mutableListOf<String>()
        for ((hn, hm) in hearts) for ((cn, z, hand) in cases) for ((gn, g) in gains) {
            val n = run(hm(), New(ownerFloors, z, g, ownerTop), ownerFloors, ownerTop, z, hand.first, hand.second)
            println("  %-16s %-14s %-32s %s".format(hn, cn, gn, n))
            if (n.overCeil > OVER_BPM || n.underFloor > OVER_BPM || n.overspeed > OVERSPEED_KPH || n.reversals > 2 || n.noResponse)
                failures += "$hn $cn $gn: $n"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
