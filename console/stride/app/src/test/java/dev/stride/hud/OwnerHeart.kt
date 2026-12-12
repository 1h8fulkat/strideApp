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
    /** bpm per % grade at steady state. 0 by default, because every fit
     *  above was to a flat deck and says nothing about it; the route
     *  simulations for phase 4 of `heart-rate-zones` sweep it. Delayed by the
     *  same dead time as speed. */
    val kg: Double = 0.0,
    /** bpm per % grade per km/h: a hill whose cost scales with the speed it
     *  is climbed at, as in the ACSM equations (running 0.9 S G, walking
     *  1.8 S G). Added to [kg]; 0 by default. */
    val kgPerKph: Double = 0.0,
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

        /**
         * The owner's heart refitted jointly to five zone sessions: the 28 Nov
         * run and gate walk, and the zone 4 runs of 30 Nov, 3 Dec and 4 Dec.
         * One heart shared by all five (gains, dead time, slow part), each
         * day with its own baseline and drift: **1.53 bpm rms**, 1.26–1.42
         * on the December runs.
         *
         * **Running K 8.1, not 5.** The 28 Nov refit held the slow part at
         * τ 150 s and a 0.4 share; freed, it comes back slower (τ 286 s,
         * share 0.47), and the gain that best explains five sessions is 8–9.
         * K 5 is clearly worse on every run (2.0 rms overall), the 28 Nov run
         * included. The two trade against each other: within the loop's
         * 100–180 s wait a slow tail delivers only part of K, so a heart with
         * K 8 and a long tail looks like K 5–6 over a couple of minutes, and
         * the rest arrives later, with the drift, as the run's steady stream
         * of downward trims. Walking K 9.4 agrees with the stored 9.6.
         *
         * [c] and [driftPerMin] default to 4 Dec (60, 0.64). The others: 30
         * Nov 53.9 / 0.70, 3 Dec 55.5 / 0.83, 28 Nov 65.6 / 0.42.
         */
        fun dec(c: Double = 60.0, drift: Double = 0.64, kg: Double = 0.0, seed: Long = 1L, kgPerKph: Double = 0.0) = OwnerHeart(
            c = c, kWalk = 9.4, kRun = 8.1, theta = 23.0, slowShare = 0.47, tauSlow = 286.0,
            driftPerMin = drift, kg = kg, kgPerKph = kgPerKph, seed = seed,
        )

        /**
         * The owner's heart refitted jointly to six zone 4 runs: the three
         * flat December runs (30 Nov, 3 Dec, 4 Dec) and the three route runs
         * paced with the grade (Hilly 5k 5 Dec, Rail trail 7 Dec, Hilly 5k 11
         * Dec). Shared heart, per-day baseline and drift, scored on the 1 Hz
         * watch readings from 90 s: **1.4–1.9 bpm rms per run**.
         *
         * **Hill cost 0.40 bpm per % per km/h** (speed-scaled, the same up and
         * down), against the console's learned 0.52 and the textbook 0.35.
         * The rms is flat from 0.35 to 0.45 and 4 % worse at 0.52, whether
         * the running K is free or pinned at the console's 7.2. Fitted up and
         * down apart, climbs came back cheaper than descents (0.23 / 0.56),
         * which no physiology supports; on a paced run the belt speeds up
         * exactly as the deck tips down, so the two halves are hard to tell
         * apart, and the split gained only 0.06 bpm rms. Kept symmetric.
         *
         * **Running K 6.8**, θ 23 s, slow share 0.67, slow τ 197 s. Lower
         * than [dec]'s 8.1 with a shorter tail — the same trade as before:
         * within the loop's wait both deliver about the same bpm per km/h.
         * Walking K held at 9.4 and the fast τ at 25/30 s, as in [dec].
         *
         * Baselines and drift by day: 30 Nov 58.9 / 0.71, 3 Dec 60.1 / 0.82,
         * 4 Dec 65.0 / 0.57, 5 Dec 66.4 / 0.36, 7 Dec 54.5 / 0.89, 11 Dec
         * 63.3 / 0.62. [c] and [drift] default to 11 Dec.
         */
        fun routes(c: Double = 63.3, drift: Double = 0.62, seed: Long = 1L, kgPerKph: Double = 0.40) = OwnerHeart(
            c = c, kWalk = 9.4, kRun = 6.8, theta = 23.0, slowShare = 0.67, tauSlow = 197.0,
            driftPerMin = drift, kgPerKph = kgPerKph, seed = seed,
        )

        /** The FitRec population's running gain (about 5 bpm per km/h)
         *  instead of the fitted 3: the corner where the stored K is least
         *  wrong at running effort. */
        fun fitrecGain(seed: Long = 1L) = OwnerHeart(kRun = 5.0, seed = seed)
    }

    private val rnd = Random(seed)
    private val dt = 0.2
    private val lag = Math.round(theta / dt).toInt()
    private val uQ = ArrayDeque<Double>()
    private val gQ = ArrayDeque<Double>()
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
        repeat(lag) { uQ.addLast(kph); gQ.addLast(0.0) }
        started = true
    }

    override fun step(kph: Double, grade: Double): Int {
        if (!started) startAt(eqAt(kph), kph)
        uQ.addLast(kph)
        gQ.addLast(grade)
        val u = uQ.removeFirst()
        val g = gQ.removeFirst()
        val eq = eqAt(u) + kg * g + kgPerKph * u * g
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
