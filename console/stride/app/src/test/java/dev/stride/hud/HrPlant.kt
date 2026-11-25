package dev.stride.hud

import java.util.Random

/**
 * A simulated heart, so a control loop can be tested in closed loop.
 *
 * `ZoneControlTest.walk()` feeds the controller a pulse that is a function of
 * time alone, which is fine for pinning the holds and the dwell but cannot
 * show the complaint this branch exists to fix: overshoot is a property of a
 * loop *and* a heart, and a script does not answer the belt. This does.
 *
 * First order plus dead time, the same structure [HrModel] assumes — on
 * purpose for phase 1, because the first question is whether the fit recovers
 * a heart that is the shape it believes in. Separate τ for speeding up and
 * slowing down, an incline term, watch-like noise held for a second at a time
 * (a watch reports about once a second, not five times), a slow cardiac drift,
 * and scripted dropouts.
 */
class HrPlant(
    val k: Double,
    val kg: Double,
    val tauUp: Double,
    val tauDown: Double,
    val theta: Double,
    /** Equilibrium pulse at a standstill on the flat, before drift. */
    val c: Double,
    val noiseSd: Double = 1.5,
    /** bpm per minute of walk. 0.15 is about nine beats an hour. */
    val driftPerMin: Double = 0.15,
    seed: Long = 1L,
) : Heart {
    companion object {
        /** c values put the middle of zone 3 on the test ladder (148 bpm)
         *  at roughly 7 km/h on the flat, a brisk walk, for every preset. */
        fun nominal(seed: Long = 1L) = HrPlant(8.0, 3.0, 45.0, 35.0, 10.0, 92.0, seed = seed)
        fun slow(seed: Long = 1L) = HrPlant(8.0, 3.0, 80.0, 60.0, 15.0, 92.0, seed = seed)
        fun fast(seed: Long = 1L) = HrPlant(8.0, 3.0, 25.0, 20.0, 5.0, 92.0, seed = seed)
        fun lowGain(seed: Long = 1L) = HrPlant(5.0, 2.0, 45.0, 35.0, 10.0, 113.0, seed = seed)
        fun highGain(seed: Long = 1L) = HrPlant(14.0, 5.0, 45.0, 35.0, 10.0, 50.0, seed = seed)
        /** The corner phase 2's acceptance tests single out. */
        fun slowHighGain(seed: Long = 1L) = HrPlant(14.0, 5.0, 80.0, 60.0, 15.0, 50.0, seed = seed)

        /**
         * The heart that reproduces the owner's complaint of 24 November 2026.
         *
         * The textbook heart (τ 45 s, θ 10 s) does *not*: the phase 3 loop
         * closed around [nominal] overshoots the speed by about half a km/h
         * and stays under the zone's ceiling, which matches the 23 September
         * walk ("no overshoot reported") and not the later complaint. A sweep
         * of τ and θ found the complaint appears from τ ≈ 90 s and θ ≈ 20 s
         * upwards — 1.3–2.5 km/h past what the zone needs, and the pulse
         * through the top. That is a believable real heart: a watch smooths
         * the pulse it broadcasts, which adds lag, and above an easy walk the
         * heart has a slow component that a single τ of 45 s does not model.
         * So this is the "before" heart, and the one phase 2 must fix.
         */
        fun sluggish(seed: Long = 1L) = HrPlant(8.0, 3.0, 120.0, 90.0, 20.0, 92.0, seed = seed)

        fun presets(): List<Pair<String, HrPlant>> = listOf(
            "nominal" to nominal(), "slow" to slow(), "fast" to fast(),
            "lowGain" to lowGain(), "highGain" to highGain(), "sluggish" to sluggish(),
        )
    }

    private val rnd = Random(seed)
    private val dt = 0.2
    private val lag = Math.round(theta / dt).toInt()
    private val uQ = ArrayDeque<Double>()
    private val gQ = ArrayDeque<Double>()
    private var hr = 0.0
    private var t = 0.0
    private var noise = 0.0
    private var noiseSec = -1L
    private var started = false

    /** Time ranges, in seconds, in which the strap reports nothing. */
    val dropouts = mutableListOf<ClosedFloatingPointRange<Double>>()

    /** The true, noiseless pulse. */
    override val truth: Double get() = hr

    /** Where the heart would settle at this speed and grade, now. */
    fun eqAt(kph: Double, grade: Double): Double =
        c + driftPerMin * t / 60.0 + k * kph + kg * grade

    /** The belt speed at which the heart would settle at [bpm], flat. */
    override fun kphFor(bpm: Double): Double = (bpm - c - driftPerMin * t / 60.0) / k

    /**
     * Advance one 5 Hz frame at this speed and grade, and return what the
     * watch reports: a whole bpm, or 0 inside a dropout.
     */
    override fun step(kph: Double, grade: Double): Int {
        if (!started) {
            hr = eqAt(kph, grade)
            repeat(lag) { uQ.addLast(kph); gQ.addLast(grade) }
            started = true
        }
        uQ.addLast(kph); gQ.addLast(grade)
        val u = uQ.removeFirst()
        val g = gQ.removeFirst()
        val eq = eqAt(u, g)
        val tau = if (eq > hr) tauUp else tauDown
        hr += (eq - hr) * (1.0 - Math.exp(-dt / tau))
        t += dt
        val s = Math.floor(t).toLong()
        if (s != noiseSec) { noiseSec = s; noise = rnd.nextGaussian() * noiseSd }
        if (dropouts.any { t in it }) return 0
        return Math.round(hr + noise).toInt()
    }
}
