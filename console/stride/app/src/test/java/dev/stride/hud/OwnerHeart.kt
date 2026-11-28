package dev.stride.hud

import java.util.Random

/** Anything a zone loop can be closed around: a belt speed in, a watch
 *  reading out. */
interface Heart {
    /** Advance one 5 Hz frame and return what the watch reports. */
    fun step(kph: Double, grade: Double): Int
    /** The true, noiseless pulse. */
    val truth: Double
    /** The flat belt speed at which the heart would settle at [bpm], now. */
    fun kphFor(bpm: Double): Double
}

/**
 * The owner's heart, fitted to the run of 25 November 2026.
 *
 * That run was 1 min at 4.8 km/h, 31 min steady at 9.7 km/h, then a single
 * cut back to 4.8 for 5 min — no zone targeting, flat deck. Fitted to the
 * 30 s mean pulse at eleven points across it, this reproduces the run to
 * **0.7 bpm rms**. A single first-order heart cannot: the run has a fast
 * answer and a slow one, and a steady creep.
 *
 * - **Gain falls with speed.** 9.5 bpm per km/h up to 7 km/h — walks 1 and 2
 *   measured 8.6–10 — and **3 above it**. The fit was sharp on that: 2 or 4
 *   above 7 km/h doubled the error, 5 tripled it. The FitRec population
 *   study agrees on the shape (running K about half of walking).
 * - **Two speeds of answer.** Dead time θ 15 s, then a fast part (τ 25 s up,
 *   30 s down) and a slow part (τ 150 s). Below about 125 bpm the heart is
 *   all fast — walk 2's one-minute answers — and from 135 bpm up the slow
 *   part carries [slowShare] of the answer. After the run's 4.9 km/h cut the
 *   pulse was flat for ~20 s, fell 25 bpm in the next minute, then crept
 *   down another 8 over three.
 * - **Drift at running effort.** +0.6 bpm a minute while the pulse is over
 *   130 (the run measured 0.56–1.05 depending on the stretch, 3–4× the FitRec
 *   median), unwinding at 2 bpm a minute below it — without the unwinding the
 *   last minutes of the walk-down sat 6 bpm too high.
 *
 * Extrapolated, it is a guess: the run visited two speeds. It is the heart
 * the acceptance tests single out because it is the one measured, not
 * because it is certain.
 */
class OwnerHeart(
    val c: Double = 60.0,
    val kWalk: Double = 9.5,
    val kRun: Double = 3.0,
    val breakKph: Double = 7.0,
    val tauFastUp: Double = 25.0,
    val tauFastDown: Double = 30.0,
    val tauSlow: Double = 150.0,
    val theta: Double = 15.0,
    val slowShare: Double = 0.4,
    val driftPerMin: Double = 0.6,
    val unwindPerMin: Double = 2.0,
    val noiseSd: Double = 1.0,
    seed: Long = 1L,
) : Heart {
    companion object {
        /** A slower variant after walk 3 (24 Nov): the big cut there held
         *  ~40 s and then fell only 12 bpm in two minutes. */
        fun walk3(seed: Long = 1L) = OwnerHeart(
            theta = 25.0, slowShare = 0.6, tauSlow = 200.0, tauFastDown = 45.0, seed = seed,
        )

        /**
         * The heart of the 28 November run — the first on the level-off
         * controller — refitted open-loop to its real setpoints: 1.7 bpm rms.
         * Same structure and drift as the 25 Nov fit, but **running K 5**
         * (6 fits as well; 3 worst) and a baseline 12 bpm higher. The run's
         * small moves at running effort measured the running gain directly,
         * which 25 Nov's single speed could not. On this heart the controller
         * reproduces the real run almost move for move.
         */
        fun nov28(seed: Long = 1L) = OwnerHeart(c = 72.0, kRun = 5.0, theta = 25.0, seed = seed)

        /** The FitRec population's running gain (about 5 bpm per km/h)
         *  instead of the fitted 3: the corner where the stored K is least
         *  wrong at running effort. */
        fun fitrecGain(seed: Long = 1L) = OwnerHeart(kRun = 5.0, seed = seed)
    }

    private val rnd = Random(seed)
    private val dt = 0.2
    private val lag = Math.round(theta / dt).toInt()
    private val uQ = ArrayDeque<Double>()
    private var fast = 0.0
    private var slow = 0.0
    private var hr = 0.0
    private var drift = 0.0
    private var t = 0.0
    private var noise = 0.0
    private var noiseSec = -1L
    private var started = false

    /** Time ranges, in seconds, in which the strap reports nothing. */
    val dropouts = mutableListOf<ClosedFloatingPointRange<Double>>()

    override val truth: Double get() = hr

    /** Where the heart would settle at this speed, flat, with today's drift. */
    fun eqAt(kph: Double): Double =
        c + kWalk * Math.min(kph, breakKph) + kRun * Math.max(0.0, kph - breakKph) + drift

    override fun kphFor(bpm: Double): Double {
        val b = bpm - drift
        val atBreak = c + kWalk * breakKph
        return if (b <= atBreak) (b - c) / kWalk else breakKph + (b - atBreak) / kRun
    }

    /** Start from a pulse other than the settled one — the run's watch
     *  connected at 90 bpm, mid start-up. Call before the first step. */
    fun startAt(bpm: Double, kph: Double) {
        fast = bpm; slow = bpm; hr = bpm
        repeat(lag) { uQ.addLast(kph) }
        started = true
    }

    override fun step(kph: Double, grade: Double): Int {
        if (!started) startAt(eqAt(kph), kph)
        uQ.addLast(kph)
        val u = uQ.removeFirst()
        val eq = eqAt(u)
        val tf = if (eq > fast) tauFastUp else tauFastDown
        fast += (eq - fast) * (1.0 - Math.exp(-dt / tf))
        slow += (eq - slow) * (1.0 - Math.exp(-dt / tauSlow))
        val share = ((fast - 125.0) / 10.0).coerceIn(0.0, 1.0) * slowShare
        hr = (1.0 - share) * fast + share * slow
        drift = if (hr > 130.0) drift + driftPerMin * dt / 60.0
                else Math.max(0.0, drift - unwindPerMin * dt / 60.0)
        t += dt
        val s = Math.floor(t).toLong()
        if (s != noiseSec) { noiseSec = s; noise = rnd.nextGaussian() * noiseSd }
        if (dropouts.any { t in it }) return 0
        return Math.round(hr + noise).toInt()
    }
}
