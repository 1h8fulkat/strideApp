package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Test

/** The route flat offset (fork-merge C6). See [FlatOffset]. */
class FlatOffsetTest {
    private val min = -3.0
    private val max = 15.0
    private fun eq(want: Double, got: Double) = assertEquals(want, got, 1e-9)

    @Test fun offIsTheIdentity() {
        for (g in listOf(-6.0, -3.0, -0.5, 0.0, 2.5, 9.0, 15.0)) {
            eq(g.coerceIn(min, max), FlatOffset.deck(g, 0.0, min, max))
            eq(g, FlatOffset.outdoor(g, 0.0))
        }
    }

    @Test fun theOffsetIsAdded() {
        eq(1.0, FlatOffset.deck(0.0, 1.0, min, max))
        eq(3.0, FlatOffset.deck(2.0, 1.0, min, max))
        eq(-2.5, FlatOffset.deck(-3.0, 0.5, min, max))
    }

    @Test fun clampedAtBothEndsOfTheBoard() {
        // A 4.5% descent plus 1 is -3.5, below the deck's floor.
        eq(min, FlatOffset.deck(-4.5, 1.0, min, max))
        // A 14.5% climb plus 1 is 15.5, above its ceiling.
        eq(max, FlatOffset.deck(14.5, 1.0, min, max))
        eq(max, FlatOffset.deck(15.0, 0.5, min, max))
    }

    @Test fun theModelsGetTheOutdoorGradeBack() {
        for (g in listOf(-2.0, 0.0, 3.5)) for (o in FlatOffset.VALUES)
            eq(g, FlatOffset.outdoor(FlatOffset.deck(g, o, min, max), o))
    }

    @Test fun storedValuesSnapToTheThreeChoices() {
        eq(0.0, FlatOffset.of(0.0))
        eq(0.5, FlatOffset.of(0.5))
        eq(1.0, FlatOffset.of(1.0))
        eq(0.0, FlatOffset.of(2.0))
        eq(0.0, FlatOffset.of(-1.0))
        eq(0.0, FlatOffset.of(0.25))
    }
}
