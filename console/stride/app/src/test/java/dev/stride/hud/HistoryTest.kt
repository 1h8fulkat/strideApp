package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        // And the 14 Dec 2026 fields: an old walk has no id, so it does not open.
        assertEquals("", w.id)
        assertEquals(0.0, w.avgIncline, 0.0)
        assertTrue(w.zoneSecs.isEmpty())
        assertTrue(w.zoneFloors.isEmpty())
        assertEquals("", w.coachLine)
        assertTrue(w.earned.isEmpty())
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

    /** A plan run and its session point at each other (training plans step 4). */
    @Test fun aPlanRunKeepsItsDayAndTheIdIsTheSessionsLink() {
        val f = File(tmp.root, "history.json")
        val h = history(f)
        h.record(walk(0, "plan").copy(planRef = History.PlanRef("5k-beginner", 1, 2, 3)))
        val id = h.lastId
        assertEquals(8, id.length)
        val w = history(f).recent("alex", 10).single()
        assertEquals(History.PlanRef("5k-beginner", 1, 2, 3), w.planRef)
        assertEquals(id, w.id)
        h.record(walk(1, "casual", who = ""))
        assertEquals("", h.lastId)                              // a guest's walk gives nothing to link to
        // A walk off a plan writes no planRef, and reads back without one.
        assertEquals(false, walk(2, "casual").json().has("planRef"))
        assertEquals(null, History.Walk.from(walk(2, "casual").json()).planRef)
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

    // --- stored detail, for opening a past walk (14 Dec 2026) ---------------

    private fun trace(n: Int) = List(n) { HrTrace.Sample(it * 5.0, 100 + it, 6.0 + it * 0.1, 1.5) }
    private fun traceDir() = File(tmp.root, "traces")

    @Test fun theSummaryDetailSurvivesASaveAndReload() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "casual").copy(
            avgIncline = 2.34, zoneSecs = listOf(10, 20, 30, 40, 0, 0),
            zoneFloors = listOf(0, 95, 114, 133, 152, 171), coachLine = "Strong finish."))
        val w = history(f).recent("alex", 10).single()
        assertEquals(8, w.id.length)
        assertEquals(2.3, w.avgIncline, 1e-9)
        assertEquals(listOf(10, 20, 30, 40, 0, 0), w.zoneSecs)
        assertEquals(listOf(0, 95, 114, 133, 152, 171), w.zoneFloors)
        assertEquals("Strong finish.", w.coachLine)
    }

    @Test fun theStoredPillsAreTheOnesTheSummaryShowed() {
        val h = history()
        for (d in 0..2) h.record(walk(d * 3, "casual", distance = 2000.0))
        val shown = h.record(walk(10, "casual", distance = 9000.0, elapsed = 4000.0, avgSpeed = 8.0),
            lead = listOf("New best on this route"))
        assertEquals("New best on this route", shown.first())
        assertEquals(History.MAX_SHOWN, shown.size)
        assertEquals(shown, h.recent("alex", 1).single().earned)
    }

    @Test fun aWalkNotRecordedStillGetsItsLeadLine() {
        val h = history()
        assertEquals(listOf("lead"), h.record(walk(0, "route", who = ""), lead = listOf("lead")))
        assertEquals(listOf("lead"), h.record(walk(0, "route", distance = 100.0), lead = listOf("lead")))
    }

    @Test fun aTraceIsStoredWithItsWalkAndReadBack() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "casual"), trace = trace(4), bucketSec = 10.0)
        val h = history(f)
        val id = h.recent("alex", 1).single().id
        val t = h.trace("alex", id)
        assertNotNull(t)
        assertEquals(10.0, t!!.bucketSec, 0.0)
        assertEquals(4, t.samples.size)
        assertEquals(103, t.samples[3].bpm)
        assertEquals(6.3, t.samples[3].kph, 1e-9)
        assertEquals(1.5, t.samples[3].grade, 1e-9)
    }

    @Test fun splitsAndRecoveryAreStoredBesideTheTraceAndReadBack() {
        val f = File(tmp.root, "history.json")
        val kept = RunDetail.Kept(
            mi = listOf(RunDetail.Split(1, 530.0, RunTotals.M_PER_MI, 151), RunDetail.Split(2, 60.0, 190.0, 0)),
            km = listOf(RunDetail.Split(1, 330.0, 1000.0, 150)),
            recovery = listOf(intArrayOf(0, 176), intArrayOf(1, 175)))
        history(f).record(walk(0, "casual"), trace = trace(4), kept = kept)
        val h = history(f)
        val t = h.trace("alex", h.recent("alex", 1).single().id)!!
        assertEquals(2, t.kept.mi.size)
        assertEquals(530.0, t.kept.mi[0].secs, 1e-9)
        assertEquals(151, t.kept.mi[0].avgPulse)
        assertEquals(0, t.kept.mi[1].avgPulse)
        assertEquals(1, t.kept.km.size)
        assertEquals(listOf(0, 176, 1, 175), t.kept.recovery.flatMap { it.toList() })
    }

    @Test fun aTraceFromBeforeSplitsReadsAsHavingNone() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "casual"), trace = trace(3))
        val h = history(f)
        val t = h.trace("alex", h.recent("alex", 1).single().id)!!
        assertTrue(t.kept.mi.isEmpty() && t.kept.km.isEmpty() && t.kept.recovery.isEmpty())
    }

    @Test fun aTraceIsOnlyHandedToItsOwnWalker() {
        val h = history()
        h.record(walk(0, "casual"), trace = trace(3))
        val id = h.recent("alex", 1).single().id
        assertNull(h.trace("sam", id))
        assertNull(h.trace("alex", "../history"))
        assertNull(h.trace("alex", ""))
    }

    @Test fun guestsAndShortWalksWriteNoTrace() {
        val h = history()
        h.record(walk(0, "casual", who = ""), trace = trace(3))
        h.record(walk(0, "casual", distance = 100.0), trace = trace(3))
        assertTrue((traceDir().listFiles() ?: emptyArray()).isEmpty())
    }

    @Test fun aTraceGoesWhenItsWalkIsTrimmed() {
        val h = history()
        h.record(walk(0, "casual"), trace = trace(3))
        val first = h.recent("alex", 1).single().id
        assertTrue(File(traceDir(), "$first.json").exists())
        for (i in 1..History.KEEP) h.record(walk(i, "casual"))
        assertFalse(File(traceDir(), "$first.json").exists())
        assertEquals(History.KEEP, h.recent("alex", History.KEEP + 10).size)
    }

    @Test fun anOrphanTraceIsSweptAtLoad() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "casual"), trace = trace(3))
        traceDir().mkdirs()
        File(traceDir(), "deadbeef.json").writeText("{}")
        File(traceDir(), "cafef00d.json.tmp").writeText("{")
        val h = history(f)
        val id = h.recent("alex", 1).single().id
        assertEquals(listOf("$id.json"), traceDir().list()!!.toList())
    }

    @Test fun anUnreadableTraceIsNullAndTheHistoryStillLoads() {
        val f = File(tmp.root, "history.json")
        history(f).record(walk(0, "casual"), trace = trace(3))
        val id = history(f).recent("alex", 1).single().id
        File(traceDir(), "$id.json").writeText("{\"samples\":[[1,")
        val h = history(f)
        assertNull(h.trace("alex", id))
        assertEquals(1, h.recent("alex", 10).size)
    }
}
