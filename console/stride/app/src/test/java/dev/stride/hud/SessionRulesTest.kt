package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PAUSE, RESUME, END and the safety key, as [SessionRules] decides them.
 *
 * Each case is a branch whose reason is written in a comment beside the code
 * that applies it, most of them learned on a walk that went wrong. The walk
 * at the bottom replays the 12 Sep 2026 one through the rules with the same
 * clock arithmetic the bridge applies, because "bank" is only meaningful as
 * the number it puts on the summary.
 */
class SessionRulesTest {

    // ---- END ----------------------------------------------------------------

    @Test fun endWhilePausedFinishesWithNoCooldown() {
        assertEquals(SessionRules.End.FINISH_FROM_PAUSE,
            SessionRules.onEnd(Session.PAUSED, hiit = false))
        // A paused HIIT run is still a pause: the belt is already stopped.
        assertEquals(SessionRules.End.FINISH_FROM_PAUSE,
            SessionRules.onEnd(Session.PAUSED, hiit = true))
    }

    @Test fun endDuringTheCooldownFinishesRatherThanRestartingIt() {
        assertEquals(SessionRules.End.FINISH_COOLDOWN_CUT,
            SessionRules.onEnd(Session.COOLDOWN, hiit = false))
    }

    @Test fun hiitEndFinishes() {
        assertEquals(SessionRules.End.FINISH_HIIT, SessionRules.onEnd(Session.ACTIVE, hiit = true))
        assertEquals(SessionRules.End.FINISH_HIIT, SessionRules.onEnd(Session.WARMUP, hiit = true))
    }

    @Test fun endOnAWalkInProgressStartsTheCooldown() {
        assertEquals(SessionRules.End.START_COOLDOWN, SessionRules.onEnd(Session.ACTIVE, hiit = false))
        assertEquals(SessionRules.End.START_COOLDOWN, SessionRules.onEnd(Session.WARMUP, hiit = false))
    }

    @Test fun endOnTheSummaryDoesNothing() {
        assertEquals(SessionRules.End.IGNORE, SessionRules.onEnd(Session.SUMMARY, hiit = false))
        assertEquals(SessionRules.End.IGNORE, SessionRules.onEnd(Session.SUMMARY, hiit = true))
    }

    // ---- PAUSE --------------------------------------------------------------

    // ---- STOP on the treadmill's own keys ------------------------------------

    @Test fun boardLeavingRunningMidWalkIsAStop() {
        val M = FitPro.Mode
        assertTrue(SessionRules.boardStopped(M.RUNNING, M.PAUSE, Session.ACTIVE))
        assertTrue(SessionRules.boardStopped(M.RUNNING, M.PAUSE, Session.WARMUP))
        assertTrue(SessionRules.boardStopped(M.RUNNING, M.IDLE, Session.ACTIVE))
        assertTrue(SessionRules.boardStopped(M.RUNNING, M.RESULTS, Session.ACTIVE))
    }

    @Test fun ourOwnStopsAndOtherStatesAreNotAStop() {
        val M = FitPro.Mode
        // Our STOP and the end of a workout change the session first.
        assertFalse(SessionRules.boardStopped(M.RUNNING, M.PAUSE, Session.PAUSED))
        assertFalse(SessionRules.boardStopped(M.RUNNING, M.PAUSE, Session.SUMMARY))
        // The cool-down is left to run to the summary.
        assertFalse(SessionRules.boardStopped(M.RUNNING, M.PAUSE, Session.COOLDOWN))
        // Not an edge out of Running.
        assertFalse(SessionRules.boardStopped(M.PAUSE, M.PAUSE, Session.ACTIVE))
        assertFalse(SessionRules.boardStopped(null, M.PAUSE, Session.ACTIVE))
        assertFalse(SessionRules.boardStopped(M.IDLE, M.RUNNING, Session.ACTIVE))
        // The safety key has its own rule.
        assertFalse(SessionRules.boardStopped(M.RUNNING, M.DMK, Session.ACTIVE))
    }

