package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pace with the grade ([HillPace]), the rules one by one and then closed
 * around the owner's refitted heart on the console's routes, with the model
 * learning underneath exactly as `MainActivity` feeds it.
 */
class HillPaceTest {

    private val k = 7.6
    private val kgs = HrModel.PRIOR_KGS_RUN

    @Test fun `flat road and walking pace are left alone`() {
        assertEquals(10.5, HillPace.belt(10.5, 0.0, k, kgs, 12.1), 1e-9)
        // Under the running break the hills ride, as before phase 4.
        assertEquals(5.5, HillPace.belt(5.5, 6.0, k, kgs, 12.1), 1e-9)
        assertEquals(6.9, HillPace.belt(6.9, -3.0, k, kgs, 12.1), 1e-9)
    }

    @Test fun `a climb slows the belt by what the hill costs at that speed`() {
        // 7.6 × 11 / (7.6 + 0.35 × 7) = 8.32: Big Loop's steepest, run, not walked.
        assertEquals(8.3, HillPace.belt(11.0, 7.0, k, kgs, 12.1), 1e-9)
        // 2 %: 7.6 × 10.5 / 8.3 = 9.61.
        assertEquals(9.6, HillPace.belt(10.5, 2.0, k, kgs, 12.1), 1e-9)
        // Every result is on the board's 0.1 km/h grid.
        for (g in listOf(0.5, 1.0, 1.5, 2.5, 3.0, 4.5)) {
            val v = HillPace.belt(10.3, g, k, kgs, 12.1)
            assertEquals(Math.round(v * 10.0) / 10.0, v, 1e-9)
        }
    }

    @Test fun `a run is never paced to a walk`() {
        // Uncapped, 7.6 × 7.5 / (7.6 + 0.35 × 7) = 5.67.
        assertEquals(HillPace.FLOOR_KPH, HillPace.belt(7.5, 7.0, k, kgs, 12.1), 1e-9)
        // A heart whose hills cost far more than the textbook's, same floor.
        assertEquals(HillPace.FLOOR_KPH, HillPace.belt(9.0, 15.0, k, 1.5, 12.1), 1e-9)
    }

    @Test fun `a descent adds at most one move, and never passes the max auto speed`() {
        // −3 % at 10: 7.6 × 10 / (7.6 − 1.05) = 11.6, capped at +1.0.
        assertEquals(11.0, HillPace.belt(10.0, -3.0, k, kgs, 12.1), 1e-9)
        // Near the ceiling: 11.6 + up to 1.0, held to 12.1.
        assertEquals(12.1, HillPace.belt(11.6, -3.0, k, kgs, 12.1), 1e-9)
        // Already over the max auto speed by hand: never raised, never cut by
        // the ceiling either.
        assertEquals(12.5, HillPace.belt(12.5, -3.0, k, kgs, 12.1), 1e-9)
        // A heart and deck that would put the denominator at or under zero.
        assertEquals(11.0, HillPace.belt(10.0, -30.0, k, kgs, 12.1), 1e-9)
    }

    @Test fun `switching on part-way up a hill is not a change of pace`() {
        for (g in listOf(-3.0, -1.0, 0.0, 2.0, 4.0)) for (belt in listOf(8.0, 9.6, 11.2)) {
            val flat = HillPace.flat(belt, g, k, kgs)
            assertEquals("grade $g belt $belt", belt, HillPace.belt(flat, g, k, kgs, 12.1), 0.051)
        }
        // A walk is its own flat speed.
        assertEquals(5.5, HillPace.flat(5.5, 3.0, k, kgs), 1e-9)
    }

    @Test fun `the gain carries the textbook hill cost until two running route walks teach one`() {
        val ownerModel = HrModel.Stored(k = 9.6, walks = 7, conf = 17.0, kRun = 7.6, confRun = 20.0, runWalks = 3)
        assertEquals(HrModel.PRIOR_KGS_RUN, ZoneControl.gainFor(ownerModel).kgsRun, 1e-9)
        assertEquals(HrModel.PRIOR_KGS_RUN, ZoneControl.gainFor(ownerModel.copy(kgsRun = 0.5, gradeRunWalks = 1)).kgsRun, 1e-9)
        assertEquals(0.5, ZoneControl.gainFor(ownerModel.copy(kgsRun = 0.5, gradeRunWalks = 2)).kgsRun, 1e-9)
        // A guest, or a walker with no model: the prior.
        assertEquals(HrModel.PRIOR_KGS_RUN, ZoneControl.gainFor(null).kgsRun, 1e-9)
    }

