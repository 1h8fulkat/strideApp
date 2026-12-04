package dev.stride.hud

import org.junit.Test

/**
 * Zone 4 on a route with hills, simulated: the question phase 4 of
 * `heart-rate-zones` has to answer before zone targeting is offered on route
 * runs. Nobody has walked it. Prints only; it pins nothing.
 *
 * Two things are new on a route, and the deployed loop knows about neither:
 * - **A grade change is not a change by hand.** The deck moves under the
 *   walker every segment, the heart answers it like a change of speed, and
 *   the loop sees only a pulse leaving the band.
 * - **Segments are shorter than the loop's wait at running pace.** Every
 *   segment of the console's three routes is 150 m or more, so about 108 s
 *   at 5 km/h but 49 s at 11 km/h, against the loop's 100 s minimum between
 *   moves. A move made on one hill lands on the next.
 *
 * The profile copies the owner's flat zone 4 runs of 30 Nov – 4 Dec 2026:
 * 60 s at 4.8 km/h, 9.7 by hand, zone 4 on at 77 s, max auto speed 12.1. The
 * deck is flat for the 60 s warm-up, then follows the route by distance,
 * moving at about 0.67 % a second as the console's 1 % nags do. The heart is
 * the joint refit of the December runs ([OwnerHeart.dec]) with its incline
 * gain swept, because the owner's Kg has never been measured (the stored 3.0
 * is the textbook prior).
 *
 * Three ways to handle the hills, all built from [ZoneControl]'s public calls
 * so that nothing here changes what the console runs:
 * - **as built** — the grade is invisible to the loop.
 * - **flat-equivalent** — the loop is fed the pulse minus the stored Kg's
 *   share of it (the grade through a lag like the heart's), so it steers the
 *   effort a flat road would need and lets the hills ride on top.
 * - **feed-forward** — on each change of grade the belt is moved at once by
 *   −Kg × Δgrade ÷ K (stored gains), so effort stays level, and the loop is
 *   fed the flat-equivalent pulse as above.
 */
class ZoneRouteSimTest {

    private val floors = HrZones.floors(43, 60, 180)
    private val ceil = floors[5] - 1
    private val floor4 = floors[4]

    /** The console's routes, from routes.json in the 28 Nov backup:
     *  (end metre, grade %) per segment. */
    private val routes = listOf(
        "Adams 5k" to doubleArrayOf(150.0, 2.0, 450.0, -0.5, 600.0, -2.0, 750.0, -2.5, 900.0, -1.0, 1200.0, 0.0, 1350.0, 1.5, 1500.0, 0.5, 1650.0, -2.0, 1800.0, 1.5, 1950.0, -1.5, 2100.0, 2.0, 2250.0, -1.0, 2400.0, 2.0, 2550.0, -2.0, 2700.0, 0.5, 2850.0, 3.0, 3000.0, 2.0, 3150.0, -1.5, 3300.0, -2.0, 3450.0, 0.0, 3600.0, 3.0, 3900.0, -3.0, 4050.0, 1.0, 4200.0, 0.5, 4350.0, -0.5, 4500.0, -1.0, 4650.0, 0.5, 4800.0, 0.0, 5021.4, 2.0),
        "Montour Trail 5k" to doubleArrayOf(150.0, 1.5, 300.0, -0.5, 450.0, 1.5, 1200.0, 0.5, 1500.0, 1.0, 1650.0, 1.5, 1800.0, -0.5, 1950.0, 0.5, 2100.0, 3.0, 2850.0, 0.0, 3000.0, 0.5, 3150.0, 0.0, 3300.0, 1.5, 3450.0, 1.0, 3600.0, 0.0, 3750.0, 1.0, 3900.0, 2.0, 4050.0, 0.5, 4200.0, -0.5, 4350.0, 2.0, 4500.0, 0.5, 4650.0, 0.0, 4800.0, 1.0, 4997.9, 1.5),
        "Adams Big Loop 3x" to doubleArrayOf(150.0, -2.5, 300.0, 6.5, 450.0, 5.5, 900.0, -3.0, 1050.0, -1.0, 1200.0, 1.5, 1350.0, 2.5, 1500.0, 6.0, 1650.0, 7.0, 2100.0, -3.0, 2250.0, -0.5, 2400.0, 0.5, 2550.0, 2.5, 2700.0, 5.5, 2850.0, 7.0, 3000.0, -1.5, 3300.0, -3.0, 3450.0, -0.5, 3600.0, 0.0, 3750.0, 2.5, 3900.0, 4.5, 4050.0, 7.0, 4200.0, 2.0, 4500.0, -3.0, 4650.0, -1.5, 4800.0, -1.0, 5016.2, 2.5),
    )