    @Test fun boardStartingWhilePausedIsAStart() {
        val M = FitPro.Mode
        assertTrue(SessionRules.boardStarted(M.PAUSE, M.RUNNING, Session.PAUSED))
        assertTrue(SessionRules.boardStarted(M.IDLE, M.RUNNING, Session.PAUSED))
    }

    @Test fun ourOwnResumeAndOtherStatesAreNotAStart() {
        val M = FitPro.Mode
        // Our RESUME sets the session before it writes Running.
        assertFalse(SessionRules.boardStarted(M.PAUSE, M.RUNNING, Session.ACTIVE))
        assertFalse(SessionRules.boardStarted(M.PAUSE, M.RUNNING, Session.WARMUP))
        // A START on the summary or welcome screen is left to the belt guard.
        assertFalse(SessionRules.boardStarted(M.PAUSE, M.RUNNING, Session.SUMMARY))
        assertFalse(SessionRules.boardStarted(M.IDLE, M.RUNNING, Session.WELCOME))
        assertFalse(SessionRules.boardStarted(M.RUNNING, M.RUNNING, Session.PAUSED))
        assertFalse(SessionRules.boardStarted(null, M.RUNNING, Session.PAUSED))
        assertFalse(SessionRules.boardStarted(M.DMK, M.RUNNING, Session.PAUSED))
        assertFalse(SessionRules.boardStarted(M.PAUSE, M.PAUSE, Session.PAUSED))
    }

    @Test fun endAfterATreadmillStopFinishesWithNoCooldown() {
        // The owner's report: COOL DOWN after the physical STOP put up the
        // cool-down. Once the stop lands in PAUSED, END finishes instead.
        assertEquals(SessionRules.End.FINISH_FROM_PAUSE, SessionRules.onEnd(Session.PAUSED, hiit = false))
    }

    @Test fun pauseRemembersThePaceAndLeavesAMovingSession() {
        val p = SessionRules.onPause(Session.ACTIVE, targetKph = 5.4, pausedKph = 0.0)
        assertTrue(p.leaveMoving)
        assertEquals(5.4, p.pausedKph, 0.0)
    }

    @Test fun pauseAgainKeepsThePaceTheFirstOneRemembered() {
        // Already paused, the setpoint is zero: nothing new to remember.
        val p = SessionRules.onPause(Session.PAUSED, targetKph = 0.0, pausedKph = 5.4)
        assertFalse(p.leaveMoving)
        assertEquals(5.4, p.pausedKph, 0.0)
    }

    // ---- Safety key ---------------------------------------------------------

    @Test fun aKeyPullDropsTheRememberedPace() {
        val out = SessionRules.onKeyOut(keyOut = true, session = Session.ACTIVE)
        assertNotNull(out)
        assertEquals(0.0, out!!.pausedKph, 0.0)
        assertEquals(0.0, out.targetKph, 0.0)
        // So RESUME afterwards starts again from the warm-up pace.
        val r = SessionRules.onResume(false, Session.PAUSED, false, null, out.pausedKph, 2.0)
        assertEquals(2.0, r!!.kph, 0.0)
    }

    @Test fun aKeyPullOnlyActsOnAMovingSession() {
        assertNull(SessionRules.onKeyOut(keyOut = false, session = Session.ACTIVE))
        assertNull(SessionRules.onKeyOut(keyOut = true, session = Session.PAUSED))
        assertNull(SessionRules.onKeyOut(keyOut = true, session = Session.WELCOME))
        assertNull(SessionRules.onKeyOut(keyOut = true, session = Session.SUMMARY))
        assertNotNull(SessionRules.onKeyOut(keyOut = true, session = Session.WARMUP))
        assertNotNull(SessionRules.onKeyOut(keyOut = true, session = Session.COOLDOWN))
    }

    // ---- RESUME -------------------------------------------------------------

