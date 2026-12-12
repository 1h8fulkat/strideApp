package dev.stride.hud

/**
 * A model of one walker's heart, learned on the console while they walk.
 *
 * Phase 1 of the predictive-control design notes. Nothing in here moves
 * the belt: the model is fed on every walk with a pulse and watched in the
 * log, and phase 2 is where [ZoneControl] starts asking it questions. It is
 * pure — no Android, no clock, no Settings — so every claim below is reachable
 * from `HrModelTest` through the simulated heart in `HrPlant`.
 *
 * ## The model
 *
 * A heart that answers a change of belt speed after a delay, first-order,
 * with incline as a second input:
 *
 *     HR(t) = K·zᵤ(t) + Kg·z_g(t) + c
 *     zᵤ[k+1] = zᵤ[k] + α·(kph[k−θ] − zᵤ[k])     α = 1 − e^(−1/τ)
 *
 * with a separate τ for the heart speeding up and slowing down, and the same
 * filter on grade. That is exactly the plan's
 * `HR[k+1] = a·HR[k] + b·kph[k−d] + g·grade[k−d] + c`, rearranged: a = e^(−1/τ)
 * and b = K·(1−a).
 *
 * ## Why a bank of filters rather than one RLS over a and b
 *
 * The plan as written fits `a` and `b` directly by recursive least squares
 * on the pulse's own last value. That is the textbook form and it is biased
 * in exactly the case this console is in: `a` sits near 0.98 (τ≈45 s at
 * 1 Hz), and the pulse it regresses on carries ±3 bpm of watch noise, so the
 * fit drags `a` down and reports a heart far quicker than the real one. A
 * quicker heart is the dangerous mistake for phase 2 — it is the belief that
 * the last move has already shown when it has not, which is the step-stacking
 * this whole branch exists to remove.
 *
 * So the poles are not fitted, they are *enumerated*. Every combination of
 * τ_up, τ_down and θ on a short grid runs its own pair of filters over the
 * speed and grade history, and inside each one the model is linear in K, Kg
 * and c — three numbers RLS fits without bias, because the noise is only on
 * the pulse being explained and never on what explains it. The member whose
 * a-priori prediction error has been lowest supplies τ and θ. That is the
 * plan's "bank of fits at d ∈ {0, 5 … 25}", extended across τ as well. It is
 * about 700 tiny 3×3 fits once a second, which is nothing.
 *
 * It also makes a dropout free: the filters are driven by the belt, which is
 * always known, so a strap that goes quiet for a minute leaves every member
 * exactly where the speed history says it should be. Only the learning
 * pauses.
 *
 * ## What is kept and what is not
 *
 * K, Kg, τ_up, τ_down and θ are the walker's and are merged into their
 * stored model at the end of a walk — see [endOfWalk]. c is today: fitness,
 * fatigue, coffee, the drift of a long walk. It is re-learned every run and
 * never stored, and the forgetting factor exists so that cardiac drift lands
 * in c rather than being mistaken for a change in gain.
 */
