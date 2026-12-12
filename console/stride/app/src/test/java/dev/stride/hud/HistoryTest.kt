package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [History] against a file in a temporary folder, with made-up walkers and
 * walks. The rule most worth pinning is the newest: records are compared only
 * within one kind of walk (12 Dec 2026), while streaks count every kind.
 */
class HistoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private val quiet: (Boolean, String) -> Unit = { _, _ -> }
    private fun history(f: File = File(tmp.root, "history.json")) = History(f, quiet)

    /** Noon on a fixed day, so whole-day offsets never cross midnight. */
    private val day0: Long = java.util.Calendar.getInstance().apply {
        set(2026, 0, 5, 12, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val dayMs = 86_400_000L

    private fun walk(
        day: Int,
        kind: String,
        distance: Double = 2000.0,
        who: String = "alex",
        elapsed: Double = 1200.0,
        avgSpeed: Double = 6.0,
        avgPulse: Int = 0,
        routeKey: String = "",
        vo2max: Double = 0.0,
    ) = History.Walk(
        who = who, startedAt = day0 + day * dayMs, elapsed = elapsed, distance = distance,
        calories = 100.0, climbM = 0.0, avgSpeed = avgSpeed, maxSpeed = avgSpeed,
        maxIncline = 0.0, avgPulse = avgPulse, maxPulse = avgPulse, plan = "",
        kind = kind, routeKey = routeKey, vo2max = vo2max,
    )

    @Test fun anOldHistoryFileStillLoadsWithTheNewFieldsDefaulted() {
        val f = File(tmp.root, "history.json")
        f.writeText("""[{"who":"alex","startedAt":1,"elapsed":1200,"distance":2000,
            "calories":100,"climbM":3,"avgSpeed":6.0,"maxSpeed":6.5,"maxIncline":2.0,
            "avgPulse":120,"maxPulse":140,"plan":"Hilly 5k"}]""")
        val w = history(f).recent("alex", 10).single()
        assertEquals("", w.kind)
        assertEquals("", w.routeKey)
        assertEquals(0.0, w.vo2max, 0.0)
        assertEquals("Hilly 5k", w.plan)
        assertEquals("casual", History.kindOf(w))
    }

    @Test fun kindRouteAndVo2SurviveASaveAndReload() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "route", routeKey = "r1:loop", vo2max = 41.26))
        val w = history(f).recent("alex", 10).single()
        assertEquals("route", w.kind)
        assertEquals("r1:loop", w.routeKey)
        assertEquals(41.3, w.vo2max, 1e-9)
    }

    @Test fun aRecordOnlyBeatsWalksOfTheSameKind() {
        val h = history()
        for (d in 0..2) h.record(walk(d * 3, "casual", distance = 2000.0))
        // Further than any casual walk, but the first HIIT run: no record.
        val hiit = h.record(walk(10, "hiit", distance = 3000.0))
        assertFalse(hiit.contains("Furthest you have gone"))
        // And a casual walk is measured against casual walks only: 2500 m beats
        // every casual walk, though not the 3000 m HIIT run.
        val casual = h.record(walk(13, "casual", distance = 2500.0))
        assertTrue(casual.contains("Furthest you have gone"))
    }

    @Test fun walksWithNoKindCountAsCasual() {
        val h = history()
        for (d in 0..2) h.record(walk(d * 3, "", distance = 2000.0))
        assertTrue(h.record(walk(10, "casual", distance = 2100.0)).contains("Furthest you have gone"))
    }

    @Test fun recordsNeedThreeEarlierWalksOfThatKind() {
        val h = history()
        for (d in 0..2) h.record(walk(d * 3, "casual", distance = 2000.0))
        h.record(walk(10, "route", distance = 2000.0))
        h.record(walk(13, "route", distance = 2000.0))
        // Two earlier routes: not enough, however many casual walks there are.
        assertFalse(h.record(walk(16, "route", distance = 5000.0)).contains("Furthest you have gone"))
        // Three earlier routes now.
        assertTrue(h.record(walk(19, "route", distance = 5100.0)).contains("Furthest you have gone"))
    }

    @Test fun samePaceLowerPulseComparesTheSameKindOnly() {
        val h = history()
        // Three guided walks at 6.0 km/h and 140 bpm, then three casual ones
        // at the same pace and 120 bpm.
        for (d in 0..2) h.record(walk(d * 3, "guided", avgPulse = 140))
        for (d in 0..2) h.record(walk(10 + d * 3, "casual", avgPulse = 120))
        // A casual walk at 125 is not "lower" than the casual walks, however it
        // compares with the guided ones.
        val casual = h.record(walk(30, "casual", avgPulse = 125))
        assertFalse(casual.any { it.startsWith("Same pace") })
        // A guided walk at 130 is 10 bpm under the guided walks.
        val guided = h.record(walk(33, "guided", avgPulse = 130))
        assertTrue(guided.toString(), guided.contains("Same pace, 10 bpm lower"))
    }

    @Test fun streaksAndTheWeekCountEveryKind() {
        val h = history()
        h.record(walk(0, "casual"))
        h.record(walk(1, "hiit"))
        val third = h.record(walk(2, "route"))
        assertTrue(third.toString(), third.contains("3 workouts this week"))
        assertTrue(third.toString(), third.contains("3 days in a row"))
    }

    @Test fun guestsAndShortWalksAreNotRecorded() {
        val h = history()
        assertTrue(h.record(walk(0, "casual", who = "")).isEmpty())
        assertTrue(h.record(walk(0, "casual", distance = 100.0)).isEmpty())
        assertTrue(h.recent("alex", 10).isEmpty())
        assertTrue(h.recent("", 10).isEmpty())
    }

    @Test fun neverMoreThanThreeLines() {
        val h = history()
        for (d in 0..2) h.record(walk(d, "casual", distance = 2000.0, elapsed = 1200.0, avgSpeed = 5.0))
        val big = h.record(walk(3, "casual", distance = 9000.0, elapsed = 4000.0, avgSpeed = 8.0))
        assertEquals(History.MAX_SHOWN, big.size)
    }
}
