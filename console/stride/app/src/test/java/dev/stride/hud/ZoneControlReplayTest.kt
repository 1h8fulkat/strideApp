package dev.stride.hud

import org.junit.Test

/**
 * The owner's run of 28 November 2026 — the first walk on the level-off
 * controller — replayed on simulated hearts, so the real run can be set
 * against what the simulation predicts for the same profile.
 *
 * The profile, from logcat: 62 s at 4.8 km/h by hand, 9.7 by hand, zone 4
 * switched on 2 s later, zone 5 switched on at 1418 s, the program's
 * cool-down (4.0 km/h, loop held) at 1732 s. Owner floors 0/120/132/144/156/168,
 * max 180; stored K 9.6 from 2 walks.
 *
 * Prints only; it pins nothing. The real run's moves, for comparison:
 * 84 +1.0 (10.7), 220 +1.0 (11.7), 565 −0.4, 666 −0.4, 766 −0.4, 959 −0.4,
 * 1157 −0.4 (9.7) on zone 4; 1438 +1.0 (10.7), 1538 +0.7 (11.4),
 * 1718 −0.5 (10.9) on zone 5.
 */
class ZoneControlReplayTest {

    private val floors = HrZones.floors(43, 60, 180)

    private fun replay(name: String, heart: Heart, gain: ZoneControl.Gain, seeHand: Boolean = true) {
        println("  == $name, K ${gain.kPerKph} cap ${gain.capKph}${if (seeHand) "" else ", hand change unseen (as walked)"}")
        val c = ZoneControl()
        var kph = 4.8
        var target = 0
        var e = 0.0
        var nextPrint = 120.0
        var noResp = false
        while (e < 1910.0) {
            val now = Math.round(e * 1000.0)
            if (e >= 62.0 && e < 62.2) kph = 9.7
            if (e >= 64.0 && target == 0) { target = 4; c.reset(now) }
            if (e >= 1418.0 && target == 4) { target = 5; c.reset(now) }
            if (e >= 1732.0 && e < 1732.2) kph = 4.0
            if (seeHand || target > 0) c.noteSetpoint(now, kph)
            val pulse = heart.step(kph, 0.0)
            c.sample(now, pulse)
            if (target > 0 && e < 1732.0) {
                val d = c.decide(now, pulse, floors, target, kph, 0.8, 19.31, gain, 180, 0.0)
                if (c.noResponse && !noResp) println("  %5.0f NO RESPONSE".format(e))
                noResp = c.noResponse
                if (d != null && Math.abs(d.kph - kph) > 1e-6) {
                    println("  %5.0f -> %4.1f  %s".format(e, d.kph, d.why))
                    kph = d.kph
                }
            }
            if (e >= nextPrint) {
                println("        %5.0f  lv %5.1f  kph %4.1f".format(e, c.levelPulse(now), kph))
                nextPrint += 120.0
            }
            e += 0.2
        }
    }

    /**
     * One of the December zone 4 runs (custom, flat, max auto 12.1): 4.8 km/h
     * by hand, 9.7 by hand at [handSec], zone 4 on at [engageSec], the
     * program's cool-down at [coolSec]. The strap reports nothing before
     * [pulseFromSec], as on the day. Returns the loop's moves.
     */
    private fun replayRun(
        name: String, heart: OwnerHeart, gain: ZoneControl.Gain,
        handSec: Double, engageSec: Double, coolSec: Double, pulseFromSec: Double,
    ): List<Pair<Double, Double>> {
        println("  == $name, K ${gain.kPerKph}/${gain.kRun}")
        heart.dropouts.add(0.0..pulseFromSec)
        val c = ZoneControl()
        var kph = 4.8
        var on = false
        var e = 0.0
        var nextPrint = 120.0
        var noResp = false
        var limit = false
        val moves = ArrayList<Pair<Double, Double>>()
        val lv = ArrayDeque<Int>()
        var hiLevel = 0.0
        var inZoneAt = -1.0
        var lastSec = -1L
        while (e < coolSec) {
            val now = Math.round(e * 1000.0)
            if (e >= handSec && e < handSec + 0.2) kph = 9.7
            if (e >= engageSec && !on) { on = true; c.reset(now) }
            c.noteSetpoint(now, kph)
            val pulse = heart.step(kph, 0.0)
            c.sample(now, pulse)
            if (on) {
                val d = c.decide(now, pulse, floors, 4, kph, 0.8, 19.31, gain, 180, 12.1)
                if (c.noResponse && !noResp) println("  %5.0f NO RESPONSE".format(e))
                if (c.atLimit && !limit) println("  %5.0f AT LIMIT, level %d".format(e, c.level))
                noResp = c.noResponse; limit = c.atLimit
                if (d != null && Math.abs(d.kph - kph) > 1e-6) {
                    println("  %5.0f -> %4.1f  %s".format(e, d.kph, d.why))
                    kph = d.kph
                    moves.add(e to kph)
                }
                val s = Math.floor(e).toLong()
                if (s != lastSec) {
                    lastSec = s
                    if (pulse > 0) { lv.addLast(pulse); if (lv.size > 30) lv.removeFirst() }
                    if (lv.size >= 10 && e > engageSec + 30) {
                        val m = lv.average()
                        if (inZoneAt < 0 && m >= floors[4]) inZoneAt = e
                        hiLevel = Math.max(hiLevel, m)
                    }
                }
            }
            if (e >= nextPrint) {
                println("        %5.0f  lv %5.1f  kph %4.1f".format(e, c.levelPulse(now), kph))
                nextPrint += 120.0
            }
            e += 0.2
        }
        println("  in zone %.0f s after switch-on, highest 30 s level %.1f, end %.1f km/h".format(
            inZoneAt - engageSec, hiLevel, kph))
        return moves
    }

