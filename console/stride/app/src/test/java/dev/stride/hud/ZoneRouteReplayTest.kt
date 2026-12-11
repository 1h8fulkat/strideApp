package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The owner's three zone 4 route runs on pace with the grade (`de2bdbb`'s zone
 * code, installed with `ecffe0e`), replayed closed-loop on the heart refitted
 * to them ([OwnerHeart.routes]), beside the simulations in [ZoneRouteSimTest]
 * that came before any route had been run:
 *
 * - Adams 5k, Sat 5 Dec 2026, paced by the textbook hill cost 0.35;
 * - Montour Trail 5k, Mon 7 Dec, still 0.35 (one run had taught 0.48);
 * - Adams 5k, Fri 11 Dec, the first paced by the learned 0.45 (two runs).
 *
 * Each replay copies the day: 4.8 km/h from "workout chosen", 9.7 by hand,
 * zone 4 on, the route's deck from 60 s with its distance counted from there
 * (the console logged segment 1 at 0 m at 60 s), max auto 12.1, and that
 * day's own events — Montour's speed keys at 1557 s, 11 Dec's switch to zone
 * 5 at 1349 s. The stored model is the one the console started each run from.
 * Figures are counted while zone 4 is targeted and the loop has the belt.
 */
class ZoneRouteReplayTest {

    private val floors = HrZones.floors(43, 60, 180)
    private val ceil = floors[5] - 1

    class Day(
        val name: String, val route: DoubleArray, val c: Double, val drift: Double,
        val stored: HrModel.Stored,
        val handSec: Double, val engageSec: Double, val coolSec: Double,
        val zone5Sec: Double = Double.MAX_VALUE, val handTakeSec: Double = Double.MAX_VALUE,
        val real: String = "",
    )

    class Out(
        val moves: List<String>, val loopMoves: Int, val paceChanges: Int, val atLimitAt: Double,
        val toZone: Double, val hiLevel: Double, val overSec: Int, val maxRead: Int,
        val minBelt: Double, val maxBelt: Double, val maxDescentOver: Double, val inZone: Double,
        val climbLevel: Double, val flatLevel: Double, val descentLevel: Double,
        val est: HrModel.Estimate,
    )