    @Test fun `the running hill cost survives the person list`() {
        val m = HrModel.Stored(k = 9.6, walks = 7, conf = 17.0, kRun = 7.6, confRun = 20.0, runWalks = 3,
            kgsRun = 0.41, confGradeRun = 9.0, gradeRunWalks = 2)
        assertEquals(m, hrModelFrom(hrModelJson(m)))
        val old = hrModelJson(HrModel.Stored(k = 9.6, walks = 7))
        listOf("kgs_run", "conf_grade_run", "grade_run_walks").forEach { old.remove(it) }
        assertEquals(0.0, hrModelFrom(old)!!.kgsRun, 1e-9)
        // Out of bounds is as insane as any other field.
        assertEquals(null, hrModelFrom(hrModelJson(m).put("kgs_run", 3.0)))
    }

    @Test fun `the merge takes a running hill cost only from a walk that taught one`() {
        val stored = HrModel.Stored(k = 9.6, walks = 7, conf = 17.0, kRun = 7.6, confRun = 20.0, runWalks = 3)
        fun est(kgs: Double, secs: Int, ev: Int) = HrModel.Estimate(k = 8.0, kg = 3.5, tauUp = 60.0, tauDown = 60.0,
            theta = 15.0, events = 3, upEvents = 2, downEvents = 1, gradeEvents = ev, rms = 1.0, learned = true,
            kAvg = 8.0, kAvgWalk = 9.6, kAvgRun = 8.0, walkSecs = 0, runSecs = 300, walkEvents = 0, runEvents = 3,
            kgsRun = kgs, kgsRunSecs = secs, gradeRunEvents = ev)
        val a = HrModel.endOfWalk(stored, est(0.42, 400, 12), guest = false)!!
        assertEquals("an unlearned hill cost is replaced, not averaged with 0", 0.42, a.kgsRun, 1e-9)
        assertEquals(1, a.gradeRunWalks)
        val b = HrModel.endOfWalk(a, est(0.30, 400, 12), guest = false)!!
        assertEquals(0.36, b.kgsRun, 1e-9)
        assertEquals(2, b.gradeRunWalks)
        // Too few hills at running speed: left alone.
        val c = HrModel.endOfWalk(b, est(0.9, 30, 12), guest = false)!!
        assertEquals(b.kgsRun, c.kgsRun, 1e-9)
        assertEquals(2, c.gradeRunWalks)
    }

    @Test fun `a hill cost fitted against the stored gains is kept when the bank's fit is refused`() {
        val stored = HrModel.Stored(k = 9.6, kg = 3.0, walks = 6, conf = 17.0, kRun = 7.2, confRun = 13.0, runWalks = 2,
            kgsRun = 0.48, confGradeRun = 20.0, gradeRunWalks = 1, gradeWalks = 1)
        // A paced walk: no speed events counted, 18 hills at running speed.
        fun est(learned: Boolean, rms: Double, fromFit: Boolean, secs: Int = 500) = HrModel.Estimate(k = 9.6, kg = 3.0,
            tauUp = 118.0, tauDown = 100.0, theta = 15.0, events = 0, upEvents = 0, downEvents = 0, gradeEvents = 18,
            rms = rms, learned = learned, kgsRun = 0.43, kgsRunSecs = secs, gradeRunEvents = 18, hillFromFit = fromFit)
        // The bank's best member out of bounds: the hill cost still merges,
        // and nothing else moves.
        val a = HrModel.endOfWalk(stored, est(learned = false, rms = 0.0, fromFit = true), guest = false)!!
        assertEquals((0.48 * 20 + 0.43 * 18) / 38, a.kgsRun, 1e-9)
        assertEquals(2, a.gradeRunWalks)
        assertEquals(2, a.gradeWalks)
        assertEquals(stored.k, a.k, 1e-9); assertEquals(stored.kRun, a.kRun, 1e-9); assertEquals(stored.kg, a.kg, 1e-9)
        assertEquals(stored.walks, a.walks); assertEquals(stored.runWalks, a.runWalks)
        // A bank that fitted badly (rms 6, quality a quarter) no longer
        // shrinks the hill fit's weight.
        val b = HrModel.endOfWalk(stored, est(learned = true, rms = 6.0, fromFit = true), guest = false)!!
        assertEquals(a.kgsRun, b.kgsRun, 1e-9)
        // Not from the fit against the stored gains (running K not yet
        // learned, so the bank's Kg read it): refused with the bank, as before.
        assertEquals(null, HrModel.endOfWalk(stored, est(learned = false, rms = 0.0, fromFit = false), guest = false))
        // The hill fit's own gate still applies; a guest is never kept.
        assertEquals(null, HrModel.endOfWalk(stored, est(learned = false, rms = 0.0, fromFit = true, secs = 30), guest = false))
        assertEquals(null, HrModel.endOfWalk(stored, est(learned = false, rms = 0.0, fromFit = true), guest = true))
    }