    private fun gradeAt(route: DoubleArray, m: Double): Double {
        var i = 0
        while (i < route.size - 2 && m >= route[i]) i += 2
        return route[i + 1]
    }

    enum class Mode { AS_BUILT, FLAT_EQUIVALENT, FEED_FORWARD, ACSM_UP, ACSM_BOTH, PREDICTIVE, PREDICTIVE_MID, PREDICTIVE_GUARD, NOW, NOW_GUARD, PACE_SCALED }

    class Result(
        val toZone: Double, val inBand: Double, val overSec: Int, val maxRead: Int,
        val maxLevel: Double, val minLevel: Double, val loopMoves: Int, val ffMoves: Int,
        val lo: Double, val hi: Double, val endKph: Double, val secs: Double,
        val noResp: Boolean, val limit: Boolean, val overMax: Int = 0, val reversals: Int = 0,
    ) {
        override fun toString() =
            "zone@%4.0fs  in-zone %3.0f%%  >167 %4ds  max read %3d lvl %5.1f..%5.1f  moves %2d+%2d ff  kph %4.1f..%4.1f end %4.1f  %4.0fs%s"
                .format(toZone, inBand * 100, overSec, maxRead, minLevel, maxLevel, loopMoves, ffMoves,
                    lo, hi, endKph, secs, (if (noResp) " NORESP" else "") + (if (limit) " LIMIT" else ""))
    }