    fun replay(d: Day, heart: OwnerHeart, stored: HrModel.Stored = d.stored): Out {
        val gain = ZoneControl.gainFor(stored)
        val c = ZoneControl()
        val model = HrModel(stored, fromRest = true)
        var flat = 4.8; var belt = 4.8; var deck = 0.0; var lastDeckMove = -99.0
        var dist = 0.0; var on = false; var handed = false; var target = 4
        var e = 0.0; var lastSec = -1L
        val lv = ArrayDeque<Int>()
        val moves = ArrayList<String>()
        var loopMoves = 0; var paceChanges = 0; var atLimitAt = -1.0; var wasLimit = false
        var toZone = -1.0; var hi = 0.0; var over = 0; var maxRead = 0
        var minBelt = 99.0; var maxBelt = 0.0; var maxDescentOver = -99.0
        var counted = 0; var inZone = 0
        val sum = DoubleArray(3); val n = IntArray(3)   // climb ≥ 2 %, flat, descent
        val end = d.route[d.route.size - 2]
        while (e < d.coolSec && dist < end) {
            val now = T0 + Math.round(e * 1000.0)
            if (e >= d.handSec && e < d.handSec + 0.2) { flat = 9.7; belt = 9.7 }
            if (e >= d.engageSec && !on && !handed) {
                on = true; c.reset(now); flat = HillPace.flat(belt, deck, gain.kRun, gain.kgsRun)
            }
            if (e >= d.zone5Sec && target == 4) { target = 5; c.reset(now) }
            if (e >= d.handTakeSec && on) { on = false; handed = true; flat = 11.3; belt = 11.3 }
            if (handed && e >= d.handTakeSec + 8.0) { flat = 12.1; belt = 12.1 }
            val goal = if (e >= 60.0) ConsoleRoutes.gradeAt(d.route, dist) else 0.0
            if (Math.abs(goal - deck) > 0.05 && e - lastDeckMove >= 1.5) {
                deck = if (deck < goal) Math.min(deck + 1.0, goal) else Math.max(deck - 1.0, goal)
                lastDeckMove = e
            }
            c.noteSetpoint(now, flat)
            val pulse = heart.step(belt, deck)
            c.sample(now, pulse)
            if (on) {
                val dec = c.decide(now, pulse, floors, target, flat, 0.8, 19.31, gain, 180, 12.1)
                if (c.atLimit && !wasLimit && atLimitAt < 0) atLimitAt = e
                wasLimit = c.atLimit
                if (dec != null && Math.abs(dec.kph - flat) > 1e-6) {
                    moves += "%.0f %s%.1f".format(e, if (dec.kph > flat) "↑" else "↓", dec.kph)
                    flat = dec.kph; loopMoves++
                }
                val next = HillPace.belt(flat, deck, gain.kRun, gain.kgsRun, 12.1)
                if (Math.abs(next - belt) > 1e-6) {
                    if (Math.abs(next - flat) > 1e-6 || Math.abs(belt - flat) > 1e-6) paceChanges++
                    belt = next
                }
            }
            model.sample(now, pulse, belt, deck, moving = true, eventKph = if (on) flat else belt)
            val s = Math.floor(e).toLong()
            if (s != lastSec) {
                lastSec = s
                if (pulse > 0) { lv.addLast(pulse); if (lv.size > 30) lv.removeFirst() }
                if (on && target == 4 && lv.size >= 10 && e > d.engageSec + 30) {
                    val m = lv.average()
                    if (toZone < 0 && m >= floors[4]) toZone = e - d.engageSec
                    hi = Math.max(hi, m)
                    if (m > ceil) over++
                    maxRead = Math.max(maxRead, pulse)
                    if (flat >= HillPace.FLOOR_KPH) minBelt = Math.min(minBelt, belt)
                    maxBelt = Math.max(maxBelt, belt)
                    maxDescentOver = Math.max(maxDescentOver, belt - flat)
                    if (toZone >= 0) {
                        counted++; if (m >= floors[4] && m <= ceil) inZone++
                        val b = if (deck >= 1.75) 0 else if (deck > -0.25) 1 else 2
                        sum[b] += m; n[b]++
                    }
                }
            }
            if (e >= 60.0) dist += belt / 3.6 * 0.2
            e += 0.2
        }
        fun avg(i: Int) = if (n[i] > 0) sum[i] / n[i] else Double.NaN
        return Out(moves, loopMoves, paceChanges, atLimitAt, toZone, hi, over, maxRead, minBelt, maxBelt,
            maxDescentOver, if (counted > 0) inZone.toDouble() / counted else 0.0, avg(0), avg(1), avg(2),
            model.estimate())
    }

    private fun line(o: Out) =
        "to zone %4.0f s  highest 30 s %5.1f  >167 %3d s  max read %d  in zone %3.0f%%  level climb/flat/descent %5.1f/%5.1f/%5.1f  belt %4.1f..%4.1f  descent +%.1f  loop moves %d  pace changes %d%s"
            .format(o.toZone, o.hiLevel, o.overSec, o.maxRead, o.inZone * 100, o.climbLevel, o.flatLevel, o.descentLevel,
                o.minBelt, o.maxBelt, o.maxDescentOver, o.loopMoves, o.paceChanges,
                if (o.atLimitAt >= 0) "  AT LIMIT %.0f".format(o.atLimitAt) else "")

    private fun checkBounds(tag: String, o: Out) {
        assertTrue("$tag: a run paced under the floor (${o.minBelt})", o.minBelt >= HillPace.FLOOR_KPH - 1e-9)
        assertTrue("$tag: over the max auto speed (${o.maxBelt})", o.maxBelt <= 12.1 + 1e-9)
        assertTrue("$tag: a descent added more than one move (${o.maxDescentOver})", o.maxDescentOver <= HillPace.DESCENT_KPH + 1e-9)
    }

