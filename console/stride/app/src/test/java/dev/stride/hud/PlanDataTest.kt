package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlanDataTest {

    /** Gradle runs unit tests from the module directory, so this is the real folder. */
    private val dir = File("src/main/assets/plans")
    private val repo = PlanRepository { name -> File(dir, name).takeIf { it.isFile }?.readText() }

    // --- the shipped files --------------------------------------------------------

    @Test fun everyShippedPlanParsesAndAgreesWithTheIndex() {
        assertTrue("no plans folder at ${dir.absolutePath}", dir.isDirectory)
        val index = (PlanData.parseIndex(JSONArray(File(dir, "index.json").readText())) as PlanData.Result.Ok).value
        assertTrue(index.isNotEmpty())
        val files = dir.listFiles { f -> f.name.endsWith(".json") && f.name != "index.json" }!!.sortedBy { it.name }
        val plans = files.map { f ->
            when (val r = PlanData.parsePlan(JSONObject(f.readText()))) {
                is PlanData.Result.Ok -> {
                    assertEquals("${f.name} holds another plan's id", f.name.removeSuffix(".json"), r.value.id)
                    r.value
                }
                is PlanData.Result.Bad -> throw AssertionError("${f.name}: ${r.why}")
            }
        }
        assertEquals(emptyList<String>(), PlanData.validate(index, plans))
        // And the repository serves every one of them.
        for (e in index) assertNotNull(e.id, repo.plan(e.id))
        assertNull(repo.problem)
    }

    /**
     * The spec's catalogue: 21 plans. Half and marathon offer two plans at
     * some levels, told apart by focus. A file lost from the folder would
     * only shrink the pick screen, which nobody would notice, so the list is
     * pinned here.
     */
    @Test fun theCatalogueIsAll21Plans() {
        val want = listOf(
            "5k-beginner", "5k-intermediate", "5k-advanced",
            "10k-beginner", "10k-intermediate", "10k-advanced",
            "15k-10mi-beginner", "15k-10mi-intermediate", "15k-10mi-advanced",
            "half-beginner-endurance", "half-beginner-speed", "half-intermediate-endurance",
            "half-intermediate-speed", "half-advanced",
            "marathon-beginner-endurance", "marathon-beginner-speed", "marathon-intermediate-endurance",
            "marathon-intermediate-speed", "marathon-advanced-endurance", "marathon-advanced-speed",
        )
        assertEquals(want.sorted(), repo.index().map { it.id }.sorted())
    }

    /** Every plan ends on its own race, on the Sunday of its last week. */
    @Test fun everyPlanEndsOnItsRace() {
        val race = mapOf("5k" to 5000.0, "10k" to 10000.0, "15k-10mi" to 15000.0, "half" to 21097.5, "marathon" to 42195.0)
        for (e in repo.index()) {
            val last = repo.plan(e.id)!!.weeks.last().days[6].entry as? PlanData.Entry.Benchmark
            assertNotNull(e.id, last)
            assertEquals(e.id, "race", last!!.type)
            assertEquals(e.id, race[e.distance]!!, last.meters, 0.0)
        }
    }

    /** Owner, 20 Dec 2026: every hill in a plan targets a 5% grade, and nothing else climbs. */
    @Test fun everyHillIsFivePercentAndOnlyHillsClimb() {
        var hills = 0
        for (e in repo.index()) for (w in repo.plan(e.id)!!.weeks) for (d in w.days) {
            val i = d.entry as? PlanData.Entry.Interval ?: continue
            if (i.workGrade > 0) { hills++; assertEquals(e.id, 5.0, i.workGrade, 0.0) }
        }
        assertEquals(15, hills)   // half advanced 3, each advanced marathon 6
    }

    @Test fun anIntervalsRepGradeIsOptionalAndBounded() {
        fun iv(extra: String) = """{"type":"interval","reps":6,"work_m":400,"recover_m":400$extra}"""
        assertEquals(0.0, ((PlanData.parsePlan(plan(*six(iv("")))) as PlanData.Result.Ok)
            .value.weeks[0].days[0].entry as PlanData.Entry.Interval).workGrade, 0.0)
        assertEquals(5.0, ((PlanData.parsePlan(plan(*six(iv(",\"work_grade\":5")))) as PlanData.Result.Ok)
            .value.weeks[0].days[0].entry as PlanData.Entry.Interval).workGrade, 0.0)
        assertNotNull(why(plan(*six(iv(",\"work_grade\":-1")))))
        assertNotNull(why(plan(*six(iv(",\"work_grade\":16")))))
    }

    @Test fun beginner5kIsTheScheduleAsTranscribed() {
        val p = repo.plan("5k-beginner")!!
        assertEquals(8, p.weeks.size)
        // Saturday's long run climbs a quarter mile a week to 3 mi; the miles
        // were converted once, to the millimetre.
        val sat = p.weeks.take(7).map { (it.days[5].entry as PlanData.Entry.Steady).meters!! }
        assertEquals(listOf(2414.016, 2816.352, 3218.688, 3621.024, 4023.36, 4425.696, 4828.032), sat)
        // Sunday's walk adds five minutes a week.
        assertEquals((6..12).map { it * 300 }, p.weeks.take(7).map { (it.days[6].entry as PlanData.Entry.Walk).sec })
        val race = p.weeks[7].days[6].entry as PlanData.Entry.Benchmark
        assertEquals("race", race.type)
        assertEquals(5000.0, race.meters, 0.0)
        assertEquals("rest", p.weeks[7].days[5].entry.type)
    }

    // --- refusals -------------------------------------------------------------------

    private fun plan(vararg days: String, weeks: Int = 1) = JSONObject(
        """{"id":"5k-beginner","version":1,"distance":"5k","level":"beginner","focus":null,
           "weeks":[${(1..weeks).joinToString(",") { """{"week":$it,"days":[${days.joinToString(",")}]}""" }}]}"""
    )
    private val rest = """{"type":"rest"}"""
    private fun six(day: String) = arrayOf(day, rest, rest, rest, rest, rest, rest)
    private fun why(o: JSONObject) = (PlanData.parsePlan(o) as? PlanData.Result.Bad)?.why

    @Test fun aWeekMustHaveSevenDays() {
        assertNotNull(why(plan(rest, rest, rest, rest, rest, rest)))
        assertNull(why(plan(*six(rest))))
    }

    @Test fun unknownTypesAndBadNumbersAreRefused() {
        assertNotNull(why(plan(*six("""{"type":"jog","distance_m":3000}"""))))
        assertNotNull(why(plan(*six("""{"type":"easy","distance_m":-1}"""))))
        assertNotNull(why(plan(*six("""{"type":"easy","distance_m":90000}"""))))
        assertNotNull(why(plan(*six("""{"type":"easy"}"""))))
        assertNotNull(why(plan(*six("""{"type":"easy","distance_m":3000,"duration_s":900}"""))))
        assertNotNull(why(plan(*six("""{"type":"walk","duration_s":90.5}"""))))
        assertNotNull(why(plan(*six("""{"type":"race"}"""))))
        assertNotNull(why(plan(*six("""{"type":"rest","note":"${"x".repeat(81)}"}"""))))
    }

    @Test fun intervalRepsAreOneToThirty() {
        fun reps(n: Int) = """{"type":"interval","reps":$n,"work_m":400,"recover_m":400}"""
        assertNull(why(plan(*six(reps(1)))))
        assertNull(why(plan(*six(reps(30)))))
        assertNotNull(why(plan(*six(reps(0)))))
        assertNotNull(why(plan(*six(reps(31)))))
        assertNotNull(why(plan(*six("""{"type":"interval","reps":8,"work_m":400}"""))))
        assertNotNull(why(plan(*six("""{"type":"interval","reps":8,"work_m":400,"recover_m":400,"recover_s":90}"""))))
        assertNull(why(plan(*six("""{"type":"interval","reps":8,"work_s":60,"recover_s":90}"""))))
    }

    @Test fun weeksAreNumberedInOrder() {
        val o = plan(*six(rest), weeks = 2)
        o.getJSONArray("weeks").getJSONObject(1).put("week", 3)
        assertNotNull(why(o))
    }

    @Test fun theIdMustSayWhatTheFieldsSay() {
        assertNotNull(why(plan(*six(rest)).put("id", "5k-advanced")))
        assertNotNull(why(plan(*six(rest)).put("level", "novice")))
        assertEquals("half-beginner-speed", PlanData.idFor("half", "beginner", "speed"))
    }

    @Test fun validateCatchesAnIndexThatDisagrees() {
        val p = (PlanData.parsePlan(plan(*six("""{"type":"easy","distance_m":3000}"""), weeks = 8)) as PlanData.Result.Ok).value
        val good = PlanData.IndexEntry("5k-beginner", "5k", "beginner", null, 8, 1, 3000.0, 1, "x")
        assertEquals(emptyList<String>(), PlanData.validate(listOf(good), listOf(p)))
        assertTrue(PlanData.validate(listOf(good.copy(weeks = 7)), listOf(p)).any { "file has 8" in it })
        assertTrue(PlanData.validate(listOf(good.copy(version = 2)), listOf(p)).isNotEmpty())
        assertTrue(PlanData.validate(listOf(good.copy(runsPerWeek = 3)), listOf(p)).isNotEmpty())
        assertTrue(PlanData.validate(listOf(good.copy(longestM = 4000.0)), listOf(p)).isNotEmpty())
        assertTrue(PlanData.validate(listOf(good), emptyList()).isNotEmpty())
        assertTrue(PlanData.validate(emptyList(), listOf(p)).isNotEmpty())
        // A 5k plan is eight weeks, whatever the index and file agree on.
        val short = (PlanData.parsePlan(plan(*six("""{"type":"easy","distance_m":3000}"""), weeks = 6)) as PlanData.Result.Ok).value
        assertTrue(PlanData.validate(listOf(good.copy(weeks = 6)), listOf(short)).any { "runs 8 weeks" in it })
    }

    /**
     * Somebody enrolled on an older version reads that version's file, kept
     * beside the new one, so the week strip shows the days planDay builds.
     */
    @Test fun aPinnedVersionReadsItsOwnFile() {
        val now = File(dir, "5k-beginner.json").readText()
        val v2 = JSONObject(now).put("version", 2).toString()
        val v1 = JSONObject(now).put("version", 1).toString()
        // The index lists the plan (a file it does not list is never read).
        val files = mapOf("index.json" to File(dir, "index.json").readText(),
            "5k-beginner.json" to v2, "5k-beginner@1.json" to v1)
        val r = PlanRepository { files[it] }
        assertEquals(v2, r.text("5k-beginner", 2))
        assertEquals(v1, r.text("5k-beginner", 1))
        assertNull(r.text("5k-beginner", 3))
        assertNull(r.text("nope", 1))
    }
}