    /**
     * The three zone 4 runs of 30 Nov, 3 Dec and 4 Dec 2026, each on the joint
     * refit ([OwnerHeart.dec]) with that day's baseline and drift. The real
     * moves, from logcat (seconds from "workout chosen"):
     *
     * - 30 Nov (K 9.6): 174 +1.0, 344 +1.0, 445 +0.4 (12.1), AT LIMIT 557,
     *   946 −0.4, 1046 −0.5, 1146 −0.4, 1356 −0.4 (10.4); cool-down 1675.
     * - 3 Dec (K 9.6; strap from 257 s): 284 +1.0, 426 +1.0, 541 +0.4 (12.1),
     *   806 −0.4, 915 −0.4, 1016 −0.6, 1116 −0.5, 1457 −0.4 (9.8); cool 1742.
     * - 4 Dec (K 9.6/7.2): 197 +1.0, 339 +1.0, 439 +0.4 (12.1), 636 −0.5,
     *   736 −0.7, 836 −0.6, 1346 −0.5, 1574 −0.5 (9.3); cool 1778.
     */
    @Test fun `December zone 4 runs replayed`() {
        val k96 = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)
        replayRun("30 Nov as run", OwnerHeart.dec(53.9, 0.70), k96, 61.0, 105.0, 1675.0, 95.0)
        replayRun("3 Dec as run", OwnerHeart.dec(55.5, 0.83), k96, 61.0, 263.0, 1742.0, 257.0)
        replayRun("4 Dec as run", OwnerHeart.dec(60.0, 0.64), ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 7.2),
            65.0, 77.0, 1778.0, 17.0)
        // The same three with the running K stored now (7.6), the refit's
        // (8.1), and the old 28 Nov belief (5).
        for (kr in listOf(7.6, 8.1, 5.0)) {
            val g = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = kr)
            replayRun("30 Nov", OwnerHeart.dec(53.9, 0.70), g, 61.0, 105.0, 1675.0, 95.0)
            replayRun("3 Dec", OwnerHeart.dec(55.5, 0.83), g, 61.0, 263.0, 1742.0, 257.0)
            replayRun("4 Dec", OwnerHeart.dec(60.0, 0.64), g, 65.0, 77.0, 1778.0, 17.0)
        }
    }

    // Each line of the run starts with a two-space indent so the Gradle
    // output can be filtered for it.
    @Test fun `28 Nov run replayed`() {
        val stored = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH)
        replay("28 Nov refit", OwnerHeart.nov28(), stored, seeHand = false)
        replay("28 Nov refit", OwnerHeart.nov28(), stored)
        replay("OwnerHeart (25 Nov fit)", OwnerHeart(), stored)
        replay("OwnerHeart.fitrecGain", OwnerHeart.fitrecGain(), stored)
        // Refit to 28 Nov open-loop on the real speeds: 1.7 bpm rms.
        replay("28 Nov refit (c 72, kRun 5, θ 25)", OwnerHeart(c = 72.0, kRun = 5.0, theta = 25.0), stored)
        replay("28 Nov refit, K 10.0 (stored after merge)", OwnerHeart(c = 72.0, kRun = 5.0, theta = 25.0),
            ZoneControl.Gain(10.0, ZoneControl.CAP_KPH))
        replay("28 Nov refit, K 5 (running K)", OwnerHeart(c = 72.0, kRun = 5.0, theta = 25.0),
            ZoneControl.Gain(5.0, ZoneControl.CAP_KPH))
        replay("split K 9.6 / run 5", OwnerHeart.nov28(), ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 5.0))
        replay("split K 9.6 / run 3 (K_MIN)", OwnerHeart.nov28(), ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 3.0))
        replay("one K merged from runs, 7.2", OwnerHeart.nov28(), ZoneControl.Gain(7.2, ZoneControl.CAP_KPH))
        replay("28 Nov refit, cap 0.7", OwnerHeart(c = 72.0, kRun = 5.0, theta = 25.0),
            ZoneControl.Gain(9.6, 0.7))
    }
}