class HrModel(
    val prior: Stored = Stored.PRIOR,
    /**
     * The walker was standing still before the first sample: seed the speed
     * history at 0 rather than at the first speed seen.
     *
     * Every walk on the console starts from a stopped belt, but the model is
     * created on the first *moving* frame, which already carries the walking
     * pace. Seeded there, it believes the pulse is already where that pace
     * puts it, and spends the start-up climb explaining the gap away — into
     * c, into drift, and into the first change of pace after it. The first
     * owner walk came back with K 13.7 that way. Seeded at rest, the climb is
     * the response the model expects. Only the first seeding: a gap that
     * re-seats the filters mid-walk re-seats them where the belt is.
     */
    fromRest: Boolean = false,
) {
    private var seedFromRest = fromRest


    companion object {
        // Priors for a walker the console knows nothing about. Textbook
        // figures for walking pace, and deliberately middling: the point is
        // that the first prediction a new walker sees is sensible, not right.
        const val PRIOR_K = 8.0
        const val PRIOR_KG = 3.0
        const val PRIOR_TAU = 45.0
        const val PRIOR_THETA = 10.0

        // What is believed. A fit outside these is discarded rather than
        // clamped into use — a clamped estimate is a number nobody measured.
        const val K_MIN = 3.0
        const val K_MAX = 20.0
        const val KG_MIN = 0.0
        const val KG_MAX = 12.0

        /**
         * The textbook running hill cost, bpm per % grade per km/h: what a
         * hill adds to the pulse scales with the speed it is climbed at (the
         * ACSM running equation's grade term is 0.9 × speed × grade, against
         * 0.2 × speed on the flat). 0.35 is that ratio on the owner's running
         * K: about 3.8 bpm per % at 11 km/h. Used by [HillPace] until two
         * running route walks have taught the walker's own — see
         * [Stored.kgsRun].
         */
        const val PRIOR_KGS_RUN = 0.35
        const val KGS_MAX = 1.5
        const val TAU_MIN = 15.0
        const val TAU_MAX = 150.0
        const val THETA_MAX = 25

        /** RLS forgetting at 1 Hz: an effective memory of about 200 learning
         *  seconds, so a slow drift ends up in c instead of in K. */
        const val LAMBDA = 0.995

        /** How long the residual that picks τ and θ remembers. Longer than
         *  the fit's own memory, so the choice does not flap with each step. */
        const val SELECT_LAMBDA = 0.999

        /**
         * The belt must have been moving at least this long, *and* the pulse
         * must have levelled off — see [PLATEAU_BPM] — before anything counts.
         *
         * The start of a walk is a step from standing to walking, and the
         * heart's answer to that is not the linear one this model describes.
         * This was 60 s until the first owner walk, 24 November 2026: the
         * pulse went 76 → 102 and was still climbing at two and a half
         * minutes, the first change of pace landed on top of that climb, and
         * the fit credited the step with the start-up's beats — K 13.7, and an
         * `eq` of 135 for a step that settled at 124. A fixed minute is right
         * for a textbook heart and wrong for this one, so the gate now waits
         * for the heart rather than for the clock.
         */
        const val SETTLE_SEC = 180

        /** Settled regardless after this long moving, so a heart that never
         *  quite levels — drift, a long slow start — still gets learned. */
        const val SETTLE_MAX_SEC = 360

        /** Level enough: the last 30 s mean within this of the 30 s before
         *  it. Cardiac drift is a fraction of a beat in that time; a start-up
         *  climb still under way is several. */
        const val PLATEAU_BPM = 2.0
        private const val PLATEAU_HALF_SEC = 30
        private const val PLATEAU_MIN_READINGS = 20

        /** How long after a change of speed or grade the pulse is still
         *  answering it, and therefore still teaching anything about the gain
         *  or the lag. A long steady stretch teaches nothing about K, and RLS
         *  fed nothing but a constant input winds itself up. */
        const val EXCITE_SEC = 180

        /** Learning seconds a change needs behind it before it counts as an
         *  event. Changes inside that window merge: a run of SPEED+ presses is
         *  one thing the heart was asked to answer, not ten. */
        const val CREDIT_SEC = 30

        /** Smallest change of the 1 s mean that is a change. Under the zone
         *  loop's 0.2 km/h step, over the belt's own jitter. */
        const val SPEED_EVENT_KPH = 0.15
        const val GRADE_EVENT_PCT = 0.5

        /** Below this many events a walk is not merged into the stored model. */
        const val MIN_EVENTS = 3

        /**
         * The belt speed at and above which a learning second, and an event,
         * teach the walker's running K rather than their walking K.
         *
         * One K does not describe one heart across a walk and a run. The
         * owner's 25 Nov run fitted 9.5 bpm per km/h below 7 km/h and 3 above;
         * on the 28 Nov gate walk the in-walk K read 9.1–9.8 at 6.6 km/h and
         * 6.6–7.9 at 7.2–8.0; the 28 Nov run's averaged K was 4.8. Merged
         * into one number, every run dragged the walking K down (simulated:
         * 9.6 to 7.4 over five runs and three walks). The owner chose 7.0
         * (28 Nov 2026); it is the 25 Nov fit's break and about where walking
         * turns into running.
         */
        const val RUN_KPH = 7.0

        /** Learning seconds before the bank's choice is believed over the prior. */
        const val MIN_UPDATES = 60

        /**
         * The ceiling on accumulated confidence, in events.
         *
         * Without one the stored model would freeze: after a year of walks,
         * one more walk would be a rounding error against it, and a walker
         * who got fitter — whose K genuinely fell — would never see the
         * console notice. Capped here, every qualifying walk is still worth at
         * least an eighth of the answer.
         */
        const val CONF_CAP = 20.0

        /** Per-second pulse noise the watch is assumed to have, bpm. Sets the
         *  scale of the prior and the yardstick a walk's fit quality is read
         *  against. */
        const val NOISE_SD = 1.5

        /** How hard c is nudged towards the pulse in a steady stretch, per
         *  second. About a minute's time constant: it follows drift and does
         *  not chase noise. */
        private const val C_NUDGE = 0.02

        private const val PRIOR_K_SD = 4.0
        private const val PRIOR_KG_SD = 2.0
        private const val PRIOR_C_SD = 30.0

        /**
         * Prior spread of the drift term, bpm per minute.
         *
         * Cardiac drift is real — a steady walk creeps up something like
         * five to fifteen beats an hour — and without a term for it the fit
         * found somewhere else to put it. Against a simulated heart that
         * drifted 0.15 bpm/min, every preset came back with τ_up and θ short:
         * 40 for 45, 68 for 80, 88 for 120. The noiseless, driftless heart was
         * recovered exactly on the grid, and so was a noisy one with no drift,
         * so it was the drift and only the drift. A τ that is too short is the
         * dangerous direction for phase 2 — it believes the last move has
         * shown when it has not — so the trend is modelled rather than
         * tolerated. Like c it is today's, and never stored.
         */
        private const val PRIOR_DRIFT_SD = 0.5

        /** Parameters per member: K, Kg, c, drift. */
        private const val NP = 4

        /** τ candidates, roughly geometric across the bounds. The walker's
         *  own stored τ_up and τ_down are added to these. */
        private val BASE_TAUS = doubleArrayOf(15.0, 22.0, 30.0, 40.0, 52.0, 68.0, 88.0, 115.0, 150.0)
        private val BASE_THETAS = intArrayOf(0, 5, 10, 15, 20, 25)

        /** History kept for the longest dead time and the plateau check's
         *  two 30 s halves, with room. */
        private const val RING = 64

        /** A gap in the samples longer than this re-seats the filters rather
         *  than replaying it. */
        private const val MAX_GAP_SEC = 30

        /**
         * Merge a walk into what the console already knew about this walker.
         *
         * Returns the new stored model, or null for "nothing to keep": a
         * guest, whom the console must not remember — tapping GUEST is not
         * agreeing to be modelled — or a walk with fewer than [MIN_EVENTS]
         * changes of pace behind its estimate. Except: a running hill cost
         * fitted against the stored gains ([Estimate.hillFromFit]) is merged
         * on its own gate even when the rest of the walk is refused, and
         * weighted by its own events, not the bank's fit (11 Dec 2026).
         *
         * A weighted average. The walk is weighted by its events and by how
         * well it fitted, the stored model by its accumulated confidence, and
         * each parameter only by the events that could teach it: a walk with no
         * hill in it says nothing about Kg, and a walk that never slowed down
         * says nothing about τ_down, so neither moves them.
         *
         * K is merged from the walk's time-averaged K, not the end-of-walk
         * value (28 Nov 2026), and separately for walking and running speeds
         * — see [RUN_KPH]: each is moved only by a walk that spent learning
         * time at its speeds, so a run leaves the walking K alone. τ and θ
         * still take the end of the walk; the controller does not use them.
         *
         * A walk with too few changes of speed but [MIN_EVENTS] changes of
         * grade — a route walked at one pace — merges Kg and nothing else,
         * and does not count towards [Stored.walks], which is what earns the
         * full move cap: it has taught nothing about K.
         */
        fun endOfWalk(stored: Stored, est: Estimate, guest: Boolean): Stored? {
            if (guest) return null
            // The running hill cost fitted against the stored gains stands on
            // its own gate, whatever the bank's fit came to. On a run paced to
            // the grade the bank still moves its K on the loop's own changes
            // and its Kg whenever a level stretch lets the pacing lapse, so its
            // members wander — K −11 to 14 on simulated Rail trail runs — and an
            // out-of-bounds best member threw the whole walk away, the hill
            // lesson with it: 5 of 16 simulated Rail trail runs, 6 of 16 with the
            // owner's finishing keys of 7 Dec (`ZoneRouteReplayTest`). That
            // fit does not wander, and the bank's rms says nothing about it,
            // so it is weighted by its own events alone.
            val hillOk = est.hillFromFit && est.gradeRunEvents >= MIN_EVENTS &&
                est.kgsRunSecs >= MIN_UPDATES && est.kgsRun in 0.0..KGS_MAX
            val speedOk = est.events >= MIN_EVENTS
            val gradeOk = est.gradeEvents >= MIN_EVENTS
            if (!est.learned || (!speedOk && !gradeOk)) {
                if (!hillOk) return null
                val c = Math.min(stored.confGradeRun, CONF_CAP)
                val w = est.gradeRunEvents.toDouble()
                return stored.copy(
                    kgsRun = if (stored.kgsRun > 0.0) (stored.kgsRun * c + est.kgsRun * w) / (c + w) else est.kgsRun,
                    confGradeRun = Math.min(c + w, CONF_CAP),
                    gradeRunWalks = stored.gradeRunWalks + 1,
                    // Counted as a walk with hills, as the settings row reads
                    // it; the bank's Kg is not moved.
                    gradeWalks = stored.gradeWalks + 1,
                )
            }
            val q = quality(est.rms)
            fun mix(old: Double, new: Double, wOld: Double, wNew: Double) =
                if (wNew <= 0.0) old else (old * wOld + new * wNew) / (wOld + wNew)
            // A route walked at one speed teaches the incline gain and nothing
            // about speed; its τ and θ came back wrong in simulation (θ 5 on
            // every preset), so K, τ and θ are left as they were.
            val wK = if (speedOk) est.events * q else 0.0
            val wUp = if (speedOk) est.upEvents * q else 0.0
            val wDown = if (speedOk) est.downEvents * q else 0.0
            val wWalk = if (speedOk && est.walkSecs >= MIN_UPDATES) est.walkEvents * q else 0.0
            val wRun = if (speedOk && est.runSecs >= MIN_UPDATES) est.runEvents * q else 0.0
            val wG = est.gradeEvents * q
            val wGR = when {
                hillOk -> est.gradeRunEvents.toDouble()
                !est.hillFromFit && est.gradeRunEvents >= MIN_EVENTS && est.kgsRunSecs >= MIN_UPDATES &&
                    est.kgsRun in 0.0..KGS_MAX -> est.gradeRunEvents * q
                else -> 0.0
            }
            val cGR = Math.min(stored.confGradeRun, CONF_CAP)
            val cK = Math.min(stored.conf, CONF_CAP)
            val cRun = Math.min(stored.confRun, CONF_CAP)
            val cUp = Math.min(stored.confUp, CONF_CAP)
            val cDown = Math.min(stored.confDown, CONF_CAP)
            val cG = Math.min(stored.confGrade, CONF_CAP)
            return Stored(
                k = mix(stored.k, est.kAvgWalk, cK, wWalk),
                // An unlearned running K (0) is replaced outright, not averaged with 0.
                kRun = if (wRun > 0.0) mix(stored.kRun, est.kAvgRun, if (stored.kRun > 0.0) cRun else 0.0, wRun) else stored.kRun,
                kg = mix(stored.kg, est.kg, cG, wG),
                tauUp = mix(stored.tauUp, est.tauUp, cUp, wUp),
                tauDown = mix(stored.tauDown, est.tauDown, cDown, wDown),
                theta = mix(stored.theta, est.theta, cK, wK),
                walks = stored.walks + (if (speedOk) 1 else 0),
                runWalks = stored.runWalks + (if (wRun > 0.0) 1 else 0),
                conf = Math.min(cK + wWalk, CONF_CAP),
                confRun = Math.min(cRun + wRun, CONF_CAP),
                confUp = Math.min(cUp + wUp, CONF_CAP),
                confDown = Math.min(cDown + wDown, CONF_CAP),
                confGrade = Math.min(cG + wG, CONF_CAP),
                gradeWalks = stored.gradeWalks + (if (wG > 0.0) 1 else 0),
                // An unlearned running hill cost (0) is replaced, not averaged with 0.
                kgsRun = if (wGR > 0.0) mix(stored.kgsRun, est.kgsRun, if (stored.kgsRun > 0.0) cGR else 0.0, wGR) else stored.kgsRun,
                confGradeRun = Math.min(cGR + wGR, CONF_CAP),
                gradeRunWalks = stored.gradeRunWalks + (if (wGR > 0.0) 1 else 0),
            )
        }

        /** 1 for a fit as clean as the watch allows, down to a quarter for one
         *  that explained the pulse badly — a strap on loose, a walker who
         *  stopped to answer the door. */
        fun quality(rms: Double): Double {
            if (rms <= 0.0) return 1.0
            val r = (2.0 * NOISE_SD) / rms
            return (r * r).coerceIn(0.25, 1.0)
        }
    }

    /**
     * What the console keeps about one walker's heart, between walks.
     *
     * A summary, not a time series: five numbers and how much they are
     * believed. The decision that the heart-rate trace stays in memory and is
     * never written down is untouched by this.
     */
    data class Stored(
        val k: Double = PRIOR_K,
        val kg: Double = PRIOR_KG,
        val tauUp: Double = PRIOR_TAU,
        val tauDown: Double = PRIOR_TAU,
        val theta: Double = PRIOR_THETA,
        /** Walks merged in. What the settings page says "learned from". */
        val walks: Int = 0,
        /** Accumulated confidence, in events, for K and θ ... */
        val conf: Double = 0.0,
        /** ... for τ_up ... */
        val confUp: Double = 0.0,
        /** ... for τ_down ... */
        val confDown: Double = 0.0,
        /** ... and for Kg. */
        val confGrade: Double = 0.0,
        /** bpm per km/h at or above [RUN_KPH]; 0 for "not learned", when the
         *  walking [k] stands in for it. [k] is the walking K. */
        val kRun: Double = 0.0,
        val confRun: Double = 0.0,
        /** Walks that taught [kRun]. */
        val runWalks: Int = 0,
        /** Walks that taught [kg]. */
        val gradeWalks: Int = 0,
        /** bpm per % grade per km/h at running speed (Kg ÷ belt speed, from
         *  seconds when only the grade was teaching); 0 for "not learned",
         *  when [PRIOR_KGS_RUN] stands in. Sizes [HillPace]. */
        val kgsRun: Double = 0.0,
        val confGradeRun: Double = 0.0,
        /** Walks that taught [kgsRun]. */
        val gradeRunWalks: Int = 0,
    ) {
        /** Inside the bounds this class believes. A stored model that is not —
         *  hand-edited preferences, a future version's wider range — is
         *  ignored in favour of the textbook prior rather than trusted. */
        fun sane(): Boolean =
            k in K_MIN..K_MAX && kg in KG_MIN..KG_MAX &&
                (kRun == 0.0 || kRun in K_MIN..K_MAX) &&
                (kgsRun == 0.0 || kgsRun in 0.0..KGS_MAX) &&
                tauUp in TAU_MIN..TAU_MAX && tauDown in TAU_MIN..TAU_MAX &&
                theta >= 0.0 && theta <= THETA_MAX

        companion object {
            val PRIOR = Stored()
        }
    }

    /** The walk's current answer, in the stored model's terms. */
    class Estimate(
        val k: Double,
        val kg: Double,
        val tauUp: Double,
        val tauDown: Double,
        val theta: Double,
        /** Changes of speed or grade with the pulse behind them. */
        val events: Int,
        val upEvents: Int,
        val downEvents: Int,
        val gradeEvents: Int,
        /** RMS a-priori error of the chosen member, bpm. */
        val rms: Double,
        /** False while the answer is still the prior's. */
        val learned: Boolean,
        /**
         * The believed K averaged over every learning second it was believed,
         * weighted towards the later ones, or [k] when it never was. What
         * [endOfWalk] merges.
         *
         * The end-of-walk K is wherever the bank's choice last landed, and
         * the choice flaps: on 28 Nov 2026 it read 3.1–10.6 through the run
         * (mean 5.3) and the last sample, taken in the cool-down, was 10.6.
         */
        val kAvg: Double = k,
        /** [kAvg] split by belt speed at [RUN_KPH], counted only over seconds
         *  a change of *speed* was still teaching, with the learning seconds
         *  and events behind each. What [endOfWalk] merges. */
        val kAvgWalk: Double = kAvg,
        val kAvgRun: Double = kAvg,
        val walkSecs: Int = MIN_UPDATES,
        val runSecs: Int = 0,
        val walkEvents: Int = events,
        val runEvents: Int = 0,
        /** Kg ÷ belt speed averaged over seconds at running speed when only
         *  the grade was teaching, with the seconds and grade events behind
         *  it — see [Stored.kgsRun]. */
        val kgsRun: Double = 0.0,
        val kgsRunSecs: Int = 0,
        val gradeRunEvents: Int = 0,
        /** Whether [kgsRun] came from the fit against the stored gains
         *  (`hillFit`) rather than from the bank, so that it stands whatever
         *  the bank's own fit came to — see [endOfWalk]. */
        val hillFromFit: Boolean = false,
    )

    /**
     * Everything [HrPredictor] needs to run the chosen member forward: its
     * parameters, its filter states, and the inputs it has seen but not yet
     * answered — the last θ seconds of belt, oldest first.
     */
    class Fit(
        val k: Double,
        val kg: Double,
        val c: Double,
        val tauUp: Double,
        val tauDown: Double,
        val theta: Int,
        val zU: Double,
        val zG: Double,
        val pendingU: DoubleArray,
        val pendingG: DoubleArray,
    )

    // --- the bank -------------------------------------------------------------

    private val p0K: Double
    private val p0Kg: Double
    private val p0C: Double

    private val n: Int
    private val tauUpOf: DoubleArray
    private val tauDownOf: DoubleArray
    private val thetaOf: IntArray
    private val aUp: DoubleArray
    private val aDown: DoubleArray
    private val zu: DoubleArray
    private val zg: DoubleArray
    /** K, Kg, c, drift per member — [NP] apiece. */
    private val th: DoubleArray
    /** NP×NP covariance per member, row-major. */
    private val cov: DoubleArray
    private val res: DoubleArray
    /** Variance caps, one per parameter — see [antiWindup]. */
    private val caps: DoubleArray

    // Scratch for the update, so a second of learning allocates nothing.
    private val phi = DoubleArray(NP)
    private val q = DoubleArray(NP)
    private val gain = DoubleArray(NP)

    init {
        val base = if (prior.sane()) prior else Stored.PRIOR
        val noiseVar = NOISE_SD * NOISE_SD
        // A walker the console has learned is held to their own numbers more
        // tightly than a stranger is held to the textbook's.
        p0K = PRIOR_K_SD * PRIOR_K_SD / (1.0 + base.conf / 3.0) / noiseVar
        p0Kg = PRIOR_KG_SD * PRIOR_KG_SD / (1.0 + base.confGrade / 3.0) / noiseVar
        p0C = PRIOR_C_SD * PRIOR_C_SD / noiseVar

        val tausU = (BASE_TAUS.toList() + base.tauUp).distinct()
        val tausD = (BASE_TAUS.toList() + base.tauDown).distinct()
        val thetaPrior = Math.round(base.theta).toInt().coerceIn(0, THETA_MAX)
        val thetas = (BASE_THETAS.toList() + thetaPrior).distinct()

        // Sorted by distance from the prior, so member 0 *is* the prior and
        // so that exact ties — every τ_down on a walk that never slowed down
        // predicts identically — fall to whichever is closest to what was
        // already believed rather than to whichever the loop met first.
        class M(val tu: Double, val td: Double, val d: Int, val dist: Double)
        val ms = mutableListOf<M>()
        for (tu in tausU) for (td in tausD) for (d in thetas) {
            val dist = Math.abs(Math.log(tu / base.tauUp)) +
                Math.abs(Math.log(td / base.tauDown)) +
                Math.abs(d - base.theta) / 10.0
            ms += M(tu, td, d, dist)
        }
        ms.sortBy { it.dist }

        n = ms.size
        tauUpOf = DoubleArray(n) { ms[it].tu }
        tauDownOf = DoubleArray(n) { ms[it].td }
        thetaOf = IntArray(n) { ms[it].d }
        aUp = DoubleArray(n) { 1.0 - Math.exp(-1.0 / ms[it].tu) }
        aDown = DoubleArray(n) { 1.0 - Math.exp(-1.0 / ms[it].td) }
        zu = DoubleArray(n)
        zg = DoubleArray(n)
        th = DoubleArray(n * NP)
        cov = DoubleArray(n * NP * NP)
        res = DoubleArray(n)
        caps = doubleArrayOf(p0K, p0Kg, p0C, PRIOR_DRIFT_SD * PRIOR_DRIFT_SD / noiseVar)
        for (m in 0 until n) {
            th[m * NP] = base.k
            th[m * NP + 1] = base.kg
            for (i in 0 until NP) cov[m * NP * NP + i * NP + i] = caps[i]
        }
    }

    // --- the 1 Hz history -------------------------------------------------------

    private val uHist = DoubleArray(RING)
    private val gHist = DoubleArray(RING)
    private val hrHist = DoubleArray(RING)
    private var sec = 0L            // seconds processed
    private var started = false
    private var cReady = false

    // The second currently being binned out of the 5 Hz poll.
    private var binSec = Long.MIN_VALUE
    private var binU = 0.0
    private var binG = 0.0
    private var binE = 0.0
    private var binN = 0
    private var binHr = 0.0
    private var binHrN = 0
    private var binMoving = true

    private var movingSecs = 0
    private var uRef = 0.0
    private var gRef = 0.0
    private var excitedUntil = -1L
    private var updates = 0

    /** Weighted sum and total weight of the believed member's K over the
     *  learning seconds — see [Estimate.kAvg]. */
    private var kSum = 0.0
    private var kW = 0.0
    private var kSumWalk = 0.0
    private var kWWalk = 0.0
    private var kSumRun = 0.0
    private var kWRun = 0.0
    private var walkSecs = 0
    private var runSecs = 0
    private var walkEvents = 0
    private var runEvents = 0
    private var speedExcitedUntil = -1L
    private var gradeExcitedUntil = -1L
    /** Until when the belt has recently been paced to the grade (the belt
     *  and the flat speed apart) — see the turn-taking in [step]. */
    private var pacedUntil = -1L
    private var kgsSum = 0.0
    private var kgsW = 0.0

    /*
     * The running hill cost, fitted against the walker's *stored* gains.
     *
     * While the belt is paced to the grade the hill is mostly cancelled by
     * design, and what is left to learn from is the mismatch between the
     * hill cost the pace was sized by and the heart's own. Read through the
     * bank, that mismatch lands on whatever K the bank holds at the moment,
     * and the bank's K wanders over a run (7.3–11 on simulated zone 4 route
     * runs against a true 8.1): the hill cost came back 0.14–0.35 against a
     * true 0.2. So a walker whose running K is already learned (two runs)
     * gets this fit instead: pulse minus the stored two-slope K's share,
     * regressed on speed × grade, both through the stored dynamics (the
     * bank's member 0), with its own baseline and drift. Learns only at
     * running speed, while only the grade is teaching.
     */
    private val hillFit: Boolean
    private val hillKWalk: Double
    private val hillKRun: Double
    private var zU0 = 0.0
    private var zUG0 = 0.0
    private val hTh = DoubleArray(3)
    private val hP = DoubleArray(9)
    private val hPhi = DoubleArray(3)
    private val hQ = DoubleArray(3)
    private var hReady = false
    private var hUpdates = 0
    private var hSum = 0.0
    private var hW = 0.0

    init {
        val b0 = if (prior.sane()) prior else Stored.PRIOR
        hillFit = b0.kRun > 0.0 && b0.runWalks >= ZoneControl.CONFIDENT_WALKS
        hillKWalk = b0.k
        hillKRun = if (b0.kRun > 0.0) b0.kRun else b0.k
        hTh[0] = if (b0.kgsRun > 0.0) b0.kgsRun else PRIOR_KGS_RUN
        val nv = NOISE_SD * NOISE_SD
        hP[0] = 0.3 * 0.3 / (1.0 + b0.confGradeRun / 3.0) / nv
        hP[4] = PRIOR_C_SD * PRIOR_C_SD / nv
        hP[8] = PRIOR_DRIFT_SD * PRIOR_DRIFT_SD / nv
    }

    private var kgsRunSecs = 0
    private var gradeRunEvents = 0

    private var pendingUp = false
    private var pendingDown = false
    private var pendingGrade = false
    private var pendingCredit = 0

    var events = 0
        private set
    var upEvents = 0
        private set
    var downEvents = 0
        private set
    var gradeEvents = 0
        private set

    /**
     * One frame of the poll loop.
     *
     * Binned into 1 s means, because a heart has nothing to say at 5 Hz that
     * it does not say at 1 Hz and the noise averages down. A pulse of 0 is no
     * reading and is left out of the mean — the console-wide rule — and a
     * second with no reading in it at all still advances the filters, because
     * the belt went on moving whether or not the strap was listening.
     *
     * @param kph     the belt as measured, which is what the walker's legs
     *                and heart are answering, rather than the setpoint.
     * @param moving  the belt is running and the walk is one the console may
     *                learn from: not paused, safety key in.
     * @param eventKph the speed a change *of speed* is judged on. The belt
     *                itself, except while [HillPace] is pacing the belt to the
     *                grade: then the zone loop's flat speed. A pace change
     *                that comes with every change of grade is part of the
     *                hill, and judged as a speed change it would tie K to Kg
     *                — speed would then follow grade exactly and the fit
     *                could not tell one gain from the other. Judged on the
     *                flat speed, a hill stays a grade-only lesson: K is held
     *                and Kg is learned against the real belt.
     * @return true when a second was completed, so the caller can do its
     *         once-a-second work off the back of it.
     */
    fun sample(nowMs: Long, pulse: Int, kph: Double, grade: Double, moving: Boolean, eventKph: Double = kph): Boolean {
        // elapsedRealtime, so never negative and plain division floors.
        val s = nowMs / 1000L
        var ticked = false
        if (binSec != Long.MIN_VALUE && s != binSec && binN > 0) {
            val u = binU / binN
            val g = binG / binN
            val ue = binE / binN
            val hr = if (binHrN > 0) binHr / binHrN else 0.0
            step(u, g, hr, binMoving, ue)
            ticked = true
            // A gap: replay it with the belt as it was and no pulse, up to a
            // point; past that, the filters are re-seated where the belt is
            // now rather than marched through a minute of guesswork.
            val missing = s - binSec - 1
            if (missing in 1..MAX_GAP_SEC) {
                for (i in 0 until missing) step(u, g, 0.0, binMoving, ue)
            } else if (missing > MAX_GAP_SEC) {
                started = false
                movingSecs = 0
            }
        }
        if (s != binSec) {
            binSec = s
            binU = 0.0; binG = 0.0; binE = 0.0; binN = 0
            binHr = 0.0; binHrN = 0
            binMoving = true
        }
        binU += kph
        binG += grade
        binE += eventKph
        binN++
        if (pulse > 0) { binHr += pulse; binHrN++ }
        if (!moving) binMoving = false
        return ticked
    }

    private fun step(u: Double, g: Double, hr: Double, moving: Boolean, ue: Double = u) {
        if (!started) {
            val u0 = if (seedFromRest) 0.0 else u
            seedFromRest = false
            for (i in 0 until RING) { uHist[i] = u0; gHist[i] = g; hrHist[i] = 0.0 }
            for (m in 0 until n) { zu[m] = u0; zg[m] = g }
            zU0 = u0; zUG0 = u0 * g
            uRef = ue; gRef = g
            started = true
        }
        val idx = (sec % RING).toInt()
        uHist[idx] = u
        gHist[idx] = g
        hrHist[idx] = hr

        if (Math.abs(u - ue) >= 0.05) pacedUntil = sec + EXCITE_SEC
        movingSecs = if (moving) movingSecs + 1 else 0
        // Latched once reached, and dropped whenever the belt stops: a
        // resume from pause is a start of its own and waits the same way.
        if (!moving) settledLatch = false
        if (!settledLatch && movingSecs > SETTLE_SEC &&
            (plateau() || movingSecs > SETTLE_MAX_SEC)) settledLatch = true
        val settled = settledLatch

        // What counts as a change. Only once the belt has settled: before
        // that, the reference simply follows, so the walk's own start — and a
        // resume from pause — is not mistaken for a lesson.
        if (settled) {
            val du = ue - uRef
            val dg = g - gRef
            val sp = Math.abs(du) >= SPEED_EVENT_KPH
            val gr = Math.abs(dg) >= GRADE_EVENT_PCT
            if (sp || gr) {
                if (sp && du > 0) pendingUp = true
                if (sp && du < 0) pendingDown = true
                if (gr) pendingGrade = true
                pendingCredit = 0
                if (sp) uRef = ue
                if (gr) gRef = g
                excitedUntil = sec + EXCITE_SEC
                if (sp) speedExcitedUntil = sec + EXCITE_SEC
                if (gr) gradeExcitedUntil = sec + EXCITE_SEC
            }
        } else {
            uRef = ue; gRef = g
        }

        val learn = hr > 0.0 && settled && sec < excitedUntil
        val kFrozen = sec >= speedExcitedUntil
        // While the belt is paced to the grade the bank's Kg is held, all
        // the time. The pace cancels most of the hill by design, so what the
        // bank could learn about Kg is mostly noise against whatever K it
        // holds that second: on simulated zone 4 route runs it learned a hill
        // cost of 0.06–0.35 against a true 0.2, and on one Rail trail run drove
        // Kg under zero, which threw the whole walk away — K and all. The
        // hill is learned instead by the fit against the stored gains below.
        val kgFrozen = sec < pacedUntil

        // The drift term's regressor: minutes into this model's walk.
        val minutes = sec / 60.0

        if (hr > 0.0 && !cReady) {
            for (m in 0 until n) {
                val o = m * NP
                th[o + 2] = hr - th[o] * zu[m] - th[o + 1] * zg[m]
            }
            cReady = true
        }

        if (hr > 0.0 && cReady) {
            for (m in 0 until n) {
                val o = m * NP
                val p = m * NP * NP
                phi[0] = zu[m]; phi[1] = zg[m]; phi[2] = 1.0; phi[3] = minutes
                var yhat = 0.0
                for (i in 0 until NP) yhat += th[o + i] * phi[i]
                val e = hr - yhat
                if (learn) {
                    // With only the grade teaching, the belt has held one
                    // speed and K·speed cannot be told from c: K wandered
                    // (5.4 to 19 across the presets on a simulated route walk),
                    // the best member ended out of bounds and the whole walk
                    // was discarded. So K is held where it is and left out
                    // of the update until a change of speed teaches it again.
                    if (kFrozen) phi[0] = 0.0
                    if (kgFrozen) phi[1] = 0.0
                    // q = P·φ, gain = q / (λ + φᵀq)
                    var den = LAMBDA
                    for (i in 0 until NP) {
                        var s = 0.0
                        for (j in 0 until NP) s += cov[p + i * NP + j] * phi[j]
                        q[i] = s
                        den += phi[i] * s
                    }
                    if (kFrozen) q[0] = 0.0
                    if (kgFrozen) q[1] = 0.0
                    for (i in 0 until NP) {
                        gain[i] = q[i] / den
                        th[o + i] += gain[i] * e
                    }
                    // P = (P − gain·qᵀ) / λ. Symmetric because P is; written
                    // out in full rather than mirrored, at this size it is
                    // cheaper than being clever.
                    for (i in 0 until NP) for (j in 0 until NP) {
                        cov[p + i * NP + j] = (cov[p + i * NP + j] - gain[i] * q[j]) / LAMBDA
                    }
                    antiWindup(p)
                    res[m] = SELECT_LAMBDA * res[m] + (1.0 - SELECT_LAMBDA) * e * e
                } else {
                    th[o + 2] += C_NUDGE * e
                }
            }
            if (learn) {
                updates++
                // Weighted by learning seconds so far: the fit starts from the
                // stored K and walks away from it as evidence comes in, so an
                // even average held every walk back towards what was already
                // stored (by about 0.5 bpm per km/h on a heart whose K had
                // changed) — the opposite of learning. The ramp keeps the
                // smoothing that matters, against the bank's choice flapping
                // from one member to the next, and gives the end most say.
                val b = best()
                // A walk paced to the grade teaches the hill cost and nothing
                // about K: with the hill's pace on the belt, the K the bank
                // learns from the loop's own moves read 5.1–9.8 across
                // simulated zone 4 route runs against a true 8.1, depending on
                // how far the pace's hill cost was off. Merged, that would
                // have dragged a running K already right on flat runs. So
                // paced seconds and paced changes of speed count for nothing
                // here; flat runs keep teaching K.
                if (updates >= MIN_UPDATES && b >= 0 && !kgFrozen) {
                    kSum += th[b * NP] * updates
                    kW += updates.toDouble()
                    // Only seconds a change of *speed* is still teaching: a
                    // grade change says nothing about K, and the K the bank
                    // holds then is the prior's or the last speed change's.
                    if (sec < speedExcitedUntil) {
                        if (u >= RUN_KPH) { kSumRun += th[b * NP] * updates; kWRun += updates; runSecs++ }
                        else { kSumWalk += th[b * NP] * updates; kWWalk += updates; walkSecs++ }
                    }
                    // The running hill cost per km/h, from seconds when only
                    // the grade is teaching (K held — see kFrozen), at
                    // running speed. Kg is what this belt speed's hills
                    // cost; ÷ speed is what any running speed's would.
                    if (!hillFit && kFrozen && !kgFrozen && sec < gradeExcitedUntil && u >= RUN_KPH) {
                        kgsSum += th[b * NP + 1] / u * updates; kgsW += updates; kgsRunSecs++
                    }
                }
                if (pendingUp || pendingDown || pendingGrade) {
                    pendingCredit++
                    if (pendingCredit >= CREDIT_SEC) {
                        // A grade-only change is an event for Kg; it is
                        // not one for K and θ, which are about speed.
                        if ((pendingUp || pendingDown) && !kgFrozen) {
                            events++
                            if (u >= RUN_KPH) runEvents++ else walkEvents++
                            if (pendingUp) upEvents++
                            if (pendingDown) downEvents++
                        }
                        if (pendingGrade) {
                            gradeEvents++
                            if (u >= RUN_KPH) gradeRunEvents++
                        }
                        pendingUp = false; pendingDown = false; pendingGrade = false
                    }
                }
            }
        }

        if (hillFit && hr > 0.0 && settled && u >= RUN_KPH) {
            val y = hr - (hillKWalk * Math.min(zU0, RUN_KPH) + hillKRun * Math.max(zU0 - RUN_KPH, 0.0))
            if (!hReady) { hTh[1] = y - hTh[0] * zUG0; hReady = true }
            hPhi[0] = zUG0; hPhi[1] = 1.0; hPhi[2] = minutes
            var yh = 0.0
            for (i in 0 until 3) yh += hTh[i] * hPhi[i]
            val e = y - yh
            if (kFrozen && sec < gradeExcitedUntil) {
                var den = LAMBDA
                for (i in 0 until 3) {
                    var acc = 0.0
                    for (j in 0 until 3) acc += hP[i * 3 + j] * hPhi[j]
                    hQ[i] = acc; den += hPhi[i] * acc
                }
                for (i in 0 until 3) hTh[i] += hQ[i] / den * e
                for (i in 0 until 3) for (j in 0 until 3) hP[i * 3 + j] = (hP[i * 3 + j] - hQ[i] * hQ[j] / den) / LAMBDA
                hUpdates++
                kgsRunSecs++
                if (hUpdates >= 30) { hSum += hTh[0] * hUpdates; hW += hUpdates.toDouble() }
            } else {
                hTh[1] += C_NUDGE * e
            }
        }

        // Advance every member's filters by the input its own θ says has
        // only now reached the heart.
        for (m in 0 until n) {
            val d = thetaOf[m]
            val j = (((sec - d) % RING + RING) % RING).toInt()
            val ui = uHist[j]
            val gi = gHist[j]
            zu[m] += (if (ui > zu[m]) aUp[m] else aDown[m]) * (ui - zu[m])
            zg[m] += (if (gi > zg[m]) aUp[m] else aDown[m]) * (gi - zg[m])
        }
        run {
            val j = (((sec - thetaOf[0]) % RING + RING) % RING).toInt()
            val ui = uHist[j]
            val ug = ui * gHist[j]
            zU0 += (if (ui > zU0) aUp[0] else aDown[0]) * (ui - zU0)
            zUG0 += (if (ug > zUG0) aUp[0] else aDown[0]) * (ug - zUG0)
        }
        sec++
    }

    /**
     * Keep the covariance from winding up along a direction nothing is
     * teaching — grade on a flat walk, most commonly — by capping each
     * variance at its prior. Row and column are scaled together, which keeps
     * the matrix a covariance.
     */
    private fun antiWindup(p: Int) {
        for (i in 0 until NP) {
            val d = cov[p + i * NP + i]
            if (d > caps[i]) {
                val s = Math.sqrt(caps[i] / d)
                for (j in 0 until NP) {
                    cov[p + i * NP + j] *= s
                    cov[p + j * NP + i] *= s
                }
            }
        }
    }

    private fun eligible(m: Int): Boolean {
        val k = th[m * NP]
        val kg = th[m * NP + 1]
        return k in K_MIN..K_MAX && kg in KG_MIN..KG_MAX
    }

    /**
     * The member currently believed, or -1 when the best fit is outside the
     * bounds and the prior has to stand.
     *
     * The best member *overall*, and only then checked. Picking the best of
     * the in-bounds members instead is clamping by another route: a heart
     * with a real K of 25 came back as 19.5 from whichever wrong τ and θ
     * happened to squeeze its gain under the limit — believed, and wrong in
     * three parameters rather than one.
     */
    private fun best(): Int {
        if (updates < MIN_UPDATES) return 0
        var bi = 0
        var bv = Double.MAX_VALUE
        for (m in 0 until n) {
            if (res[m] < bv) { bv = res[m]; bi = m }
        }
        return if (eligible(bi)) bi else -1
    }

    /** Whether there has been a pulse long enough for the model to be tied
     *  to this walk at all. */
    val hasPulse: Boolean get() = cReady

    /** Whether the walk's start-up has passed and changes of pace count —
     *  see [SETTLE_SEC]. For the log, so a walk that never learned says why. */
    val settled: Boolean get() = settledLatch

    private var settledLatch = false

    /** The last 30 s of pulse level with the 30 s before it, on enough real
     *  readings in each half to mean it. The newest second is already in
     *  the ring when this is asked. */
    private fun plateau(): Boolean {
        var a = 0.0; var na = 0
        var b = 0.0; var nb = 0
        for (i in 0 until PLATEAU_HALF_SEC) {
            val ra = hrHist[(((sec - i) % RING + RING) % RING).toInt()]
            val rb = hrHist[(((sec - PLATEAU_HALF_SEC - i) % RING + RING) % RING).toInt()]
            if (ra > 0.0) { a += ra; na++ }
            if (rb > 0.0) { b += rb; nb++ }
        }
        if (na < PLATEAU_MIN_READINGS || nb < PLATEAU_MIN_READINGS) return false
        return Math.abs(a / na - b / nb) < PLATEAU_BPM
    }

    /** Learning seconds so far this walk. */
    val learningSeconds: Int get() = updates

    /**
     * The mean of the last few seconds of pulse, or 0 when the strap has not
     * said enough lately to mean anything — the "no reading" of everything
     * else in this console.
     */
    fun recentHr(): Int {
        if (!started) return 0
        var sum = 0.0
        var nn = 0
        for (i in 1..5) {
            if (sec - i < 0) break
            val v = hrHist[(((sec - i) % RING + RING) % RING).toInt()]
            if (v > 0.0) { sum += v; nn++ }
        }
        if (nn < 2) return 0
        return Math.round(sum / nn).toInt()
    }

    fun estimate(): Estimate {
        val b = best()
        val learned = b >= 0 && updates >= MIN_UPDATES
        val m = if (b >= 0) b else 0
        val base = if (prior.sane()) prior else Stored.PRIOR
        val ok = b >= 0
        return Estimate(
            k = if (ok) th[m * NP] else base.k,
            kg = if (ok) th[m * NP + 1] else base.kg,
            tauUp = tauUpOf[m],
            tauDown = tauDownOf[m],
            theta = thetaOf[m].toDouble(),
            events = events,
            upEvents = upEvents,
            downEvents = downEvents,
            gradeEvents = gradeEvents,
            rms = if (learned) Math.sqrt(res[m] / (1.0 - Math.pow(SELECT_LAMBDA, updates.toDouble()))) else 0.0,
            learned = learned,
            kAvg = if (kW > 0.0) kSum / kW else if (ok) th[m * NP] else base.k,
            kAvgWalk = if (kWWalk > 0.0) kSumWalk / kWWalk else base.k,
            kAvgRun = if (kWRun > 0.0) kSumRun / kWRun else base.k,
            walkSecs = walkSecs,
            runSecs = runSecs,
            walkEvents = walkEvents,
            runEvents = runEvents,
            kgsRun = when {
                hillFit -> if (hW > 0.0) hSum / hW else 0.0
                kgsW > 0.0 -> kgsSum / kgsW
                else -> 0.0
            },
            kgsRunSecs = kgsRunSecs,
            gradeRunEvents = gradeRunEvents,
            hillFromFit = hillFit && hW > 0.0,
        )
    }

    /** The chosen member, ready to be run forward — or null before the
     *  first second has been seen. */
    fun fit(): Fit? {
        if (!started || !cReady) return null
        val b = best()
        val m = if (b >= 0) b else 0
        val base = if (prior.sane()) prior else Stored.PRIOR
        val d = thetaOf[m]
        // The inputs this member has recorded but not yet fed its filter:
        // seconds sec−d .. sec−1, oldest first.
        val pu = DoubleArray(d)
        val pg = DoubleArray(d)
        for (i in 0 until d) {
            val j = (((sec - d + i) % RING + RING) % RING).toInt()
            pu[i] = uHist[j]
            pg[i] = gHist[j]
        }
        return Fit(
            k = if (b >= 0) th[m * NP] else base.k,
            kg = if (b >= 0) th[m * NP + 1] else base.kg,
            c = th[m * NP + 2],
            tauUp = tauUpOf[m],
            tauDown = tauDownOf[m],
            theta = d,
            zU = zu[m],
            zG = zg[m],
            pendingU = pu,
            pendingG = pg,
        )
    }
}