    // --- closed loop ---------------------------------------------------------

    class Run(
        val est: HrModel.Estimate, val inZone: Double, val overSec: Int, val maxRead: Int,
        val minBelt: Double, val maxBelt: Double, val maxDescentOver: Double, val loopMoves: Int, val paceChanges: Int,
    )

    /**
     * A zone 4 run on a route as the console will drive it: 60 s at 4.8 km/h,
     * 9.7 by hand, zone 4 at 77 s, max auto 12.1; the deck flat for the
     * warm-up, then following the route at 1 % per 1.5 s. The loop steers the
     * flat speed; the belt is [HillPace] of it on the deck as it is; the model
     * is fed the belt, with changes of speed judged on the flat speed — or on
     * the belt itself when [eventsOnBelt], the naive wiring, for comparison.
     */
    fun run(route: DoubleArray, heart: OwnerHeart, stored: HrModel.Stored, eventsOnBelt: Boolean = false): Run {
        val gain = ZoneControl.gainFor(stored)
        val floors = HrZones.floors(43, 60, 180)
        val c = ZoneControl()
        val model = HrModel(stored, fromRest = true)
        var flat = 4.8
        var belt = 4.8
        var deck = 0.0
        var lastDeckMove = -99.0
        var dist = 0.0
        var on = false
        var e = 0.0
        var lastSec = -1L
        val lv = ArrayDeque<Int>()
        var reached = false
        var inZone = 0; var counted = 0; var overSec = 0; var maxRead = 0
        var minBelt = 99.0; var maxBelt = 0.0; var maxDescentOver = -99.0
        var loopMoves = 0; var paceChanges = 0
        val end = route[route.size - 2]
        while (dist < end && e < 2700.0) {
            val now = T0 + Math.round(e * 1000.0)
            if (e >= 61.0 && e < 61.2) { flat = 9.7; belt = 9.7 }
            if (e >= 77.0 && !on) { on = true; c.reset(now); flat = HillPace.flat(belt, deck, gain.kRun, gain.kgsRun) }
            val goal = if (e >= 60.0) ConsoleRoutes.gradeAt(route, dist) else 0.0
            if (Math.abs(goal - deck) > 0.05 && e - lastDeckMove >= 1.5) {
                deck = if (deck < goal) Math.min(deck + 1.0, goal) else Math.max(deck - 1.0, goal)
                lastDeckMove = e
            }
            c.noteSetpoint(now, flat)
            val pulse = heart.step(belt, deck)
            c.sample(now, pulse)
            if (on) {
                val d = c.decide(now, pulse, floors, 4, flat, 0.8, 19.31, gain, 180, 12.1)
                if (d != null && Math.abs(d.kph - flat) > 1e-6) { flat = d.kph; loopMoves++ }
                val next = HillPace.belt(flat, deck, gain.kRun, gain.kgsRun, 12.1)
                if (Math.abs(next - belt) > 1e-6) {
                    if (Math.abs(next - flat) > 1e-6 || Math.abs(belt - flat) > 1e-6) paceChanges++
                    belt = next
                }
            }
            model.sample(now, pulse, belt, deck, moving = true, eventKph = if (on && !eventsOnBelt) flat else belt)
            val s = Math.floor(e).toLong()
            if (on && s != lastSec) {
                lastSec = s
                if (pulse > 0) { lv.addLast(pulse); if (lv.size > 30) lv.removeFirst() }
                val m = if (lv.size >= 10) lv.average() else 0.0
                if (!reached && m >= floors[4]) reached = true
                if (reached) { counted++; if (m >= floors[4] && m <= floors[5] - 1) inZone++ }
                if (pulse > floors[5] - 1) overSec++
                maxRead = Math.max(maxRead, pulse)
                if (flat >= HillPace.FLOOR_KPH) minBelt = Math.min(minBelt, belt)
                maxBelt = Math.max(maxBelt, belt)
                maxDescentOver = Math.max(maxDescentOver, belt - flat)
            }
            dist += belt / 3.6 * 0.2
            e += 0.2
        }
        return Run(model.estimate(), if (counted > 0) inZone.toDouble() / counted else 0.0, overSec, maxRead,
            minBelt, maxBelt, maxDescentOver, loopMoves, paceChanges)
    }

