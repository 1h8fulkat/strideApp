package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [RouteBests] against a temporary file, with made-up walkers and routes.
 * What matters most: only a finished, faster walk replaces a best, and the
 * live readout is the moving time against the best's interpolated split.
 */
class RouteBestsTest {

    @get:Rule val tmp = TemporaryFolder()
    private val quiet: (Boolean, String) -> Unit = { _, _ -> }
    private fun file() = File(tmp.root, "route_bests.json")
    private fun bests() = RouteBests(file(), quiet)

    /** A 450 m route at a steady 60 s per 100 m: splits at 60, 120, 180, 240; 270 s at the finish. */
    private val steadySplits = listOf(60.0, 120.0, 180.0, 240.0)

    @Test fun theBestIsInterpolatedBetweenItsSplits() {
        val b = RouteBests.Best(listOf(60.0, 150.0), finishSec = 200.0, distanceM = 250.0)
        assertEquals(0.0, RouteBests.timeAt(b, 0.0), 1e-9)
        assertEquals(30.0, RouteBests.timeAt(b, 50.0), 1e-9)
        assertEquals(60.0, RouteBests.timeAt(b, 100.0), 1e-9)
        assertEquals(105.0, RouteBests.timeAt(b, 150.0), 1e-9)
        // The last stretch runs from the final split to the finish: 50 m in 50 s.
        assertEquals(175.0, RouteBests.timeAt(b, 225.0), 1e-9)
        assertEquals(200.0, RouteBests.timeAt(b, 250.0), 1e-9)
    }

    @Test fun deltaIsBehindPositiveAheadNegative() {
        val b = RouteBests.Best(steadySplits, 270.0, 450.0)
        assertEquals(15.0, RouteBests.delta(b, 150.0, 105.0)!!, 1e-9)    // 90 s at best, took 105
        assertEquals(-42.0, RouteBests.delta(b, 400.0, 198.0)!!, 1e-9)   // 240 s at best, took 198
        assertNull(RouteBests.delta(b, 460.0, 300.0))                    // past the best's ground
    }

    @Test fun theFirstFinishIsTheBestAndItSurvivesAReload() {
        val o = bests().offer("alex", "r1", steadySplits, 270.0, 450.0, finished = true)
        assertTrue(o is RouteBests.Outcome.First)
        assertEquals("First time round this route: 4:30", o.line())
        val b = bests().best("alex", "r1")!!
        assertEquals(steadySplits, b.splits)
        assertEquals(270.0, b.finishSec, 1e-9)
    }

    @Test fun aSlowerWalkIsNotStored() {
        val r = bests()
        r.offer("alex", "r1", steadySplits, 270.0, 450.0, true)
        val o = r.offer("alex", "r1", listOf(70.0, 140.0, 210.0, 280.0), 285.0, 450.0, true)
        assertEquals(RouteBests.Outcome.Slower(15.0), o)
        assertEquals("0:15 off your route best", o.line())
        assertEquals(270.0, bests().best("alex", "r1")!!.finishSec, 1e-9)
    }

    @Test fun aFasterWalkReplacesTheBest() {
        val r = bests()
        r.offer("alex", "r1", steadySplits, 270.0, 450.0, true)
        val o = r.offer("alex", "r1", listOf(50.0, 100.0, 150.0, 200.0), 228.0, 450.0, true)
        assertEquals(RouteBests.Outcome.NewBest(42.0), o)
        assertEquals("New route best, 0:42 faster", o.line())
        assertEquals(228.0, bests().best("alex", "r1")!!.finishSec, 1e-9)
    }

    @Test fun anUnfinishedWalkIsNeverStoredHoweverQuick() {
        val r = bests()
        assertEquals(RouteBests.Outcome.None,
            r.offer("alex", "r1", listOf(30.0), 40.0, 450.0, finished = false))
        assertNull(r.best("alex", "r1"))
        assertTrue(!file().exists())
    }

    @Test fun oneWayAndThereAndBackAreKeptApart() {
        val r = bests()
        r.offer("alex", "r1", steadySplits, 270.0, 450.0, true)
        r.offer("alex", "r1:loop", steadySplits + listOf(300.0, 360.0, 420.0, 480.0, 540.0), 560.0, 900.0, true)
        assertEquals(270.0, r.best("alex", "r1")!!.finishSec, 1e-9)
        assertEquals(560.0, r.best("alex", "r1:loop")!!.finishSec, 1e-9)
        // And walkers are kept apart too.
        assertNull(r.best("sam", "r1"))
    }

    @Test fun guestsHaveNoBests() {
        val r = bests()
        assertEquals(RouteBests.Outcome.None, r.offer("", "r1", steadySplits, 270.0, 450.0, true))
        assertNull(r.best("", "r1"))
    }

    @Test fun aCorruptFileMeansNoBest() {
        file().writeText("{\"alex|r1\": {\"splits\": [60, \"x\"")
        assertNull(bests().best("alex", "r1"))
        file().writeText("{\"alex|r1\": {\"splits\": [60, -5], \"finish\": 200, \"distance\": 250}}")
        assertNull(bests().best("alex", "r1"))
        // And a good walk afterwards starts it afresh.
        val r = bests()
        assertTrue(r.offer("alex", "r1", steadySplits, 270.0, 450.0, true) is RouteBests.Outcome.First)
    }

    @Test fun clockReadsLikeTheSummary() {
        assertEquals("0:42", RouteBests.clock(42.0))
        assertEquals("31:12", RouteBests.clock(1872.0))
        assertEquals("1:02:03", RouteBests.clock(3723.0))
    }
}