    @Test fun resumeIsRefusedWithTheKeyOutOrNothingToResume() {
        assertNull(SessionRules.onResume(true, Session.PAUSED, false, null, 5.0, 2.0))
        for (s in listOf(Session.WELCOME, Session.WARMUP, Session.ACTIVE, Session.SUMMARY))
            assertNull(SessionRules.onResume(false, s, false, null, 5.0, 2.0))
    }

    @Test fun resumeFromAPauseGoesBackToThePaceWithoutBankingTwice() {
        val r = SessionRules.onResume(false, Session.PAUSED, false, null, 5.4, 2.0)!!
        assertEquals(Session.ACTIVE, r.session)
        assertEquals(5.4, r.kph, 0.0)
        assertFalse(r.fromCooldown)
        assertFalse(r.toWarmup)
        // PAUSE banked on the way in.
        assertFalse(r.bank)
    }

    @Test fun resumeOutOfACooldownThatInterruptedTheWarmupGoesBackToTheWarmup() {
        // COOL DOWN pressed during the warm-up holds what was left of it...
        val held = SessionRules.holdWarmup(Session.WARMUP, phaseEndsAt = 120_000L,
            phaseTotalMs = 120_000L, now = 8_000L)!!
        assertEquals(112_000L, held.leftMs)
        assertEquals(120_000L, held.totalMs)
        // ...and RESUME out of that cool-down owes the walker the rest of it,
        // not ACTIVE — which is what started a route 13 m along.
        val r = SessionRules.onResume(false, Session.COOLDOWN, pausedInWarmup = true,
            hiitPhaseKph = null, pausedKph = 2.0, warmupKph = 2.0)!!
        assertTrue(r.fromCooldown)
        assertTrue(r.toWarmup)
        assertEquals(Session.WARMUP, r.session)
        assertTrue(r.bank)
    }

    @Test fun onlyAWarmupIsHeld() {
        assertNull(SessionRules.holdWarmup(Session.ACTIVE, 120_000L, 120_000L, 8_000L))
        assertNull(SessionRules.holdWarmup(Session.COOLDOWN, 120_000L, 120_000L, 8_000L))
        // A warm-up already over its time holds nothing negative.
        assertEquals(0L, SessionRules.holdWarmup(Session.WARMUP, 5_000L, 120_000L, 8_000L)!!.leftMs)
    }

    @Test fun hiitResumesAtThePhaseSpeedButNotIntoAWarmup() {
        val r = SessionRules.onResume(false, Session.PAUSED, false, hiitPhaseKph = 9.0,
            pausedKph = 5.4, warmupKph = 2.0)!!
        assertTrue(r.hiitPhase)
        assertEquals(9.0, r.kph, 0.0)
        val w = SessionRules.onResume(false, Session.PAUSED, true, hiitPhaseKph = 9.0,
            pausedKph = 5.4, warmupKph = 2.0)!!
        assertFalse(w.hiitPhase)
        assertEquals(5.4, w.kph, 0.0)
    }

    // ---- A pause left alone -------------------------------------------------

    @Test fun aLongPauseDimsAtTenMinutesExactly() {
        val dim = SessionRules.PAUSE_DIM_MS
        assertEquals(10 * 60 * 1000L, dim)
        assertEquals(SessionRules.PauseAction.NONE, SessionRules.pauseAction(0L))
        assertEquals(SessionRules.PauseAction.NONE, SessionRules.pauseAction(dim - 1))
        assertEquals(SessionRules.PauseAction.DIM, SessionRules.pauseAction(dim))
    }

    @Test fun aLongPauseEndsTheWorkoutAtThirtyMinutesExactly() {
        val end = SessionRules.PAUSE_END_MS
        assertEquals(30 * 60 * 1000L, end)
        assertEquals(SessionRules.PauseAction.DIM, SessionRules.pauseAction(end - 1))
        assertEquals(SessionRules.PauseAction.FINISH, SessionRules.pauseAction(end))
        assertEquals(SessionRules.PauseAction.FINISH, SessionRules.pauseAction(end * 3))
    }