    fun ride(
        route: DoubleArray?, heart: OwnerHeart, gain: ZoneControl.Gain, mode: Mode,
        storedKg: Double = HrModel.PRIOR_KG, trace: Boolean = false,
        tauP: Double = 60.0, thetaP: Int = 15, windowP: Int = 180,
        capBpm: Double = 177.0,
        hillWaitMs: Long = ZoneControl.MIN_WAIT_MS, hillSkipsPlateau: Boolean = false,
        ffLimit: Double = -2.0,
        kgPerKphStored: Double = 0.0, floorKph: Double = 0.0,
    ): Result {
        // The deployed controller, copied so its wait can be varied on hills;
        // with the defaults it is identical to ZoneControl.
        val c = ZoneControlHillProto()
        c.hillWaitMs = hillWaitMs
        c.hillSkipsPlateau = hillSkipsPlateau
        val end = route?.get(route.size - 2) ?: 5000.0
        var kph = 4.8
        var deck = 0.0
        var dist = 0.0
        var target = 0
        var e = 0.0
        // The model's idea of the hill's share of the pulse: the grade
        // through the stored dead time and a 30 s lag.
        val lagQ = ArrayDeque<Double>(); repeat(75) { lagQ.addLast(0.0) }
        var hillBpm = 0.0
        var lastGoal = 0.0
        val levels = ArrayList<Double>()
        var toZone = -1.0
        var lastDir = 0; var reversals = 0
        var overSec = 0; var overMax = 0; var maxRead = 0; var loopMoves = 0; var ffMoves = 0
        var lo = 99.0; var hi = 0.0; var noResp = false; var limit = false
        var lastOverSec = -1L
        // Feed-forward: the loop steers [kph] as if the road were flat, and
        // the belt runs at that plus an offset for the grade being walked,
        // −Kg × grade ÷ K from the stored gains, held to the board step,
        // limited to −2.0…+1.0 km/h and to the max auto speed. The offset
        // follows the grade, not the change of it, so a long climb and the
        // descent after it cancel rather than ratchet.
        var belt = kph
        // PREDICTIVE: the belt holds still on the hills. The loop is fed the
        // pulse shifted by where the hills ahead will take it: stored Kg ×
        // (the grade the heart will be answering, averaged over the next
        // [windowP] s of this route at this speed − the grade it is answering
        // now). "Answering" is the deck through [thetaP] s of dead time and a
        // [tauP] s lag. So the loop's level, its hold band and its move size
        // all see the coming stretch of road, not the hill just walked.
        val deckHist = ArrayDeque<Double>(); repeat(thetaP) { deckHist.addLast(0.0) }
        var gNow = 0.0
        var shift = 0.0
        var lastPredSec = -1L
        // PREDICTIVE_GUARD: as PREDICTIVE, plus one exception to the steady
        // belt. When the pulse predicted over the next [windowP] s at this
        // speed (the raw 30 s level + Kg × the coming rise in grade response)
        // passes [capBpm], the loop moves down at once, without its usual
        // wait: just enough by the running K, at most its 1.0 km/h cap, and
        // no more than once a minute. That counts as a move: the loop's wait
        // restarts, and the speed comes back only through its own predictive
        // moves, when the road ahead allows it.
        val rawQ = ArrayDeque<Int>()
        var lastUrgent = -1e9
        var urgentMoves = 0
        while (dist < end && e < 2700.0) {
            val now = Math.round(e * 1000.0)
            if (e >= 61.0 && e < 61.2) kph = 9.7
            if (e >= 77.0 && target == 0) { target = 4; c.reset(now) }
            val goal = if (route != null && e >= 60.0) gradeAt(route, dist) else 0.0
            if (mode == Mode.PACE_SCALED && target > 0) {
                // Pace with the grade, the hill's cost scaling with speed:
                // the speed v on grade g that costs what the flat speed does,
                // K (v − flat) + kgs v g = 0, so v = K flat / (K + kgs g).
                // Never below [floorKph] (a run stays a run), at most +1.0 on
                // a descent, never above the max auto speed.
                val k = gain.kRun
                val v = k * kph / Math.max(k + kgPerKphStored * goal, 1.0)
                val q = Math.round(v / ZoneControl.STEP_KPH) * ZoneControl.STEP_KPH
                val next = Math.min(Math.max(q.coerceAtMost(kph + 1.0), Math.min(floorKph, kph)), Math.max(kph, 12.1))
                if (Math.abs(next - belt) > 1e-6 && goal != lastGoal) ffMoves++
                belt = next
            } else if ((mode == Mode.FEED_FORWARD || mode == Mode.ACSM_UP || mode == Mode.ACSM_BOTH) && target > 0) {
                // ACSM: running costs 0.2 S + 0.9 S G (S in m/min, G a
                // fraction), so the same effort on a grade is S / (1 + 4.5 G).
                // Not valid downhill: ACSM_UP holds the flat speed on a
                // descent, ACSM_BOTH applies the same formula to it.
                val raw = when (mode) {
                    Mode.FEED_FORWARD -> -storedKg * goal / gain.kRun
                    Mode.ACSM_UP -> if (goal > 0) kph / (1.0 + 4.5 * goal / 100.0) - kph else 0.0
                    else -> kph / (1.0 + 4.5 * goal / 100.0) - kph
                }
                val lim = if (mode == Mode.FEED_FORWARD) ffLimit else -3.0
                val off = (Math.round(raw / ZoneControl.STEP_KPH) * ZoneControl.STEP_KPH).coerceIn(lim, 1.0)
                val next = Math.min(kph + off, Math.max(kph, 12.1))
                if (Math.abs(next - belt) > 1e-6 && goal != lastGoal) ffMoves++
                belt = next
            } else belt = kph
            lastGoal = goal
            deck += (goal - deck).coerceIn(-0.134, 0.134)
            c.noteSetpoint(now, kph)
            val pulse = heart.step(belt, deck)
            lagQ.addLast(deck)
            hillBpm += (storedKg * lagQ.removeFirst() - hillBpm) * (1.0 - Math.exp(-0.2 / 30.0))
            if (mode == Mode.PREDICTIVE || mode == Mode.PREDICTIVE_MID || mode == Mode.PREDICTIVE_GUARD || mode == Mode.NOW || mode == Mode.NOW_GUARD) {
                val sec = Math.floor(e).toLong()
                if (sec != lastPredSec) {
                    lastPredSec = sec
                    deckHist.addLast(deck)
                    val g = deckHist.removeFirst()
                    gNow += (g - gNow) * (1.0 - Math.exp(-1.0 / tauP))
                    var gp = gNow
                    var sum = 0.0
                    var gMax = -99.0; var gMin = 99.0
                    val hist = deckHist.toList()
                    for (t in 1..windowP) {
                        val u = if (t <= hist.size) hist[t - 1]
                                else if (route != null && e >= 60.0) gradeAt(route, dist + belt / 3.6 * (t - hist.size)) else 0.0
                        gp += (u - gp) * (1.0 - Math.exp(-1.0 / tauP))
                        sum += gp
                        gMax = Math.max(gMax, gp); gMin = Math.min(gMin, gp)
                    }
                    // MID centres the predicted swing in the band rather than
                    // its average: the peak and the trough equally far out.
                    shift = storedKg * ((if (mode == Mode.PREDICTIVE_MID) (gMax + gMin) / 2.0 else sum / windowP) - gNow)
                    // NOW: no look ahead along the route. Only the grade on
                    // the deck at this moment: the part of this hill's effect
                    // the pulse has yet to show. The owner's rule (4 Dec 2026):
                    // react to the hill being climbed, never pre-empt the next.
                    if (mode == Mode.NOW || mode == Mode.NOW_GUARD) shift = storedKg * (deck - gNow)
                    // On a hill while a bpm or more of its effect is still to come.
                    c.onHill = (mode == Mode.NOW) && Math.abs(storedKg * (deck - gNow)) >= 1.0
                    if (pulse > 0) { rawQ.addLast(pulse); if (rawQ.size > 30) rawQ.removeFirst() }
                    if ((mode == Mode.PREDICTIVE_GUARD || mode == Mode.NOW_GUARD) && target > 0 && rawQ.size >= 10 && e - lastUrgent >= 60.0) {
                        val peak = rawQ.average() + storedKg * (if (mode == Mode.NOW_GUARD) deck - gNow else gMax - gNow)
                        if (peak > capBpm) {
                            val dv = Math.ceil((peak - capBpm) / gain.kRun / ZoneControl.STEP_KPH)
                                .coerceIn(1.0, 10.0) * ZoneControl.STEP_KPH
                            kph = Math.max(kph - dv, 0.8)
                            // NOW_GUARD leaves the loop's state alone: an
                            // extra downward move, not a restart. (A restart
                            // made the loop wait out a "change by hand" after
                            // every guard move and sit high in the zone.)
                            if (mode != Mode.NOW_GUARD) c.reset(now)
                            lastUrgent = e; urgentMoves++
                            if (trace) println("  %5.0f %5.0fm %4.1f%% -> %4.1f  climb guard, predicted peak %.0f".format(e, dist, deck, kph, peak))
                        }
                    }
                }
            }
            val seen = if (pulse <= 0) pulse else when (mode) {
                Mode.FLAT_EQUIVALENT -> Math.round(pulse - hillBpm).toInt()
                Mode.PREDICTIVE, Mode.PREDICTIVE_MID, Mode.PREDICTIVE_GUARD, Mode.NOW, Mode.NOW_GUARD -> Math.round(pulse + shift).toInt()
                else -> pulse
            }
            c.sample(now, seen)
            if (target > 0) {
                val d = c.decide(now, seen, floors, 4, kph, 0.8, 19.31, gain, 180, 12.1)
                if (c.noResponse) noResp = true
                if (c.atLimit) limit = true
                if (d != null && Math.abs(d.kph - kph) > 1e-6) {
                    if (trace) println("  %5.0f %5.0fm %4.1f%% -> %4.1f  %s".format(e, dist, deck, d.kph, d.why))
                    val dir = if (d.kph > kph) 1 else -1
                    if (lastDir != 0 && dir != lastDir) reversals++
                    lastDir = dir
                    kph = d.kph; loopMoves++
                }
                val s = Math.floor(e).toLong()
                if (s != lastOverSec) {
                    lastOverSec = s
                    if (pulse > ceil) overSec++
                    if (pulse > 180) overMax++
                    maxRead = Math.max(maxRead, pulse)
                    // The real pulse's 30 s level, which is what the walker
                    // and the zone ribbon see, whatever the loop was fed.
                    val lv = realLevel.add(pulse)
                    if (lv > 0) {
                        if (toZone < 0 && lv >= floor4) toZone = e - 77.0
                        if (toZone >= 0) levels.add(lv)
                    }
                    lo = Math.min(lo, belt); hi = Math.max(hi, belt)
                }
            }
            if (e >= 60.0) dist += belt / 3.6 * 0.2
            e += 0.2
        }
        realLevel.clear()
        val inBand = if (levels.isEmpty()) 0.0
                     else levels.count { it >= floor4 && it <= ceil }.toDouble() / levels.size
        return Result(toZone, inBand, overSec, maxRead,
            levels.maxOrNull() ?: 0.0, levels.minOrNull() ?: 0.0,
            loopMoves, ffMoves + urgentMoves, lo, hi, belt, e, noResp, limit, overMax, reversals)
    }

