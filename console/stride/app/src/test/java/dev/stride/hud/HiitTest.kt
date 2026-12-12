package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HiitTest {

    // The console's own defaults, before the board reports its range.
    private fun run(w: Hiit.Workout) = Hiit.expand(w, 1.6, 19.0, -3.0, 12.0)

    @Test fun presetsPlayOutToTheOwnersLengths() {
        // Warm-up 5 min, the intervals, then the cool-down.
        val b = run(Hiit.preset("preset-beginner")!!)
        assertEquals(1 + 12 + 4, b.size)
        assertEquals((5 + 12 + 4) * 60.0, b.last().endSec, 0.0)
        assertEquals("Warm-up", b[0].label)
        assertEquals(3.25, b[0].kph / 1.609344, 0.001)
        assertEquals(listOf(3.5, 3.2, 2.8, 2.5), b.takeLast(4).map { Math.round(it.kph / 1.609344 * 10) / 10.0 })
        val i = run(Hiit.preset("preset-intermediate")!!)
        assertEquals((5 + 15 + 5) * 60.0, i.last().endSec, 0.0)
        assertEquals(6.0, i[1].grade, 0.0)
        assertEquals(0.0, i[2].grade, 0.0)
        assertEquals(3.0, i.last().grade, 0.0)
        val a = run(Hiit.preset("preset-advanced")!!)
        assertEquals(1 + 18 + 4, a.size)
        assertEquals((5 + 36 + 4) * 60.0, a.last().endSec, 0.0)
        // 8.5 mph, stored in km/h, comes back as 8.5 mph.
        assertEquals(8.5, a[3].kph / 1.609344, 0.001)
    }

    @Test fun roundsCountUpWithinTheGroup() {
        val b = run(Hiit.preset("preset-beginner")!!).drop(1).take(12)
        assertEquals(1, b[0].round); assertEquals(1, b[1].round)
        assertEquals(2, b[2].round)
        assertEquals(6, b[11].round)
        assertTrue(b.all { it.rounds == 6 && it.groupName == "Intervals" })
        assertEquals("Jog", b[0].label)
    }

    @Test fun unnamedPhasesAndGroupsGetLabels() {
        val w = Hiit.Workout("x", "Mine", null, listOf(
            Hiit.Item.Single(Hiit.Phase("", 60, 5.0, 0.0)),
            Hiit.Item.Grouped(Hiit.Group("", 2, listOf(
                Hiit.Phase("", 30, 10.0, 0.0), Hiit.Phase("Rest", 30, 5.0, 0.0)))),
            Hiit.Item.Grouped(Hiit.Group("Hills", 1, listOf(Hiit.Phase("", 30, 6.0, 8.0)))),
        ))
        val s = run(w)
        assertEquals(listOf("Phase 1", "Phase 2", "Rest", "Phase 2", "Rest", "Phase 4"), s.map { it.label })
        assertEquals("", s[0].groupName)
        assertEquals(0, s[0].round)
        assertEquals("Group 1", s[1].groupName)
        assertEquals("Hills", s[5].groupName)
        assertEquals(1, s[1].group); assertEquals(2, s[5].group)
        assertEquals(60.0 + 120.0 + 30.0, s.last().endSec, 0.0)
        assertEquals(w.totalSec.toDouble(), s.last().endSec, 0.0)
    }

    @Test fun phasesAreClampedToTheBoard() {
        val w = Hiit.Workout("x", "Fast", null, listOf(
            Hiit.Item.Single(Hiit.Phase("", 30, 25.0, 20.0)),
            Hiit.Item.Single(Hiit.Phase("", 30, 0.5, -8.0)),
        ))
        val s = run(w)
        assertEquals(19.0, s[0].kph, 0.0); assertEquals(12.0, s[0].grade, 0.0)
        assertEquals(1.6, s[1].kph, 0.0); assertEquals(-3.0, s[1].grade, 0.0)
        // An empty range must not throw — see paceKph.
        Hiit.expand(w, 5.0, 2.0, 3.0, 1.0)
    }

    @Test fun indexAndGroupEndFollowTheClock() {
        val b = run(Hiit.preset("preset-beginner")!!)
        assertEquals(0, Hiit.indexAt(b, 0.0))
        assertEquals(0, Hiit.indexAt(b, 299.9))
        assertEquals(1, Hiit.indexAt(b, 300.0))
        assertEquals(2, Hiit.indexAt(b, 330.0))
        assertEquals(16, Hiit.indexAt(b, 1259.0))
        assertEquals(-1, Hiit.indexAt(b, 1260.0))
        assertEquals(-1.0, Hiit.groupEndSec(b, 0), 0.0)     // the warm-up is in no group
        assertEquals(1020.0, Hiit.groupEndSec(b, 4), 0.0)
        val w = Hiit.Workout("x", "Mine", null, listOf(
            Hiit.Item.Grouped(Hiit.Group("A", 2, listOf(Hiit.Phase("", 10, 5.0, 0.0)))),
            Hiit.Item.Grouped(Hiit.Group("A", 2, listOf(Hiit.Phase("", 10, 6.0, 0.0)))),
            Hiit.Item.Single(Hiit.Phase("", 10, 5.0, 0.0)),
        ))
        val s = run(w)
        // Same name, separate groups: the first ends at 20 s, not 40.
        assertEquals(20.0, Hiit.groupEndSec(s, 0), 0.0)
        assertEquals(40.0, Hiit.groupEndSec(s, 2), 0.0)
        assertEquals(-1.0, Hiit.groupEndSec(s, 4), 0.0)
    }

    @Test fun jsonRoundTrips() {
        for (p in Hiit.PRESETS) {
            val back = Hiit.parse(Hiit.toJson(p)) as Hiit.Result.Ok
            assertEquals(p, back.workout)
        }
    }

    @Test fun parseRefusesNonsense() {
        fun bad(json: String) = assertTrue(json, Hiit.parse(JSONObject(json)) is Hiit.Result.Bad)
        val ph = """{"type":"phase","sec":30,"kph":8,"grade":0}"""
        bad("""{"name":"","items":[$ph]}""")
        bad("""{"name":"x","items":[]}""")
        bad("""{"name":"x","items":[{"type":"phase","sec":2,"kph":8}]}""")
        bad("""{"name":"x","items":[{"type":"phase","sec":30,"kph":0}]}""")
        bad("""{"name":"x","items":[{"type":"phase","sec":30,"kph":45}]}""")
        bad("""{"name":"x","items":[{"type":"phase","sec":30}]}""")
        bad("""{"name":"x","items":[{"type":"group","rounds":0,"phases":[$ph]}]}""")
        bad("""{"name":"x","items":[{"type":"group","rounds":51,"phases":[$ph]}]}""")
        bad("""{"name":"x","items":[{"type":"group","rounds":2,"phases":[]}]}""")
        bad("""{"name":"x","items":[{"type":"loop"}]}""")
        // 4 h of hour-long phases is over the 3 h guard.
        val hour = """{"type":"phase","sec":3600,"kph":5}"""
        bad("""{"name":"x","items":[$hour,$hour,$hour,$hour]}""")
        val ok = Hiit.parse(JSONObject("""{"name":" Mine ","items":[$ph]}"""))
        assertEquals("Mine", (ok as Hiit.Result.Ok).workout.name)
    }

    @Test fun presetsCannotBeDeletedButCanBeEditedAndRestored() {
        var list = Hiit.PRESETS
        list = Hiit.delete(list, "preset-beginner")
        assertEquals(3, list.size)
        val edited = Hiit.PRESETS[0].copy(name = "Easy does it")
        list = Hiit.save(list, edited) { "new" }.first
        assertEquals("Easy does it", list[0].name)
        assertEquals("beginner", list[0].preset)
        list = Hiit.restore(list, "preset-beginner")
        assertEquals(Hiit.PRESETS[0], list[0])
    }

    @Test fun newWorkoutsGetAnIdAndCanBeDeleted() {
        val w = Hiit.Workout("", "Mine", "beginner", listOf(Hiit.Item.Single(Hiit.Phase("", 30, 5.0, 0.0))))
        val (list, saved) = Hiit.save(Hiit.PRESETS, w) { "w1" }
        assertEquals("w1", saved.id)
        assertNull(saved.preset)            // a page cannot make its own preset
        assertEquals(4, list.size)
        val (again, _) = Hiit.save(list, saved.copy(name = "Mine 2")) { "w2" }
        assertEquals(4, again.size)
        assertEquals("Mine 2", again[3].name)
        assertEquals(3, Hiit.delete(again, "w1").size)
        // An unknown "preset-" id is not a preset, and gets a fresh id.
        assertEquals("w3", Hiit.save(list, w.copy(id = "preset-nope")) { "w3" }.second.id)
    }

    @Test fun aDamagedFileFallsBackToThePresets() {
        val dir = java.nio.file.Files.createTempDirectory("hiit").toFile()
        try {
            val f = File(dir, "hiit.json")
            assertEquals(3, Hiit.Store(f).all().size)
            f.writeText("{ not json")
            assertEquals(Hiit.PRESETS, Hiit.Store(f).all())
            // A file missing a preset gets it back, and keeps the walker's own.
            val mine = Hiit.Workout("w1", "Mine", null, listOf(Hiit.Item.Single(Hiit.Phase("", 30, 5.0, 0.0))))
            f.writeText(Hiit.listJson(listOf(mine)).toString())
            val s = Hiit.Store(f)
            assertEquals(listOf("preset-beginner", "preset-intermediate", "preset-advanced", "w1"), s.all().map { it.id })
            s.save(mine.copy(name = "Renamed"))
            assertEquals("Renamed", Hiit.Store(f).byId("w1")!!.name)
            s.delete("w1")
            assertNull(Hiit.Store(f).byId("w1"))
            assertNotNull(Hiit.Store(f).byId("preset-advanced"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