    /** The owner on the console after 4 Dec 2026: walking K 9.6, running K 7.6
     *  from 3 runs, no hill cost learned. */
    private val ownerModel = HrModel.Stored(k = 9.6, kg = 3.0, tauUp = 122.0, tauDown = 88.0, theta = 14.0,
        walks = 7, conf = 17.0, confUp = 9.0, confDown = 11.0, kRun = 7.6, confRun = 20.0, runWalks = 3)

    @Test fun `zone 4 on a route, paced with the grade, holds the zone and never walks`() {
        println("  Zone 4 run paced with the grade; heart = December refit with a speed-scaled hill cost; The owner's stored model, hill cost on the prior 0.35")
        for ((rn, r) in ConsoleRoutes.all) for (hs in listOf(0.2, 0.35, 0.5)) {
            val rs = (1L..4L).map { run(r, OwnerHeart.dec(kgPerKph = hs, seed = it), ownerModel) }
            println("  %-17s heart %.2f  in zone %3.0f%% (min %3.0f%%)  >167 %4.0f s  max read %d  belt %4.1f..%4.1f  loop moves %4.1f  pace changes %4.1f".format(
                rn, hs, rs.map { it.inZone }.average() * 100, rs.minOf { it.inZone } * 100, rs.map { it.overSec.toDouble() }.average(),
                rs.maxOf { it.maxRead }, rs.minOf { it.minBelt }, rs.maxOf { it.maxBelt },
                rs.map { it.loopMoves.toDouble() }.average(), rs.map { it.paceChanges.toDouble() }.average()))
            for (x in rs) {
                assertTrue("$rn: a run paced under the floor (${x.minBelt})", x.minBelt >= HillPace.FLOOR_KPH - 1e-9)
                assertTrue("$rn: over the max auto speed (${x.maxBelt})", x.maxBelt <= 12.1 + 1e-9)
                assertTrue("$rn: a descent added more than one move (${x.maxDescentOver})", x.maxDescentOver <= HillPace.DESCENT_KPH + 1e-9)
                assertTrue("$rn: past the walker's maximum (${x.maxRead})", x.maxRead <= 180)
            }
            // The gentle routes hold the zone on the textbook hill cost
            // whatever the heart's own is; Big Loop does once the hill cost
            // is near the heart's.
            if (r !== ConsoleRoutes.bigLoop) {
                assertTrue("$rn heart $hs: in zone ${rs.minOf { it.inZone }}", rs.minOf { it.inZone } >= 0.90)
                assertTrue("$rn: loop corrections ${rs.maxOf { it.loopMoves }}", rs.maxOf { it.loopMoves } <= 11)
            }
        }
    }