    @Test fun `the three route runs replayed`() {
        println("  Route runs of 5, 7 and 11 Dec 2026 replayed on OwnerHeart.routes (hill cost 0.40), the stored model of each morning")
        for (d in days) {
            val g = ZoneControl.gainFor(d.stored)
            println("  == ${d.name}: paced at K ${g.kRun} hill ${g.kgsRun}")
            println("     real: ${d.real}")
            val rs = (1L..4L).map { replay(d, OwnerHeart.routes(d.c, d.drift, seed = it)) }
            rs.forEachIndexed { i, o ->
                val after = HrModel.endOfWalk(d.stored, o.est, guest = false)
                println("     seed %d: %s".format(i + 1, o.moves.joinToString(", ")))
                println("             %s".format(line(o)))
                println("             learned hill %.2f (%d s, %d events; learned %b, events %d, grade %d, rms %.2f, Kg %.2f) -> stored %s".format(o.est.kgsRun, o.est.kgsRunSecs,
                    o.est.gradeRunEvents, o.est.learned, o.est.events, o.est.gradeEvents, o.est.rms, o.est.kg, after?.let { "%.2f (%d runs), walks %d, running %d".format(it.kgsRun, it.gradeRunWalks, it.walks, it.runWalks) } ?: "not merged"))
                checkBounds("${d.name} seed ${i + 1}", o)
                assertTrue("${d.name}: in zone ${o.inZone}", o.inZone >= 0.90)
                // Montour's speed keys at 1557 s hand the belt back to the
                // owner with the bank's K learning switched back on; in
                // simulation that sometimes throws the walk away — see
                // `a hand takeover late in a paced run`. The real run merged.
                if (d.handTakeSec < Double.MAX_VALUE && after == null) return@forEachIndexed
                assertNotNull("${d.name}: the run was not merged", after); after!!
                // A paced run teaches the hill cost only, as on the console:
                // walking and running K, and the walk counts, stay put.
                assertEquals(d.stored.k, after.k, 1e-9)
                assertEquals(d.stored.kRun, after.kRun, 1e-9)
                assertEquals(d.stored.walks, after.walks)
                assertEquals(d.stored.runWalks, after.runWalks)
                assertEquals(d.stored.gradeRunWalks + 1, after.gradeRunWalks)
            }
        }
    }

    /**
     * The console learned 0.52 over the three runs; the refit says the heart's
     * is 0.40. What does pacing by each cost on the heart that has 0.40? Big
     * Loop (7 % climbs, never run) is where the coefficient was expected to
     * matter.
     */
    @Test fun `pacing by the learned hill cost against the fitted one`() {
        println("  Zone 4 route runs on OwnerHeart.routes (hill cost 0.40), paced by each stored hill cost; 4 seeds, 11 Dec baseline")
        for ((rn, r) in ConsoleRoutes.all) for (kgs in listOf(0.35, 0.40, 0.52, 0.65)) {
            val stored = jeffAfter3.copy(kgsRun = kgs)
            val d = Day(rn, r, 63.3, 0.62, stored, 61.0, 77.0, 3000.0)
            val rs = (1L..4L).map { replay(d, OwnerHeart.routes(seed = it)) }
            println("  %-17s paced %.2f: in zone %3.0f%% (min %3.0f%%)  highest 30 s %5.1f  >167 %4.0f s  level climb/flat/descent %5.1f/%5.1f/%5.1f  belt %4.1f..%4.1f  loop moves %4.1f".format(
                rn, kgs, rs.map { it.inZone }.average() * 100, rs.minOf { it.inZone } * 100, rs.maxOf { it.hiLevel },
                rs.map { it.overSec.toDouble() }.average(), rs.map { it.climbLevel }.average(), rs.map { it.flatLevel }.average(),
                rs.map { it.descentLevel }.average(), rs.minOf { it.minBelt }, rs.maxOf { it.maxBelt },
                rs.map { it.loopMoves.toDouble() }.average()))
            rs.forEachIndexed { i, o -> checkBounds("$rn $kgs seed ${i + 1}", o) }
            if (r !== ConsoleRoutes.bigLoop) assertTrue("$rn $kgs: ${rs.minOf { it.inZone }}", rs.minOf { it.inZone } >= 0.90)
        }
    }