    /** A 30 s mean of the real pulse, one reading a second. */
    private val realLevel = object {
        val q = ArrayDeque<Int>()
        fun add(p: Int): Double {
            q.addLast(p); if (q.size > 30) q.removeFirst()
            val v = q.filter { it > 0 }
            return if (v.size < 10) 0.0 else v.average()
        }
        fun clear() = q.clear()
    }

    private val deployed = ZoneControl.Gain(9.6, ZoneControl.CAP_KPH, kRun = 7.6)

    @Test fun `zone 4 on a route, across Kg`() {
        println("  Zone 4 run on each route; heart = December refit, Kg swept; stored gain 9.6/7.6, stored Kg 3.0 (prior)")
        println("  in-zone = share of seconds after first reaching the zone with the real 30 s level in 156-167")
        for ((name, r) in listOf<Pair<String, DoubleArray?>>("flat (reference)" to null) + routes) {
            for (kg in if (r == null) listOf(0.0) else listOf(0.0, 1.5, 3.0, 4.5, 6.0, 8.0)) {
                for (mode in if (r == null) listOf(Mode.AS_BUILT) else Mode.values().toList()) {
                    val res = ride(r, OwnerHeart.dec(kg = kg), deployed, mode)
                    println("  %-18s Kg %3.1f %-15s %s".format(name, kg, mode, res))
                }
                // Feed-forward again with the heart's own Kg, as if learned.
                if (r != null && kg != HrModel.PRIOR_KG) {
                    val res = ride(r, OwnerHeart.dec(kg = kg), deployed, Mode.FEED_FORWARD, storedKg = kg)
                    println("  %-18s Kg %3.1f %-15s %s".format(name, kg, "FF, Kg learned", res))
                }
            }
        }
    }