    @Test fun `a route run paced with the grade teaches the running hill cost, and leaves K alone`() {
        println("  Learning the running hill cost on zone 4 route runs (one run each, 4 seeds)")
        for ((rn, r) in listOf("Hilly 5k" to ConsoleRoutes.hilly5k, "Rail trail" to ConsoleRoutes.railTrail)) {
            for (hs in listOf(0.2, 0.35, 0.5)) {
                val good = (1L..4L).map { run(r, OwnerHeart.dec(kgPerKph = hs, seed = it), ownerModel).est }
                val naive = (1L..4L).map { run(r, OwnerHeart.dec(kgPerKph = hs, seed = it), ownerModel, eventsOnBelt = true).est }
                println("  %-9s heart %.2f  learned %.2f..%.2f (%d s, %d hill events)  running K %.1f..%.1f | events judged on the belt: hill %.2f..%.2f, running K %.1f..%.1f".format(
                    rn, hs, good.minOf { it.kgsRun }, good.maxOf { it.kgsRun }, good.minOf { it.kgsRunSecs }, good.minOf { it.gradeRunEvents },
                    good.minOf { it.kAvgRun }, good.maxOf { it.kAvgRun },
                    naive.minOf { it.kgsRun }, naive.maxOf { it.kgsRun }, naive.minOf { it.kAvgRun }, naive.maxOf { it.kAvgRun }))
                good.forEachIndexed { i, x -> println("    seed %d: hill %.3f over %d s (%d events), Kg %.2f K %.2f kAvgRun %.2f (%d s, %d events) rms %.2f".format(
                    i + 1, x.kgsRun, x.kgsRunSecs, x.gradeRunEvents, x.kg, x.k, x.kAvgRun, x.runSecs, x.runEvents, x.rms)) }
                for (x in good) {
                    val after = HrModel.endOfWalk(ownerModel, x, guest = false)
                    assertNotNull("$rn $hs: not merged — learned ${x.learned} events ${x.events} grade ${x.gradeEvents} " +
                        "K ${x.k} Kg ${x.kg} rms ${x.rms}", after); after!!
                    assertEquals("$rn $hs: walking K moved", ownerModel.k, after.k, 1e-9)
                    assertEquals("$rn $hs: running K moved", ownerModel.kRun, after.kRun, 1e-9)
                    assertEquals("$rn $hs: a paced run counted as one that taught K", ownerModel.walks, after.walks)
                    assertEquals("$rn $hs: one walk taught the hill cost", 1, after.gradeRunWalks)
                    // One run, paced by the prior 0.35, reads the heart's
                    // distance from the prior about 1.6 times over (the
                    // stored dynamics are slower than this heart); the
                    // stored figure settles over runs — see the next test.
                    // Here: on the right side of the prior, and not wild.
                    if (hs < 0.3) assertTrue("$rn $hs: ${x.kgsRun}", x.kgsRun < 0.3)
                    if (hs > 0.4) assertTrue("$rn $hs: ${x.kgsRun}", x.kgsRun > 0.4)
                    assertEquals("$rn $hs: hill cost", hs, x.kgsRun, 0.25)
                }
            }
        }
    }

    @Test fun `over several route runs the stored hill cost settles on the heart's`() {
        println("  Stored running hill cost over successive zone 4 runs, Hilly 5k then Rail trail alternately")
        for (hs in listOf(0.2, 0.35, 0.5)) {
            var s = ownerModel
            val trail = ArrayList<String>()
            for (w in 1..6) {
                val r = if (w % 2 == 1) ConsoleRoutes.hilly5k else ConsoleRoutes.railTrail
                val x = run(r, OwnerHeart.dec(kgPerKph = hs, seed = w.toLong()), s)
                s = HrModel.endOfWalk(s, x.est, guest = false) ?: s
                trail += "%.2f(%.0f%%)".format(s.kgsRun, x.inZone * 100)
            }
            println("  heart %.2f: stored after each run %s, used from run 3".format(hs, trail.joinToString(" ")))
            assertEquals("heart $hs: settled", hs, s.kgsRun, 0.12)
            assertEquals("heart $hs: running K moved", ownerModel.kRun, s.kRun, 1e-9)
        }
    }

    companion object {
        val T0 = HrModelTest.T0
    }
}