    /**
     * Does the console's learner read this heart's 0.40 back? The three real
     * runs read 0.48, 0.43 and 0.56 one at a time. Six successive runs from
     * the model of 5 Dec, Adams 5k and Montour alternately, each paced by
     * what the runs before it stored.
     */
    @Test fun `the learned hill cost over successive runs on the refit heart`() {
        println("  Hill cost read and stored over successive zone 4 route runs on OwnerHeart.routes (0.40)")
        for (seed0 in listOf(0L, 10L, 20L)) {
            var s = jeffBefore
            val trail = ArrayList<String>()
            for (w in 1..6) {
                val r = if (w % 2 == 1) ConsoleRoutes.adams5k else ConsoleRoutes.montour
                val o = replay(Day("", r, 63.3, 0.62, s, 61.0, 77.0, 3000.0), OwnerHeart.routes(seed = seed0 + w), s)
                s = HrModel.endOfWalk(s, o.est, guest = false) ?: s
                trail += "%.2f→%.2f".format(o.est.kgsRun, s.kgsRun)
            }
            println("  seeds from %2d: read→stored %s".format(seed0 + 1, trail.joinToString("  ")))
            assertEquals("settled near the heart's", 0.40, s.kgsRun, 0.2)
            assertEquals(jeffBefore.kRun, s.kRun, 1e-9)
        }
    }

    /**
     * How often a paced run is thrown away whole, and what a hill-only merge
     * would keep. **A proposal, simulated; not in [HrModel].**
     *
     * On a paced run the bank still updates its K on the loop's own moves,
     * and its Kg whenever a level stretch lets the pacing lapse, so its
     * members wander (on Montour: best member K −11 to 14, Kg up to 19). Its
     * K is not merged from a paced walk by design, but [HrModel.endOfWalk]
     * still refuses the walk when the bank's best member is out of bounds,
     * and weights it by the bank's rms. The hill cost comes from a separate
     * fit against the stored gains ([HrModel]'s `hillFit`), which does not
     * wander, and is lost with the walk.
     *
     * [hillOnlyMerge] keeps a walk paced to the grade on the hill fit's own
     * gate — 3 grade changes at running speed, the learning seconds, inside
     * the bounds — at full weight, whatever the bank says.
     */
    @Test fun `a paced run discarded by the bank, and a hill-only merge`() {
        for ((rn, d) in listOf("Adams 5k" to days[0], "Montour" to days[1])) for (take in listOf(Double.MAX_VALUE, d.handTakeSec).distinct()) {
            var lost = 0; var weak = 0; var lostP = 0
            for (seed in 1L..16L) {
                val day = Day(d.name, d.route, d.c, d.drift, d.stored, d.handSec, d.engageSec, d.coolSec, handTakeSec = take)
                val o = replay(day, OwnerHeart.routes(d.c, d.drift, seed = seed))
                val now = HrModel.endOfWalk(d.stored, o.est, guest = false)
                if (now == null) lost++ else if (HrModel.quality(o.est.rms) < 0.5) weak++
                if (hillOnlyMerge(d.stored, o.est) == null) lostP++
            }
            println("  %-8s %-26s as built: discarded %2d of 16, merged at under half weight %2d | hill-only merge: discarded %d".format(
                rn, if (take < Double.MAX_VALUE) "keys at 1557 s" else "loop to the cool-down", lost, weak, lostP))
            assertEquals("$rn: the hill-only merge lost a paced walk", 0, lostP)
        }
        // Over successive runs on the same heart, the hill-only merge stores
        // what the built merge does when the bank holds, and keeps the rest.
        for (seed0 in listOf(0L, 10L, 20L)) {
            var a = jeffBefore; var b = jeffBefore
            val ta = ArrayList<String>(); val tb = ArrayList<String>()
            for (w in 1..6) {
                val r = if (w % 2 == 1) ConsoleRoutes.adams5k else ConsoleRoutes.montour
                val oa = replay(Day("", r, 63.3, 0.62, a, 61.0, 77.0, 3000.0), OwnerHeart.routes(seed = seed0 + w), a)
                a = HrModel.endOfWalk(a, oa.est, guest = false)?.also { ta += "%.2f".format(it.kgsRun) } ?: a.also { ta += "lost" }
                val ob = replay(Day("", r, 63.3, 0.62, b, 61.0, 77.0, 3000.0), OwnerHeart.routes(seed = seed0 + w), b)
                b = hillOnlyMerge(b, ob.est)?.also { tb += "%.2f".format(it.kgsRun) } ?: b.also { tb += "lost" }
            }
            println("  seeds from %2d: as built %s | hill-only %s".format(seed0 + 1, ta.joinToString(" "), tb.joinToString(" ")))
            assertEquals(0.40, b.kgsRun, 0.1)
            assertEquals(jeffBefore.kRun, b.kRun, 1e-9)
            assertEquals(jeffBefore.k, b.k, 1e-9)
        }
    }