    @Test fun `predictive hills, tuning the horizon`() {
        // The belt holds still on hills (owner, 4 Dec 2026); the loop predicts
        // them. Pick the lag and window on the true-Kg-3 heart, then check
        // them against a Kg the model has wrong.
        for ((rn, r) in routes) for (tau in listOf(30.0, 60.0, 120.0)) for (w in listOf(120, 180, 300)) {
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = 3.0, seed = it), deployed, Mode.PREDICTIVE, storedKg = 3.0, tauP = tau, windowP = w) }
            println("  tune %-17s tau %3.0f window %3d  in-zone %3.0f%%  >167 mean %4.0fs  max read %d  moves %.1f".format(
                rn, tau, w, rs.map { it.inBand }.average() * 100, rs.map { it.overSec }.average(),
                rs.maxOf { it.maxRead }, rs.map { it.loopMoves }.average()))
        }
    }

    @Test fun `predictive hills against as built`() {
        for ((rn, r) in routes) for (kg in listOf(0.0, 1.5, 3.0, 4.5, 6.0, 8.0)) {
            for ((label, mode, skg) in listOf(
                Triple("as built", Mode.AS_BUILT, 3.0),
                Triple("predict, Kg 3 prior", Mode.PREDICTIVE, 3.0),
                Triple("predict, Kg learned", Mode.PREDICTIVE, kg),
                Triple("mid, Kg learned", Mode.PREDICTIVE_MID, kg),
            )) {
                if (label == "predict, Kg learned" && kg == 3.0) continue
                val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, mode, storedKg = skg) }
                println("  cmp %-17s Kg %3.1f %-20s in-zone %3.0f%% (min %3.0f%%)  >167 mean %4.0fs  <156 lvl min %5.1f  max read %d  moves %.1f".format(
                    rn, kg, label, rs.map { it.inBand }.average() * 100, rs.minOf { it.inBand } * 100,
                    rs.map { it.overSec }.average(), rs.minOf { it.minLevel }, rs.maxOf { it.maxRead },
                    rs.map { it.loopMoves }.average()))
            }
        }
        val flat = (1L..8L).map { ride(null, OwnerHeart.dec(seed = it), deployed, Mode.PREDICTIVE) }
        println("  cmp flat, predictive: in-zone %3.0f%%  moves %.1f (a flat road must be unchanged)".format(
            flat.map { it.inBand }.average() * 100, flat.map { it.loopMoves }.average()))
    }

    @Test fun `predictive hills with a climb guard`() {
        for ((rn, r) in routes) for (kg in listOf(0.0, 1.5, 3.0, 4.5, 6.0)) {
            for ((label, mode, cap) in listOf(
                Triple("as built", Mode.AS_BUILT, 0.0),
                Triple("predict", Mode.PREDICTIVE, 0.0),
                Triple("predict+guard 177", Mode.PREDICTIVE_GUARD, 177.0),
                Triple("predict+guard 174", Mode.PREDICTIVE_GUARD, 174.0),
                Triple("now (no look-ahead)", Mode.NOW, 0.0),
                Triple("now+guard 174", Mode.NOW_GUARD, 174.0),
            )) {
                val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, mode, storedKg = kg, capBpm = cap) }
                println("  grd %-17s Kg %3.1f %-18s in-zone %3.0f%%  >167 %4.0fs  >180 %4.0fs  max read %d  loop moves %4.1f  + guard moves %4.1f  min kph %4.1f".format(
                    rn, kg, label, rs.map { it.inBand }.average() * 100, rs.map { it.overSec }.average(),
                    rs.map { it.overMax }.average(), rs.maxOf { it.maxRead }, rs.map { it.loopMoves }.average(),
                    rs.map { it.ffMoves }.average(), rs.minOf { it.lo }))
            }
        }
    }

    @Test fun `prediction from the current grade, Kg wrong`() {
        // Kg is unlearned today (the 3.0 prior). How much does a wrong one
        // cost when only the grade underfoot is predicted?
        for ((rn, r) in routes) for (kg in listOf(0.0, 1.5, 4.5, 6.0)) for (mode in listOf(Mode.AS_BUILT, Mode.NOW, Mode.NOW_GUARD)) {
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, mode, storedKg = 3.0, capBpm = 174.0) }
            println("  wrong %-17s Kg %3.1f (stored 3.0) %-10s in-zone %3.0f%%  >167 %4.0fs  >180 %4.0fs  max read %d  moves %4.1f".format(
                rn, kg, mode, rs.map { it.inBand }.average() * 100, rs.map { it.overSec }.average(),
                rs.map { it.overMax }.average(), rs.maxOf { it.maxRead }, rs.map { it.loopMoves + it.ffMoves }.average()))
        }
    }

    @Test fun `prediction from the current grade, smaller moves`() {
        // Does a smaller largest move on a route make the hills gentler to run,
        // and what does it cost in the zone? Flat for reference.
        for ((rn, r) in listOf<Pair<String, DoubleArray?>>("flat" to null) + routes) for (kg in listOf(3.0, 4.5)) for (cap in listOf(1.0, 0.7, 0.5)) {
            if (r == null && kg != 3.0) continue
            val g = ZoneControl.Gain(9.6, cap, kRun = 7.6)
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = if (r == null) 0.0 else kg, seed = it), g, Mode.NOW, storedKg = kg) }
            println("  cap %-17s Kg %3.1f cap %.1f  zone@ %4.0fs  in-zone %3.0f%%  >167 %4.0fs  max read %d  moves %4.1f  speed %4.1f..%4.1f".format(
                rn, kg, cap, rs.map { it.toZone }.average(), rs.map { it.inBand }.average() * 100, rs.map { it.overSec }.average(),
                rs.maxOf { it.maxRead }, rs.map { it.loopMoves }.average(), rs.map { it.lo }.average(), rs.map { it.hi }.average()))
        }
    }

    @Test fun `a faster loop on hills`() {
        // Owner, 4 Dec 2026: "if we speed up the loop on inclines/declines
        // anticipating faster HR change, would that make it more natural?"
        for ((rn, r) in routes) for (kg in listOf(3.0, 4.5)) for ((w, skip) in listOf(
            100_000L to false, 60_000L to false, 60_000L to true, 40_000L to true, 20_000L to true,
        )) {
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, Mode.NOW, storedKg = kg, hillWaitMs = w, hillSkipsPlateau = skip) }
            println("  fast %-17s Kg %3.1f hill wait %3d s%-13s in-zone %3.0f%%  >167 %4.0fs  <156 lvl min %5.1f  max read %d  moves %4.1f (rev %4.1f)  speed %4.1f..%4.1f".format(
                rn, kg, w / 1000, if (skip) ", no level-off" else "", rs.map { it.inBand }.average() * 100,
                rs.map { it.overSec }.average(), rs.minOf { it.minLevel }, rs.maxOf { it.maxRead },
                rs.map { it.loopMoves }.average(), rs.map { it.reversals }.average(), rs.map { it.lo }.average(), rs.map { it.hi }.average()))
        }
        // Must match "now (no look-ahead)" exactly: the copy is the deployed loop.
        val flat = (1L..8L).map { ride(null, OwnerHeart.dec(seed = it), deployed, Mode.NOW, hillWaitMs = 20_000L, hillSkipsPlateau = true) }
        println("  fast flat, hill wait 20 s: in-zone %3.0f%%  moves %.1f (a flat road never counts as a hill)".format(
            flat.map { it.inBand }.average() * 100, flat.map { it.loopMoves }.average()))
    }

    @Test fun `pace with the grade, how much room on a climb`() {
        for ((rn, r) in routes) for (kg in listOf(1.5, 3.0, 4.5, 6.0)) for ((skg, lim) in listOf(
            kg to -2.0, kg to -3.0, kg to -4.0, 3.0 to -3.0,
        )) {
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, Mode.FEED_FORWARD, storedKg = skg, ffLimit = lim) }
            println("  pace %-17s Kg %3.1f stored %3.1f limit %4.1f  in-zone %3.0f%% (min %3.0f%%)  >167 %4.0fs  max read %d  loop moves %4.1f  pace-with-grade changes %4.1f  speed %4.1f..%4.1f".format(
                rn, kg, skg, lim, rs.map { it.inBand }.average() * 100, rs.minOf { it.inBand } * 100, rs.map { it.overSec }.average(),
                rs.maxOf { it.maxRead }, rs.map { it.loopMoves }.average(), rs.map { it.ffMoves }.average(),
                rs.map { it.lo }.average(), rs.map { it.hi }.average()))
        }
    }

    @Test fun `pace with the grade, hill cost scaling with speed, never a walk`() {
        // Owner, 4 Dec 2026: slowing to a walk on Big Loop is excessive, and
        // walking that hill would drop them well under zone 4. The earlier
        // heart charged a hill the same bpm at any speed. Here the hill costs
        // kgs bpm per % per km/h (0.35 is ACSM-like: Kg 3.9 at 11 km/h), the
        // pace change is sized the same way, and the belt never goes under
        // the 7.0 km/h break while running.
        for ((rn, r) in routes) for (kgs in listOf(0.2, 0.35, 0.5)) for ((label, stored, floor) in listOf(
            Triple("learned, floor 7.0", kgs, 7.0),
            Triple("learned, no floor", kgs, 0.0),
            Triple("guessed 0.35, floor 7.0", 0.35, 7.0),
        )) {
            val rs = (1L..8L).map { ride(r, OwnerHeart.dec(kgPerKph = kgs, seed = it), deployed, Mode.PACE_SCALED, kgPerKphStored = stored, floorKph = floor) }
            println("  scaled %-17s hill %.2f (Kg %3.1f at 11 km/h) %-24s in-zone %3.0f%% (min %3.0f%%)  >167 %4.0fs  <156 lvl min %5.1f  max read %d  loop moves %4.1f  pace changes %4.1f  slowest %4.1f km/h".format(
                rn, kgs, kgs * 11, label, rs.map { it.inBand }.average() * 100, rs.minOf { it.inBand } * 100,
                rs.map { it.overSec }.average(), rs.minOf { it.minLevel }, rs.maxOf { it.maxRead },
                rs.map { it.loopMoves }.average(), rs.map { it.ffMoves }.average(), rs.minOf { it.lo }))
        }
    }

    @Test fun `zone 4 on Adams 5k, move by move`() {
        for (mode in listOf(Mode.AS_BUILT, Mode.NOW, Mode.NOW_GUARD)) {
            println("  == Adams 5k, Kg 3, $mode")
            println("  " + ride(routes[0].second, OwnerHeart.dec(kg = 3.0), deployed, mode, trace = true))
        }
    }

    @Test fun `zone 4 on a route, seeds`() {
        // Noise and drift aside, a route is one fixed input: check the table
        // above is not one lucky seed.
        for ((label, mode, learned) in listOf(
            Triple("AS_BUILT", Mode.AS_BUILT, false), Triple("FLAT_EQUIVALENT", Mode.FLAT_EQUIVALENT, false),
            Triple("FF, Kg prior", Mode.FEED_FORWARD, false), Triple("FF, Kg learned", Mode.FEED_FORWARD, true),
            Triple("ACSM, climbs", Mode.ACSM_UP, false), Triple("ACSM, both", Mode.ACSM_BOTH, false),
        )) for ((rn, r) in routes) for (kg in listOf(1.5, 3.0, 6.0)) {
            val rs = (1L..8L).map {
                ride(r, OwnerHeart.dec(kg = kg, seed = it), deployed, mode, storedKg = if (learned) kg else HrModel.PRIOR_KG)
            }
            println("  %-17s Kg %3.1f %-15s in-zone %3.0f%% (min %3.0f%%)  >167 mean %4.0fs max %4ds  max read %d  moves %.1f+%.1f".format(
                rn, kg, label, rs.map { it.inBand }.average() * 100, rs.minOf { it.inBand } * 100,
                rs.map { it.overSec }.average(), rs.maxOf { it.overSec }, rs.maxOf { it.maxRead },
                rs.map { it.loopMoves }.average(), rs.map { it.ffMoves }.average()))
        }
    }
}
