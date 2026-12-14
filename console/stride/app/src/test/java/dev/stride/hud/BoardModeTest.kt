package dev.stride.hud

import dev.stride.hud.FitPro.Mode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which board states take a start. Measured 13 Dec 2026: two route walks chosen
 * while the board sat in RESULTS (where it goes itself ten minutes after a
 * pause) never started the belt; every RUNNING write came back failed.
 */
class BoardModeTest {
    @Test fun idleAndPauseTakeAStart() {
        assertTrue(Mode.acceptsStart(Mode.IDLE))
        assertTrue(Mode.acceptsStart(Mode.PAUSE))
        assertTrue(Mode.acceptsStart(Mode.RUNNING))
    }

    @Test fun resultsAndSleepNeedIdleFirst() {
        assertFalse(Mode.acceptsStart(Mode.RESULTS))
        assertFalse(Mode.acceptsStart(Mode.SLEEP))
        assertFalse(Mode.acceptsStart(Mode.LOCKED))
        assertFalse(Mode.acceptsStart(Mode.UNKNOWN))
    }

    @Test fun noFrameYetOrTheKeyOutIsLeftAlone() {
        // Nothing known: send the start as before rather than guess.
        assertTrue(Mode.acceptsStart(null))
        // The key out is not something IDLE fixes, and nothing starts then anyway.
        assertTrue(Mode.acceptsStart(Mode.DMK))
    }
}
