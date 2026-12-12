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
