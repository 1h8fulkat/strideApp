package dev.stride.hud

/**
 * What PAUSE, RESUME, END and a pulled safety key do to a walk, decided
 * without touching the board, the clock or the screen.
 *
 * Every rule in here was learned on the treadmill and written up in a comment
 * next to the branch that applies it — the 12 Sep 2026 walk summarised as half
 * its length, the route that started 13 m along, END on the cool-down screen
 * restarting the cool-down. Until 12 Dec 2026 those branches lived inline in
 * the bridge and the poll loop, where nothing could run them but a walk.
 * Pulling the decisions out is what lets `SessionRulesTest` pin them; the
 * callers still own every effect, in the order they always applied them.
 *
 * Pure: no Android, no clock of its own. Times come in as arguments.
 */
object SessionRules {

    /**
     * PAUSE: the belt stops whatever the session is.
     *
     * @property leaveMoving  the session was moving and goes to PAUSED: bank
     *   the time served, hold any warm-up, clear the phase.
     * @property pausedKph    the pace RESUME should return to. The setpoint at
     *   the press when there is one, taken before the stop zeroes it;
     *   otherwise whatever was remembered already.
     */
    data class Pause(val leaveMoving: Boolean, val pausedKph: Double)

    fun onPause(session: Int, targetKph: Double, pausedKph: Double) = Pause(
        leaveMoving = Session.isMoving(session),
        pausedKph = if (targetKph > 0.0) targetKph else pausedKph,
    )

    /**
     * The treadmill's own STOP key, seen only as the board leaving Running.
     *
     * Physical presses never reach this app (see the poll loop), so until
     * 19 Dec 2026 a STOP on the console's keys halted the belt and left the
     * walk ACTIVE: the dial followed the board's speed echo down and nothing
     * else on the screen changed. COOL DOWN then took the "walk in progress"
     * branch and started a cool-down, spinning the belt back up — the owner's
     * report. Landing in PAUSED like the screen's STOP fixes both: the screen
     * shows the pause, RESUME is offered, and END finishes with no cool-down.
     *
     * Only out of ACTIVE or WARMUP. Both of the console's own stops (PAUSE
     * and the end of a workout) change the session *before* they write Pause,
     * so a Running→stopped edge while the session still says moving cannot be
     * ours. The cool-down is left alone: it is already on its way to the
     * summary, and END there finishes at once. The safety key is handled
     * first by [onKeyOut]; DMK is not in the list below.
     *
     * Pause is what the board reports for its own stop; Idle and Results are
     * in the list because a second press on some consoles ends the workout
     * outright, and a board that skips Pause must not leave the walk ACTIVE.
     */
    fun boardStopped(prevMode: Int?, mode: Int?, session: Int): Boolean =
        prevMode == FitPro.Mode.RUNNING &&
            (mode == FitPro.Mode.PAUSE || mode == FitPro.Mode.IDLE || mode == FitPro.Mode.RESULTS) &&
            (session == Session.ACTIVE || session == Session.WARMUP)

    /**
     * The treadmill's own START while the walk is paused: the board goes back
     * to Running with the session still PAUSED.
     *
     * The other half of [boardStopped], found on its first walk (19 Dec
     * 2026): STOP on the keys paused the walk, START on the keys set the belt
     * going, and the app, still PAUSED, took a belt moving outside a workout
     * for a fault and stopped it five seconds later. RESUME on the screen sets
     * the session *before* it writes Running, so this edge cannot be ours.
     * Nor can the belt guard's nags: they write Pause, Idle or a speed, and
     * the board ignores a speed while it is not running. Out of any mode but
     * Running and the safety key (a key put back goes to Pause, not Running).
     */
    fun boardStarted(prevMode: Int?, mode: Int?, session: Int): Boolean =
        prevMode != null && prevMode != FitPro.Mode.RUNNING && prevMode != FitPro.Mode.DMK &&
            mode == FitPro.Mode.RUNNING && session == Session.PAUSED

