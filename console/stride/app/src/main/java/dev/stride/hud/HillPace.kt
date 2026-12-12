package dev.stride.hud

/**
 * The belt speed for a hill, while the zone loop is driving a route or a
 * guided plan: pace with the grade.
 *
 * Phase 4 of `claudeDesign/HEART_RATE_ZONES.md`, as the owner chose it on
 * 4 December 2026. [ZoneControl] steers a *flat* speed — the speed that
 * would hold the target zone on a level road — with all its rules unchanged.
 * This turns that into the belt speed for the grade the deck is on now,
 * the way a runner changes pace on a real hill: slower up, faster down, at
 * the moment the road tilts and never before. Nothing here looks at the
 * route ahead, so nothing moves before a hill starts.
 *
 * **The size.** A hill's cost scales with the speed it is climbed at (the
 * ACSM running equation: 0.9 × speed × grade, against 0.2 × speed on the
 * flat), so slowing also makes the hill cheaper. With the walker's running K
 * (bpm per km/h) and running hill cost kgs (bpm per % per km/h), the speed
 * on grade g that costs what [flat] does on the level solves
 * K·(v − flat) + kgs·v·g = 0:
 *
 *     v = K · flat / (K + kgs · g)
 *
 * An earlier version charged a hill the same bpm at any speed, and in
 * simulation took the owner to 5.8 km/h on Adams Big Loop's 7 % climbs. The
 * owner pointed out that walking that hill would leave them well under zone
 * 4; by ACSM it is about two-thirds of the effort. This form puts the same
 * climb at 7.5–8.3 km/h (`ZoneRouteSimTest`).
 *
 * **The limits**, all the owner's:
 * - only while running: at a flat speed under [FLOOR_KPH] the hills ride,
 *   as before — walking pace on a route was never simulated;
 * - never under [FLOOR_KPH] for a run: a run stays a run, and a climb that
 *   needs more lets the pulse ride above the zone instead;
 * - at most [DESCENT_KPH] over the flat speed on a descent;
 * - never over the walker's max auto speed (or the board's maximum), unless
 *   the flat speed already is — set there by hand — when the belt is simply
 *   not raised.
 *
 * Pure, so `HillPaceTest` pins every one of those.
 */
object HillPace {
    /** Under this flat speed the walker is walking and the hills ride; and
     *  a run is never paced below it. The model's walking/running break. */
    const val FLOOR_KPH = HrModel.RUN_KPH

    /** The most a descent may add to the flat speed, km/h. The loop's own
     *  largest move, so a descent is never felt as more than one move. */
    const val DESCENT_KPH = ZoneControl.CAP_KPH

    /** Whether [flat] is a pace the hills are paced at all. */
    fun paces(flat: Double): Boolean = flat >= FLOOR_KPH - 1e-9

    /**
     * The belt for [flat] km/h on [grade] %, held to the board's 0.1 km/h
     * step.
     *
     * @param kRun    the walker's running K, bpm per km/h.
     * @param kgs     the walker's running hill cost, bpm per % per km/h.
     * @param ceilingKph the most the belt may be commanded to on a descent:
     *                the max auto speed, or the board's maximum.
     */
    fun belt(flat: Double, grade: Double, kRun: Double, kgs: Double, ceilingKph: Double): Double {
        if (!paces(flat) || kRun <= 0.0) return flat
        val den = kRun + kgs * grade
        // A descent steep enough to drive this to zero or below is far past
        // anything the deck can do (−3 % at most); the descent cap applies.
        val raw = if (den <= 0.0) flat + DESCENT_KPH else kRun * flat / den
        // Held to the board's step *inside* the limits: the flat speed is off
        // the grid whenever the loop picked up part-way up a hill, and a
        // plain round could land 0.05 km/h over the descent cap.
        val step = ZoneControl.STEP_KPH
        val cap = Math.min(flat + DESCENT_KPH, Math.max(flat, ceilingKph))
        var v = Math.round(Math.min(raw, cap) / step) * step
        if (v > cap + 1e-9) v -= step
        return Math.max(v, FLOOR_KPH)
    }

    /**
     * The flat speed whose paced belt on [grade] is [belt]: where the loop
     * picks up when it is switched on, or handed back, part-way up a hill —
     * so that switching on is not itself a change of pace.
     */
    fun flat(belt: Double, grade: Double, kRun: Double, kgs: Double): Double {
        if (!paces(belt) || kRun <= 0.0) return belt
        var f = belt * (kRun + kgs * grade) / kRun
        // A descent's pace is capped at one move over the flat speed, so a
        // belt at that cap stands for a flat speed one move under it.
        if (f < belt - DESCENT_KPH) f = belt - DESCENT_KPH
        // Not under the floor: a belt at 7.0 on a climb is a run, and its
        // flat speed is a run too.
        return Math.max(f, FLOOR_KPH)
    }
}
