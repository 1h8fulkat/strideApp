package dev.stride.hud

/**
 * Where the walker's heart is going, from where it is and what the belt has
 * been asked to do.
 *
 * The question phase 2's controller will ask before every move, and the one
 * the phase 3 loop never could: it acted on the pulse as it was, so a heart
 * still answering the last three steps looked exactly like a heart that
 * needed a fourth. This answers with the pulse *plus everything still in the
 * pipe* — the response to changes already made that has not shown yet.
 *
 * ## Anchored on the measured pulse, not on the model's own guess
 *
 * The model's absolute level is its weakest part: c is today's offset and it
 * has been learned from a few minutes of one walk. So nothing here ever reads
 * the model's HR directly. Every prediction is the *measured* pulse plus the
 * model's idea of how much further it has to move — a difference of two
 * model states, in which c cancels. A model whose level is off by ten beats
 * still predicts the next ten beats of change correctly, and the measured
 * term corrects the rest continuously.
 *
 * Pure and stateless; everything it needs is in [HrModel.Fit].
 */
object HrPredictor {

    /**
     * The pulse the current setpoint and grade will settle at, or 0 for
     * "cannot say" — the same answer as [HrZones.zoneOf] returning -1, and for
     * the same reason: a dead strap must never read as a low heart rate to
     * anything that might act on it.
     *
     * @param measured     a short mean of the real pulse — see
     *                     [HrModel.recentHr] — or 0 when there is none.
     * @param setpointKph  what the belt has been asked for, which is where it
     *                     is going rather than where it is.
     */
    fun predictedEq(fit: HrModel.Fit?, measured: Int, setpointKph: Double, grade: Double): Int {
        if (fit == null || measured <= 0) return 0
        val eq = measured + fit.k * (setpointKph - fit.zU) + fit.kg * (grade - fit.zG)
        return Math.round(eq).toInt().coerceAtLeast(1)
    }

    /**
     * The pulse [horizonSec] seconds from now, with the setpoint held, or 0
     * for "cannot say".
     *
     * Runs the chosen member's filters forward: first through the inputs it
     * has seen but not yet answered — the last θ seconds of belt — and then
     * on the setpoint for whatever of the horizon is left.
     */
    fun predictedAt(
        fit: HrModel.Fit?,
        measured: Int,
        setpointKph: Double,
        grade: Double,
        horizonSec: Int,
    ): Int {
        if (fit == null || measured <= 0) return 0
        val aUp = 1.0 - Math.exp(-1.0 / fit.tauUp)
        val aDown = 1.0 - Math.exp(-1.0 / fit.tauDown)
        var u = fit.zU
        var g = fit.zG
        for (i in 0 until Math.max(0, horizonSec)) {
            val ui = if (i < fit.pendingU.size) fit.pendingU[i] else setpointKph
            val gi = if (i < fit.pendingG.size) fit.pendingG[i] else grade
            u += (if (ui > u) aUp else aDown) * (ui - u)
            g += (if (gi > g) aUp else aDown) * (gi - g)
        }
        val at = measured + fit.k * (u - fit.zU) + fit.kg * (g - fit.zG)
        return Math.round(at).toInt().coerceAtLeast(1)
    }
}