    /**
     * A safety key pulled while the belt was live. Null when there is nothing
     * to do: the key is in, or the session was not moving (a key pulled during
     * a pause leaves the pause, and the pace it remembers, as they were).
     *
     * Lands in PAUSED like STOP, banks the time and holds any warm-up, but
     * unlike STOP it **forgets the pace**: someone pulled the safety key, and
     * whatever happens next should start from a standstill and be asked for
     * explicitly. RESUME then falls back to the warm-up pace.
     */
    data class KeyOut(val pausedKph: Double = 0.0, val targetKph: Double = 0.0)

    fun onKeyOut(keyOut: Boolean, session: Int): KeyOut? =
        if (keyOut && Session.isMoving(session)) KeyOut() else null

    /**
     * The safety key went back in: the board left Dmk for any other mode.
     * Seen on the console on 22 Dec 2026 with every field logged once a
     * second: WorkoutMode held Dmk for the whole 21 s the key was out and
     * changed to Pause as it went back in; no other field moved. (The 2-5 s
     * Dmk bursts in older logs were short pulls.) Clearing the alarm moves
     * nothing: the belt waits for RESUME, and a Dmk reading raises it again.
     */
    fun keyBackIn(prevMode: Int?, mode: Int?): Boolean =
        prevMode == FitPro.Mode.DMK && mode != null && mode != FitPro.Mode.DMK

    /**
     * What a warm-up cut short leaves for RESUME to finish. Null means there
     * is no warm-up to come back to, and any held one must be forgotten — a
     * stale remainder would put the next walk back into a warm-up.
     */
    data class HeldWarmup(val leftMs: Long, val totalMs: Long)

    fun holdWarmup(session: Int, phaseEndsAt: Long, phaseTotalMs: Long, now: Long): HeldWarmup? =
        if (session == Session.WARMUP) HeldWarmup((phaseEndsAt - now).coerceAtLeast(0L), phaseTotalMs)
        else null

    /**
     * RESUME, out of a pause or out of a cool-down.
     *
     * @property fromCooldown  the walker changed their mind about finishing:
     *   the frozen run-only totals are dropped, and the next cool-down
     *   freezes afresh.
     * @property toWarmup      back into the warm-up that was interrupted,
     *   whichever phase this comes out of. From a cool-down that cut a warm-up
     *   short there is no workout yet to go back to.
     * @property bank          bank the time since `activeSince` before
     *   restarting the clock. Only out of a cool-down: PAUSE banked on the way
     *   in, and a cool-down's clock never stopped. Not banking there is the
     *   12 Sep 2026 bug — a 49 s walk summarised as 31 s.
     * @property session       the session to go to.
     * @property hiitPhase     a HIIT run goes back to the speed of the phase it
     *   is in, not to whatever the belt was doing at the press.
     * @property kph           the pace to write, before [MainActivity.paceKph]
     *   quantises and clamps it.
     */
    data class Resume(
        val fromCooldown: Boolean,
        val toWarmup: Boolean,
        val bank: Boolean,
        val session: Int,
        val hiitPhase: Boolean,
        val kph: Double,
    )

    /**
     * Whether a plan phase's own speed is written (HR targets, 22 Dec 2026).
     * Not once a zone is chosen on a steerable plan day: from then the zone
     * loop has the belt, or the hand that took it from the loop, exactly as
     * on a custom run. The plan's speeds come back at the next phase after
     * the zone is switched off. One writer at a time, never two.
     */
    fun phaseSpeedApplies(zoneTarget: Int): Boolean = zoneTarget !in 1..HrZones.TOP

    /**
     * How far the board's incline target may sit from the console's before
     * it counts as a press on the treadmill's own INCLINE keys. One press
     * moves it 0.5% (23 Dec 2026 log: 0.0 -> 0.5). Just under that, so a
     * single press counts, while a board that rounds a written 1.37% to a
     * half percent (at most 0.25 off) does not.
     */
    const val HAND_ECHO_GRADE = 0.45

    /**
     * Whether the board's incline target [echoGrade] says somebody changed
     * the incline on the treadmill's keys, against [setGrade], the target the
     * console last set. Only asked once the console's own write has had time
     * to land (the follow settle window).
     *
     * Until 23 Dec 2026 only the screen's INCLINE buttons took the deck back
     * from a plan, HIIT phase or route: a press on the treadmill's keys moved
     * the board's target, the next plan tick saw the deck off its phase grade
     * and put it straight back (owner: "it resets to 0"). The speed keys had
     * the same gap until 28 Nov 2026 (ZoneControl.isHandEcho). A false
     * positive only leaves the incline where it is until the next phase.
     */
    fun isHandGradeEcho(echoGrade: Double, setGrade: Double): Boolean =
        Math.abs(echoGrade - setGrade) >= HAND_ECHO_GRADE

