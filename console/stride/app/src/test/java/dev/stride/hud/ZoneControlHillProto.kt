package dev.stride.hud

/**
 * The loop that steers belt speed to hold a heart-rate zone.
 *
 * This is the first code in this console that commands the belt without
 * somebody having pressed something. Everything before it — the plan, the
 * coach, the route — either moved the *deck*, which has no interlock and
 * cannot run away underneath anyone, or printed a pace and waited to be
 * obeyed. The rule that made that distinction, "incline is driven, speed is
 * suggested", was withdrawn on 21 September 2026 on the owner's explicit
 * instruction so that this file could exist. See `SAFETY.md`; the reasoning is
 * not in the diff.
 *
 * Because of that, this class is written to be *boring*. It is pure: no
 * Android, no clock of its own, no access to the board. It is handed a time, a
 * pulse, the walker's zone ladder, the current setpoint and the board's own
 * limits, and it answers with one number or with nothing at all. Everything
 * interesting about it is therefore reachable from [ZoneControlTest] through a
 * scripted pulse, and from [ZoneControlPlantTest] through a simulated heart
 * that answers the belt.
 *
 * ## What it does — the level-off controller (25 November 2026)
 *
 * **Aim** at the middle of the target zone. **Hold** while the levelled pulse
 * — a [LEVEL_MS] mean — is inside the zone, inset by [INSET_BPM] at each end.
 * Outside it, make **one move sized from the walker's own K** — bpm per km/h,
 * learned by [HrModel] and merged across walks — and then **wait for the
 * heart to answer it** before making another:
 *
 * - at least [MIN_WAIT_MS], and the pulse has levelled off (the last 30 s
 *   mean within [PLATEAU_BPM] of the 30 s before it), or
 * - [MAX_WAIT_MS] regardless, so a pulse that never quite levels — cardiac
 *   drift at a running effort — can still be steered.
 *
 * The same rule both ways. Downward moves are not larger or quicker than
 * upward ones.
 *
 * **The first move after a change by hand waits the same way** (28 November
 * 2026). On the owner's first walk on this loop they stepped 4.8 → 9.7 km/h
 * and switched zone 4 on two seconds later; the first move came after the
 * 20 s dwell, sized from a pulse still climbing from their own step — +5.3
 * km/h wanted, the cap holding it to 1.0. So a setpoint change the loop did
 * not make (the walker's buttons, a warm-up ending, the belt starting) counts
 * as a move for the first wait: the first move waits for the level-off, or
 * [MAX_WAIT_MS], from that change. See [noteSetpoint].
 *
 * ## Why it was rewritten
 *
 * The phase 3 loop stepped every 20 s by 0.2 km/h per zone of distance. A
 * heart takes 30 s to several minutes to answer a change, so the loop stacked
 * steps before the first had shown: up to near-sprint on the way into a zone,
 * and — the owner's own failure, zone 4 mid-run with a creeping pulse — down
 * almost to walking on the way out. Phase 1's walks then showed the heart's
 * *timing* cannot be learned well enough to predict round: τ about 22 s
 * walking and 150 s or more running, on the same walker. Its *gain* can: K
 * came out 8.6–10.5 every time. So this steers by K and **waits for the
 * level-off it can measure**, not for a delay it would have to predict. The
 * owner chose this on 24 November 2026; see
 * `claudeDesign/HR_PREDICTIVE_CONTROL.md`, phase 2.
 *
 * The stored K is mostly a walking-effort number. At running effort the
 * owner's heart answers less per km/h: about a third on the 25 November run,
 * and 5–6 bpm per km/h — just over half — on the 28 November run, where small
 * moves measured it directly. A K that is too big makes moves too *small*,
 * which is the safe direction: the loop gets there in more moves, never past.
 *
 * ## The things that stop it
 *
 * 1. **No reading.** A pulse of 0 is the strap saying nothing, never a stopped
 *    heart. [HrZones.zoneOf] returns -1 for it and this loop holds the speed
 *    exactly where it is until a real reading comes back. Judged on the
 *    instantaneous pulse, so a strap that came off this second stops the
 *    loop this second rather than when the window empties.
 * 2. **A hand on the speed buttons** — the screen's, or the treadmill's own
 *    keys, seen through the board's echo ([isHandEcho]). [MainActivity] drops
 *    `zoneAuto`; [reset] is how RESUME comes back.
 * 3. **A belt that is not running.** A setpoint below the board's minimum is
 *    not a walk to steer. The loop never starts or stops the belt; the safety
 *    key is the stop of record.
 * 4. **The board's limits, and the walker's own ceiling.** Every answer is
 *    clamped into the board's range, and upward moves also stop at the
 *    walker's max auto speed. Either way the loop says so — see [atLimit].
 * 5. **A pulse that does not answer.** See [noResponse].
 */