    /** The proposed merge, for simulation only: the built one, except that a
     *  walk paced to the grade (no speed events counted) merges its running
     *  hill cost on the hill fit's own gate, at full weight. */
    private fun hillOnlyMerge(stored: HrModel.Stored, est: HrModel.Estimate): HrModel.Stored? {
        val built = HrModel.endOfWalk(stored, est, guest = false)
        val paced = est.events == 0
        val hillOk = est.gradeRunEvents >= HrModel.MIN_EVENTS && est.kgsRunSecs >= HrModel.MIN_UPDATES && est.kgsRun in 0.0..HrModel.KGS_MAX
        if (!paced || !hillOk) return built
        val w = est.gradeRunEvents.toDouble()
        val c = Math.min(stored.confGradeRun, HrModel.CONF_CAP)
        val kgs = if (stored.kgsRun > 0.0) (stored.kgsRun * c + est.kgsRun * w) / (c + w) else est.kgsRun
        return (built ?: stored.copy(gradeWalks = stored.gradeWalks + 1)).copy(
            kgsRun = kgs, confGradeRun = Math.min(c + w, HrModel.CONF_CAP), gradeRunWalks = stored.gradeRunWalks + 1)
    }

    companion object {
        val T0 = HrModelTest.T0

        /** Jeff's stored model on the console from 4 Dec (Friday's merge
         *  lost): walking K 9.6, running K 7.2 from two runs, no hill cost. */
        val jeffBefore = HrModel.Stored(k = 9.6, kg = 3.0, tauUp = 118.0, tauDown = 100.0, theta = 15.0,
            walks = 6, conf = 17.0, confUp = 9.0, confDown = 11.0, kRun = 7.2, confRun = 13.0, runWalks = 2)

        /** After each route run, as the console logged its merges. */
        val jeffAfter1 = jeffBefore.copy(kgsRun = 0.48, confGradeRun = 20.0, gradeRunWalks = 1, gradeWalks = 1)
        val jeffAfter2 = jeffBefore.copy(kgsRun = 0.45, confGradeRun = 20.0, gradeRunWalks = 2, gradeWalks = 2)
        val jeffAfter3 = jeffBefore.copy(kgsRun = 0.52, confGradeRun = 20.0, gradeRunWalks = 3, gradeWalks = 3)

        /** Seconds from "workout chosen", from logcat. */
        val days = listOf(
            Day("Adams 5k, 5 Dec", ConsoleRoutes.adams5k, 66.4, 0.36, jeffBefore, 61.9, 66.3, 1727.4,
                real = "219 ↑11.6, 319 ↑12.1, 760 ↓11.6, 860 ↓11.0, 960 ↓10.3, 1370 ↑10.8, 1652 ↓10.3; to zone 351 s, highest 166.5, 0 s over; learned 0.48"),
            Day("Montour, 7 Dec", ConsoleRoutes.montour, 54.5, 0.89, jeffAfter1, 59.7, 68.9, 1672.0, handTakeSec = 1557.4,
                real = "206 ↑11.4, 306 ↑12.1, AT LIMIT 450, 999 ↓11.6, 1106 ↓11.1, 1364 ↓10.6; keys 1557; to zone 640 s, highest 165.7, 0 s over; learned 0.43"),
            Day("Adams 5k, 11 Dec", ConsoleRoutes.adams5k, 63.3, 0.62, jeffAfter2, 64.2, 90.1, 1678.8, zone5Sec = 1348.5,
                real = "214 ↑11.9, 314 ↑12.1, AT LIMIT 466, 841 ↓11.6, 962 ↓11.1, 1072 ↓10.6; zone 5 1349: 1369 ↑11.6, 1486 ↑12.1; to zone 336 s, highest 170.1 (a 10 s transient), 43 s over; learned 0.56"),
        )
    }
}