    /**
     * The speed RESUME goes back to on a plan or HIIT phase: the phase's
     * own, or with a zone chosen, where the belt was when it paused (the
     * loop's speed, not the plan's). A key pull forgets that ([pausedKph] 0),
     * and the phase's speed is the place to start from again.
     */
    /**
     * Whether a plan day may take a zone now: during the run, or paused in it,
     * never in the warm-up or the cool-down, nor paused in the warm-up
     * (owner, 22 Dec 2026).
     */
    fun planZoneOpen(session: Int, pausedInWarmup: Boolean): Boolean =
        session != Session.WARMUP && session != Session.COOLDOWN &&
            !(session == Session.PAUSED && pausedInWarmup)

    /** Null when RESUME does nothing: the key is out, or there is nothing to
     *  resume from. */
    fun onResume(
        dmk: Boolean,
        session: Int,
        pausedInWarmup: Boolean,
        hiitPhaseKph: Double?,
        pausedKph: Double,
        warmupKph: Double,
    ): Resume? {
        if (dmk) return null
        if (session != Session.PAUSED && session != Session.COOLDOWN) return null
        val toWarmup = pausedInWarmup
        val phaseKph = if (!toWarmup) hiitPhaseKph else null
        return Resume(
            fromCooldown = session == Session.COOLDOWN,
            toWarmup = toWarmup,
            bank = Session.isMoving(session),
            session = if (toWarmup) Session.WARMUP else Session.ACTIVE,
            hiitPhase = phaseKph != null,
            kph = phaseKph ?: if (pausedKph > 0.0) pausedKph else warmupKph,
        )
    }

    /** What END (COOL DOWN, then END on the screen it puts up) does. */
    enum class End {
        /** Already on the summary. */
        IGNORE,
        /** END on the cool-down screen: enough of this bit, finish now. It
         *  used to restart the very countdown it was trying to skip. */
        FINISH_COOLDOWN_CUT,
        /** From a pause the belt is already stopped, and a cool-down would
         *  spin it back up only to walk it down again. No cool-down. */
        FINISH_FROM_PAUSE,
        /** HIIT has no cool-down (owner, 6 Dec 2026): ending early means
         *  ending. */
        FINISH_HIIT,
        /** A walk in progress: start the cool-down. */
        START_COOLDOWN,
    }

    fun onEnd(session: Int, hiit: Boolean): End = when {
        session == Session.SUMMARY -> End.IGNORE
        session == Session.COOLDOWN -> End.FINISH_COOLDOWN_CUT
        session == Session.PAUSED -> End.FINISH_FROM_PAUSE
        hiit -> End.FINISH_HIIT
        else -> End.START_COOLDOWN
    }

    /**
     * A pause left alone (owner, 11 Dec 2026): the screen dims after
     * [PAUSE_DIM_MS], and the workout ends itself after [PAUSE_END_MS].
     *
     * Before this a paused walk never ended and never let the screen sleep,
     * because sleep only came on the welcome and summary screens. Somebody who
     * paused to answer the door and never came back left the console lit, and
     * the walk unrecorded, until the next person pressed END.
     *
     * The ending is END from a pause: no cool-down, the belt already stopped,
     * and the walk recorded and published as usual.
     */
    const val PAUSE_DIM_MS = 10 * 60 * 1000L
    const val PAUSE_END_MS = 30 * 60 * 1000L

    enum class PauseAction { NONE, DIM, FINISH }

    /** How long the walk has been paused; 0 when it is not (pausedAt 0). */
    fun pausedForMs(pausedAt: Long, now: Long): Long =
        if (pausedAt == 0L) 0L else (now - pausedAt).coerceAtLeast(0L)

    fun pauseAction(pausedForMs: Long): PauseAction = when {
        pausedForMs >= PAUSE_END_MS -> PauseAction.FINISH
        pausedForMs >= PAUSE_DIM_MS -> PauseAction.DIM
        else -> PauseAction.NONE
    }
}
