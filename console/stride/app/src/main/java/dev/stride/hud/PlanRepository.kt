package dev.stride.hud

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * The bundled Training Plans, read from `assets/plans/` and kept once read.
 *
 * Assets ship inside the APK, so this works on first boot with no network
 * and no Home Assistant. Nothing here can change at run time, which is why
 * the cache is never invalidated.
 *
 * The reading goes through [read] rather than an [AssetManager] directly, so
 * `PlanDataTest` can point the same code at the source folder on a JVM.
 *
 * @param read the text of `plans/<name>`, or null when there is no such file
 */
class PlanRepository(private val read: (String) -> String?) {

    private var index: List<PlanData.IndexEntry>? = null
    private val plans = HashMap<String, PlanData.Plan?>()

    /** The catalogue, or empty when the index is missing or refused. */
    @Synchronized fun index(): List<PlanData.IndexEntry> {
        index?.let { return it }
        val r = try { read("index.json")?.let { PlanData.parseIndex(JSONArray(it)) } } catch (_: Exception) { null }
        val list = (r as? PlanData.Result.Ok)?.value ?: emptyList()
        if (r is PlanData.Result.Bad) problem = "index.json: ${r.why}"
        index = list
        return list
    }

    /**
     * One plan, or null when the index does not list it or its file is
     * refused. Listing comes first: an id from the page is only a request.
     */
    @Synchronized fun plan(id: String): PlanData.Plan? {
        if (index().none { it.id == id }) return null
        if (plans.containsKey(id)) return plans[id]
        val r = try { read("$id.json")?.let { PlanData.parsePlan(JSONObject(it)) } } catch (_: Exception) { null }
        val p = (r as? PlanData.Result.Ok)?.value?.takeIf { it.id == id }
        if (r is PlanData.Result.Bad) problem = "$id.json: ${r.why}"
        plans[id] = p
        return p
    }

    /**
     * The plan as [version] of it, for somebody enrolled on that version.
     *
     * An enrolment is pinned to the version it started on. When a plan is
     * revised, its old file is kept beside the new one as `<id>@<version>.json`,
     * so nobody part way through has their weeks rewritten under them.
     */
    @Synchronized fun plan(id: String, version: Int): PlanData.Plan? {
        val now = plan(id) ?: return null
        if (now.version == version) return now
        val key = "$id@$version"
        if (plans.containsKey(key)) return plans[key]
        val r = try { read("$key.json")?.let { PlanData.parsePlan(JSONObject(it)) } } catch (_: Exception) { null }
        val p = (r as? PlanData.Result.Ok)?.value?.takeIf { it.id == id && it.version == version }
        plans[key] = p
        return p
    }

    /**
     * The plan's file as shipped, for the page, or null unless [plan] accepts
     * it: the page is only ever handed a plan Kotlin would itself run.
     */
    @Synchronized fun text(id: String): String? = if (plan(id) == null) null else read("$id.json")

    /** [text] as [version] of it: what somebody enrolled on that version sees. */
    @Synchronized fun text(id: String, version: Int): String? {
        val now = plan(id) ?: return null
        if (now.version == version) return read("$id.json")
        return if (plan(id, version) == null) null else read("$id@$version.json")
    }

    /**
     * The last thing refused, for the log. Refusals should be impossible in a
     * build that passed `PlanDataTest`; this is how one would be noticed if not.
     */
    @Volatile var problem: String? = null
        private set

    companion object {
        fun fromAssets(assets: AssetManager) = PlanRepository { name ->
            try { assets.open("plans/$name").bufferedReader().use { it.readText() } } catch (_: Exception) { null }
        }
    }
}