    @Test fun resumeResetsThePauseTimer() {
        // Paused at 100 s, nearly half an hour goes by.
        var pausedAt = 100_000L
        val late = pausedAt + SessionRules.PAUSE_END_MS - 1_000L
        assertEquals(SessionRules.PauseAction.DIM,
            SessionRules.pauseAction(SessionRules.pausedForMs(pausedAt, late)))
        // RESUME clears it, as Bridge.resume does...
        assertNotNull(SessionRules.onResume(false, Session.PAUSED, false, null, 5.0, 2.0))
        pausedAt = 0L
        assertEquals(0L, SessionRules.pausedForMs(pausedAt, late + 60_000L))
        // ...and a second PAUSE starts it from zero, not from the first one.
        pausedAt = late + 60_000L
        assertEquals(SessionRules.PauseAction.NONE,
            SessionRules.pauseAction(SessionRules.pausedForMs(pausedAt, pausedAt + 2_000L)))
    }

    @Test fun aPausedForNeverGoesNegative() {
        assertEquals(0L, SessionRules.pausedForMs(pausedAt = 5_000L, now = 4_000L))
    }


    /**
     * 12 Sep 2026: warm-up from 0 s, COOL DOWN at 15 s, RESUME at 18 s, ended
     * at 49 s, summarised as "63 m in 31 s" — the clock restarted at RESUME
     * without banking the 18 s before it. Applies the decisions the way
     * [Bridge.resume] and [MainActivity.beginCooldown] do.
     */
    @Test fun theTwelveSeptemberWalkIsSummarisedAtItsFullLength() {
        var session = Session.WARMUP
        var activeSince = 0L
        var accumulatedMs = 0L

        // COOL DOWN at 15 s: from a moving session the clock keeps running.
        assertEquals(SessionRules.End.START_COOLDOWN, SessionRules.onEnd(session, false))
        if (!Session.isMoving(session)) activeSince = 15_000L
        session = Session.COOLDOWN

        // RESUME at 18 s.
        val now = 18_000L
        val r = SessionRules.onResume(false, session, false, null, 2.0, 2.0)!!
        if (r.bank) accumulatedMs += now - activeSince
        session = r.session
        activeSince = now

        // Ended at 49 s.
        val elapsedSec = (accumulatedMs + 49_000L - activeSince) / 1000.0
        assertEquals(Session.ACTIVE, session)
        assertEquals(49.0, elapsedSec, 0.0)
    }

    @Test fun theKeyIsBackInWhenTheBoardLeavesDmk() {
        val dmk = FitPro.Mode.DMK
        assertTrue(SessionRules.keyBackIn(dmk, FitPro.Mode.PAUSE))       // what the console did on 22 Dec
        assertTrue(SessionRules.keyBackIn(dmk, FitPro.Mode.IDLE))
        assertFalse(SessionRules.keyBackIn(dmk, dmk))                    // still out
        assertFalse(SessionRules.keyBackIn(dmk, null))                   // no reading says nothing
        assertFalse(SessionRules.keyBackIn(FitPro.Mode.RUNNING, FitPro.Mode.PAUSE))  // an ordinary pause
        assertFalse(SessionRules.keyBackIn(null, FitPro.Mode.PAUSE))
    }

    @Test fun anInclinePressOnTheTreadmillsKeysIsAHand() {
        // 23 Dec 2026: one press took the board's target from 0.0 to 0.5.
        assertTrue(SessionRules.isHandGradeEcho(0.5, 0.0))
        assertTrue(SessionRules.isHandGradeEcho(-0.5, 0.0))
        assertTrue(SessionRules.isHandGradeEcho(3.0, 1.0))
        // The board's own echo of what the console wrote is not, even
        // rounded to a half percent, or to a tenth.
        assertFalse(SessionRules.isHandGradeEcho(0.0, 0.0))
        assertFalse(SessionRules.isHandGradeEcho(1.5, 1.37))
        assertFalse(SessionRules.isHandGradeEcho(1.0, 1.25))
        assertFalse(SessionRules.isHandGradeEcho(1.4, 1.37))
    }
}