/**
 * TEST SOURCE ONLY — a copy of [ZoneControl] as deployed (f1fae7a) with one
 * prototype added for phase 4 of heart-rate-zones: while the walker is on a
 * hill whose effect on the pulse is still arriving ([onHill]), the least wait
 * between moves is [hillWaitMs] instead of [MIN_WAIT_MS], and with
 * [hillSkipsPlateau] the level-off test is not required, because the
 * prediction says where the pulse is going instead. With [onHill] false it
 * behaves exactly as [ZoneControl] (checked: identical flat and route runs).
 * Kept beside [ZoneControlPhase3] so the owner's question "would a faster loop
 * on hills feel more natural?" can be answered without touching the console's
 * controller.
 */
class ZoneControlHillProto(
    private val dwellMs: Long = DWELL_MS,
) {
    /** Set by the caller each frame: a hill's effect is still arriving. */
    var onHill = false
    var hillWaitMs = MIN_WAIT_MS
    var hillSkipsPlateau = false

    companion object {
        /**
         * How long after the loop is switched on, resumed or un-paused before
         * its first move, ms.
         *
         * Short on purpose: nothing has been asked of the heart yet, so there
         * is no answer to wait for. Twenty seconds is the owner's original
         * dwell and means switching the loop on is never felt as a jerk.
         */
        const val DWELL_MS = 20_000L

        /**
         * The least time between one move and the next, ms, whatever the
         * pulse says.
         *
         * The level-off test alone is not enough. On the 25 November run the
         * pulse held flat at 147–148 for about 20 s after a 4.9 km/h cut —
         * the heart's dead time plus the watch's smoothing — and the plateau
         * test passed **30 s after the step**, while nothing had happened yet.
         * 100 s is that dead time with a wide margin, plus enough of the fall
         * for the 30 s halves to see it: the test then held off until 120 s,
         * when about 80 % of the fall was in.
         */
        const val MIN_WAIT_MS = 100_000L

        /**
         * The longest the loop waits for a level-off before moving anyway, ms.
         *
         * A running pulse may never level by the 2 bpm test: on 25 November
         * the slow tail after the cut fell 2.0–2.4 bpm per 30 s from 140 s to
         * 195 s, just outside it. Three minutes covers the fast part of the
         * answer at any effort the owner has walked or run at; what is left is
         * a tail of a few bpm, smaller than the hold band's inset.
         */
        const val MAX_WAIT_MS = 180_000L

        /** The span of the levelled pulse, ms, and of each half of the
         *  plateau test. */
        const val LEVEL_MS = 30_000L

        /**
         * The level-off test, bpm between successive 30 s means. The same
         * test and figure [HrModel] uses to decide a walk has settled.
         *
         * Tolerates drift: 2 bpm per 30 s is 4 bpm a minute, and the owner's
         * steepest measured drift is 0.7–1.0 bpm a minute. On the 25 November
         * run's steady stretch the test passed 66 % of the time.
         */
        const val PLATEAU_BPM = HrModel.PLATEAU_BPM

        /** The hold band is the target zone inset by this much at each end,
         *  bpm, so a pulse sitting on a boundary is steered off it. */
        const val INSET_BPM = 2

        /** The board's speed quantum. Every move is a whole number of them,
         *  and at least one. */
        const val STEP_KPH = 0.1

        /**
         * The largest single move for a walker whose K the console has learned
         * from at least [CONFIDENT_WALKS] walks, km/h.
         *
         * On the owner's walking heart (K ≈ 9.5) 1.0 km/h is about 9 bpm —
         * most of a zone. At running effort (K 5–6 on 28 Nov) it is 5–6 bpm.
         * Kept on that run's evidence: the only moves it held were the first
         * after each switch-on, and holding them was what bounded the one
         * sized from an unsettled pulse. 0.7 in simulation added a move and
         * reached the zone no sooner.
         */
        const val CAP_KPH = 1.0

        /** The largest single move for a new walker, a guest, or anyone the
         *  model has not yet learned, km/h: half, because the K it is sized
         *  by is a textbook guess. */
        const val CAP_PRIOR_KPH = 0.5

        /** Walks merged into a stored model before its K earns [CAP_KPH]. */
        const val CONFIDENT_WALKS = 2

        /**
         * Upward climb since the last downward move, km/h, after which the
         * loop checks the pulse has answered at all. See [noResponse].
         */
        const val GUARD_CLIMB_KPH = 1.5

        /**
         * The share of the expected rise, K × climb, the levelled pulse must
         * show once the climb passes [GUARD_CLIMB_KPH].
         *
         * Lenient on purpose. At running effort the owner's heart answers
         * a third (25 Nov) to just over half (28 Nov) of the walking K, so a
         * guard set much tighter than this would cry NO RESPONSE at a real
         * heart. A strap on somebody else or a stuck reading shows nothing at
         * all, which is what this is for.
         *
         * The rise is measured from the levelled pulse at the first upward
         * move of a climb. That first move now waits for the level-off after
         * any change by hand, so the baseline is a settled pulse rather than
         * one still answering the walker's own step — on 28 Nov the old
         * baseline would have credited 45 bpm of the owner's 4.8 → 9.7 km/h
         * step to the loop, and the guard could never have fired.
         */
        const val GUARD_SHARE = 0.3

        /** Valid readings needed in a 30 s window — ten seconds' worth at
         *  the poll loop's 5 Hz — before a mean means anything. */
        const val MIN_SAMPLES = 50

        /** Two setpoints closer than this are the same one: under the
         *  board's 0.1 km/h quantum, over float noise from unit conversion. */
        private const val SAME_KPH = 0.05

        /** Ring capacity: comfortably over the plateau test's 60 s at 5 Hz. */
        private const val RING = 512

        /**
         * The board reports a speed this far from the one the console last
         * set, km/h, after the console's own write has had time to land, and
         * that is somebody's hand: just under the board's 0.1 km/h step, so
         * one press of the treadmill's own keys counts. Wider than the
         * difference between a speed the loop asked for off the board's grid
         * (a max auto speed of 4.5 mph is 7.242 km/h) and the board's echo of
         * it (7.2), which must not count.
         */
        const val HAND_ECHO_KPH = 0.09

        /**
         * Whether the board's reported speed [echoKph] says somebody changed
         * the speed on the treadmill's own keys, against [setKph], the speed
         * the console last set.
         *
         * Until 28 November 2026 only the screen's SPEED buttons took the belt
         * back from the loop. The owner slowed down on the console's keys,
         * the loop never heard about it, and 130 s later it put the belt back
         * to where it had been. A false positive here only switches the loop
         * off and offers RESUME, which is the safe direction.
         */
        fun isHandEcho(echoKph: Double, setKph: Double): Boolean =
            echoKph > 0.0 && Math.abs(echoKph - setKph) >= HAND_ECHO_KPH

        /**
         * The gain to size moves by for a walker with this stored model, or
         * with none (a guest, or nobody learned yet).
         *
         * The **stored** K, never the walk's own estimate, which wandered by
         * ±50 % on the owner's walks before settling.
         */
        fun gainFor(stored: HrModel.Stored?): Gain = when {
            stored == null || !stored.sane() -> Gain.PRIOR
            stored.walks >= CONFIDENT_WALKS -> Gain(stored.k, CAP_KPH, runK(stored))
            else -> Gain(stored.k, CAP_PRIOR_KPH)
        }

        /** The running K once [CONFIDENT_WALKS] walks have taught it, else
         *  the walking K: a K too big makes moves too small, the safe way. */
        private fun runK(s: HrModel.Stored) =
            if (s.runWalks >= CONFIDENT_WALKS && s.kRun > 0.0) s.kRun else s.k
    }

    /** bpm per km/h to size moves by, and the most one move may be. */
    class Gain(
        val kPerKph: Double,
        val capKph: Double,
        /** bpm per km/h at and above [breakKph]. [kPerKph] is the walking K,
         *  and the one the no-answer guard keeps — so the worst case stays
         *  what SAFETY.md says however low a running K is learned. */
        val kRun: Double = kPerKph,
        val breakKph: Double = HrModel.RUN_KPH,
    ) {
        /** The change of speed from [fromKph] that should move the pulse by
         *  [dBpm], along the two gains: a move that crosses [breakKph] is
         *  sized by each gain for its own share of the way. */
        fun kphFor(fromKph: Double, dBpm: Double): Double {
            val kw = kPerKph
            val kr = kRun
            return if (dBpm >= 0.0) {
                if (fromKph >= breakKph) dBpm / kr
                else {
                    val room = (breakKph - fromKph) * kw
                    if (dBpm <= room) dBpm / kw else (breakKph - fromKph) + (dBpm - room) / kr
                }
            } else {
                if (fromKph <= breakKph) dBpm / kw
                else {
                    val room = (fromKph - breakKph) * kr
                    if (-dBpm <= room) dBpm / kr else -(fromKph - breakKph) + (dBpm + room) / kw
                }
            }
        }

        companion object {
            val PRIOR = Gain(HrModel.PRIOR_K, CAP_PRIOR_KPH)
        }
    }

    /**
     * One adjustment: the speed to command, and a short phrase for the log.
     *
     * [why] is written for `logcat`. What the walker sees is composed on the
     * page from the frame — see `zoneAutoNote` in `stride-core.js`.
     */
    class Decision(val kph: Double, val why: String)

    private val atMs = LongArray(RING)
    private val bpmAt = IntArray(RING)
    private var head = 0
    private var count = 0

    /** When the last move was made, or the loop was (re-)engaged. */
    private var lastMoveAt = 0L

    /**
     * When the loop was last switched on, resumed or un-paused. Means are
     * never taken from before it on the way to the *first* move, so a
     * pulse gathered standing on the side rails during a pause does not
     * size the move that follows RESUME.
     */
    private var engagedAt = 0L

    /** Whether a move has been made since [engagedAt]. Before one, the wait
     *  is [dwellMs]; after, it is the level-off wait. */
    private var movedSinceEngage = false

    /** Whether [lastMoveAt] means anything yet — armed by the first reading,
     *  so a controller nobody [reset] still waits a dwell. */
    private var armed = false

    /**
     * The setpoint as last seen by [noteSetpoint], and the speed the loop
     * last commanded and has not yet seen come back. NaN for "none".
     */
    private var seenKph = Double.NaN
    private var commandedKph = Double.NaN

    /** When the setpoint last changed other than by this loop, or
     *  [Long.MIN_VALUE] for never. See [noteSetpoint]. */
    private var handAt = Long.MIN_VALUE

    /** Whether the levelled pulse has been inside the hold band since the
     *  last move. For the log only: a move after a long wait was usually the
     *  pulse creeping back out of the band, not the wait running out. */
    private var heldSinceMove = false

    /** km/h of upward moves since the last downward move or engage, and the
     *  levelled pulse when that climb began. */
    private var climbKph = 0.0
    private var climbFromBpm = 0.0

    /**
     * True when the loop wanted to move and could not: the belt at the
     * board's maximum or the walker's max auto speed with the pulse under the
     * zone, or at the board's minimum with it over. Drawn as AT LIMIT.
     */
    var atLimit: Boolean = false
        private set

    /**
     * True once upward moves of [GUARD_CLIMB_KPH] or more have brought less
     * than [GUARD_SHARE] of the rise the walker's K says they should. Upward
     * moves stop and the HUD shows NO RESPONSE.
     *
     * This is what bounds a runaway. A pulse that never answers — a strap on
     * somebody else, a reading stuck low — used to leave the phase 3 loop
     * climbing at up to 1.8 km/h a minute for as long as it went on. Now it
     * climbs at most [GUARD_CLIMB_KPH] plus one capped move, at least
     * [MIN_WAIT_MS] apart, and then stops and says so.
     *
     * Cleared by [reset] (switching on, RESUME), by a downward move, or once
     * the pulse catches up.
     */
    var noResponse: Boolean = false
        private set

    /**
     * True while the pulse is outside the hold band and the loop is waiting
     * for the heart to answer its last move (or for the first dwell). The
     * HUD says "settling" rather than "easing up", because nothing is about
     * to happen to the belt.
     */
    var waiting: Boolean = false
        private set

    /** The levelled pulse of the last decision, rounded, or 0. For the log. */
    var level: Int = 0
        private set

    /**
     * Start again: the loop was switched on, or the walker pressed RESUME.
     * For a walk merely paused, see [rearm].
     *
     * The sample window is *not* cleared — the heart did not restart — but
     * the first move after this is sized only from readings taken after it.
     * Clears [noResponse]: RESUME is the walker saying "try again".
     */
    fun reset(nowMs: Long) {
        lastMoveAt = nowMs
        engagedAt = nowMs
        armed = true
        movedSinceEngage = false
        climbKph = 0.0
        climbFromBpm = 0.0
        atLimit = false
        noResponse = false
        waiting = false
    }

    /**
     * Restart the wait without forgetting the climb: the walk is in a state
     * the loop may not steer — paused, warming up, cooling down, safety key
     * out. Called on every such frame, so the first move afterwards is a
     * full dwell from the moment the walk is ACTIVE again and is sized from
     * readings taken after it.
     *
     * Unlike [reset], keeps [noResponse] and the climb behind it. A pause is
     * not the walker saying "try again"; otherwise pausing for a drink would
     * quietly re-open another 2.5 km/h of climb on a strap that still says
     * nothing.
     */
    fun rearm(nowMs: Long) {
        lastMoveAt = nowMs
        engagedAt = nowMs
        armed = true
        movedSinceEngage = false
        atLimit = false
        waiting = false
    }

    /** Throw away the window as well. For a new walk, where the previous
     *  walker's pulse is not evidence about this one. */
    fun clear() {
        head = 0
        count = 0
        seenKph = Double.NaN
        commandedKph = Double.NaN
        handAt = Long.MIN_VALUE
        heldSinceMove = false
        lastMoveAt = 0L
        engagedAt = 0L
        armed = false
        movedSinceEngage = false
        climbKph = 0.0
        climbFromBpm = 0.0
        atLimit = false
        noResponse = false
        waiting = false
        level = 0
    }

    /**
     * Feed the loop a reading, whether or not it is currently driving, so
     * RESUME comes back to a warm window. Zero is recorded and ignored by
     * the means.
     */
    fun sample(nowMs: Long, pulse: Int) {
        if (!armed) { lastMoveAt = nowMs; engagedAt = nowMs; armed = true }
        atMs[head] = nowMs
        bpmAt[head] = pulse
        head = (head + 1) % RING
        if (count < RING) count++
    }

    /**
     * Tell the loop the setpoint, on every frame, whether or not it is
     * driving — before a zone is chosen too, so a walker who changes speed
     * and then switches the loop on is seen to have done so.
     *
     * A change the loop did not command is a change by hand (the speed
     * buttons, a warm-up handing over to the workout, the belt starting), and
     * the first move after it waits for the heart to answer it — see the
     * first-move wait in [decide]. The loop's own moves come back through
     * here too, and are recognised by matching what [decide] last returned.
     */
    fun noteSetpoint(nowMs: Long, kph: Double) {
        if (seenKph.isNaN()) { seenKph = kph; return }
        if (Math.abs(kph - seenKph) < SAME_KPH) return
        if (!commandedKph.isNaN() && Math.abs(kph - commandedKph) < SAME_KPH) {
            commandedKph = Double.NaN
        } else {
            handAt = nowMs
        }
        seenKph = kph
    }

    /**
     * Mean of the valid readings with fromMs < t ≤ toMs, or 0.0 when fewer
     * than [MIN_SAMPLES] of them.
     */
    fun meanPulse(fromMs: Long, toMs: Long): Double {
        var sum = 0L
        var n = 0
        for (i in 0 until count) {
            val idx = ((head - 1 - i) % RING + RING) % RING
            val t = atMs[idx]
            if (t <= fromMs) break
            if (t > toMs) continue
            if (bpmAt[idx] > 0) { sum += bpmAt[idx]; n++ }
        }
        return if (n < MIN_SAMPLES) 0.0 else sum.toDouble() / n
    }

    /** The levelled pulse: the last [LEVEL_MS], or 0.0 if too few readings. */
    fun levelPulse(nowMs: Long): Double = meanPulse(nowMs - LEVEL_MS, nowMs)

    /** The last 30 s level with the 30 s before it. */
    fun plateau(nowMs: Long): Boolean {
        val a = meanPulse(nowMs - LEVEL_MS, nowMs)
        val b = meanPulse(nowMs - 2 * LEVEL_MS, nowMs - LEVEL_MS)
        return a > 0.0 && b > 0.0 && Math.abs(a - b) <= PLATEAU_BPM
    }

    /**
     * The next speed to command, or null for "leave it alone".
     *
     * Null is by far the common answer, and the caller does nothing with it
     * rather than re-commanding the setpoint.
     *
     * @param pulse        the newest reading, used only to tell a live strap
     *                     from a dead one.
     * @param floors       the walker's ladder from [HrZones.floors].
     * @param targetZone   1..[HrZones.TOP]. Anything else is "off".
     * @param setpointKph  what the console last asked the board for.
     * @param gain         the walker's K and move cap — see [gainFor].
     * @param topPulse     the walker's maximum pulse: the top of zone 5. 0
     *                     when unknown, and zone 5 then takes the width of
     *                     zone 4 above its floor.
     * @param autoMaxKph   the walker's max auto speed, or 0 for none. Upward
     *                     moves only: a walker already above it is never
     *                     slowed by it.
     */
    fun decide(
        nowMs: Long,
        pulse: Int,
        floors: IntArray,
        targetZone: Int,
        setpointKph: Double,
        minKph: Double,
        maxKph: Double,
        gain: ZoneControl.Gain = ZoneControl.Gain.PRIOR,
        topPulse: Int = 0,
        autoMaxKph: Double = 0.0,
    ): Decision? {
        atLimit = false
        waiting = false
        if (targetZone < 1 || targetZone > HrZones.TOP) return null
        if (floors.size <= HrZones.TOP) return null
        if (setpointKph < minKph) return null

        // -1 is "cannot say". Hold, and do not touch the wait: the belt has
        // not changed, so the reading that comes back has been answering
        // this speed the whole time.
        if (HrZones.zoneOf(pulse, floors) < 0) return null

        // On the way to the first move after an engage, only readings since
        // it count — see engagedAt.
        val from = if (movedSinceEngage) nowMs - LEVEL_MS
                   else Math.max(nowMs - LEVEL_MS, engagedAt)
        val lv = meanPulse(from, nowMs)
        if (lv <= 0.0) { level = 0; return null }
        level = Math.round(lv).toInt()

        val floor = floors[targetZone]
        val top = when {
            targetZone < HrZones.TOP -> floors[targetZone + 1] - 1
            topPulse > floor -> topPulse
            else -> floor + (floors[HrZones.TOP] - floors[HrZones.TOP - 1])
        }
        val aim = (floor + top) / 2.0
        val k = gain.kPerKph

        // The pulse has caught up with the climb after all.
        if (noResponse && lv - climbFromBpm >= GUARD_SHARE * k * climbKph) noResponse = false

        if (lv >= floor + INSET_BPM && lv <= top - INSET_BPM) {
            if (movedSinceEngage) heldSinceMove = true
            return null
        }

        // The wait. Decided after the hold so the HUD learns "in the zone"
        // on every frame, not when a wait runs out.
        val since = nowMs - lastMoveAt
        val sinceHand = if (handAt == Long.MIN_VALUE) Long.MAX_VALUE else nowMs - handAt
        if (!movedSinceEngage) {
            if (armed && since < dwellMs) { waiting = true; return null }
            // A change by hand is a move the loop did not make, and the
            // heart is still answering it: the same wait as after a move.
            if (sinceHand < MAX_WAIT_MS && (sinceHand < MIN_WAIT_MS || !plateau(nowMs))) {
                waiting = true; return null
            }
        } else if (since < MAX_WAIT_MS) {
            val minWait = if (onHill) hillWaitMs else MIN_WAIT_MS
            val needLevel = !(onHill && hillSkipsPlateau)
            if (since < minWait || (needLevel && !plateau(nowMs))) { waiting = true; return null }
        }

        // Size from K, to the board's quantum, at least one quantum, capped.
        var steps = Math.round(gain.kphFor(setpointKph, aim - lv) / STEP_KPH).toInt()
        if (steps == 0) steps = if (aim > lv) 1 else -1
        val capSteps = Math.round(gain.capKph / STEP_KPH).toInt()
        steps = steps.coerceIn(-capSteps, capSteps)
        val up = steps > 0

        val next: Double
        if (up) {
            if (climbKph >= GUARD_CLIMB_KPH - 1e-9 &&
                lv - climbFromBpm < GUARD_SHARE * k * climbKph) noResponse = true
            if (noResponse) return null
            val ceiling = if (autoMaxKph > 0.0) Math.min(maxKph, autoMaxKph) else maxKph
            if (setpointKph >= ceiling - 0.001) { atLimit = true; return null }
            next = Math.min(setpointKph + steps * STEP_KPH, ceiling)
        } else {
            next = Math.max(setpointKph + steps * STEP_KPH, minKph)
            if (Math.abs(next - setpointKph) < 0.001) { atLimit = true; return null }
        }

        val waited = when {
            !movedSinceEngage && sinceHand <= MAX_WAIT_MS + dwellMs ->
                "first move, ${sinceHand / 1000} s after a change by hand"
            !movedSinceEngage -> "first move"
            heldSinceMove -> "after ${since / 1000} s, back out of the band"
            since >= MAX_WAIT_MS -> "after ${since / 1000} s, not levelled"
            else -> "after ${since / 1000} s, levelled"
        }
        if (up) {
            if (climbKph == 0.0) climbFromBpm = lv
            climbKph += next - setpointKph
        } else {
            climbKph = 0.0
            climbFromBpm = 0.0
            noResponse = false
        }
        lastMoveAt = nowMs
        movedSinceEngage = true
        armed = true
        heldSinceMove = false
        commandedKph = next
        return Decision(
            next,
            "level $level bpm, aim ${"%.0f".format(aim)} (zone $targetZone " +
                "$floor-$top), K ${"%.1f".format(k)}" +
                (if (gain.kRun != k) "/${"%.1f".format(gain.kRun)}" else "") + ": " +
                "${if (up) "+" else ""}${"%.1f".format(next - setpointKph)} km/h, $waited",
        )
    }
}
