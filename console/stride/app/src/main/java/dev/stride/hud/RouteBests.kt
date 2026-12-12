package dev.stride.hud

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Each walker's fastest completed walk of each route, kept on the console in
 * `route_bests.json` (12 Dec 2026, owner: a live ahead/behind readout plus a
 * line on the summary).
 *
 * A best is the moving time at every [SPLIT_M] of route distance and at the
 * finish, so a later walk can be compared at any point along the way and not
 * only at the end. Moving time is [MainActivity.elapsedSec]: pauses do not
 * count against a walk, the same rule as the summary's clock.
 *
 * Keyed by walker and route key, where the route key carries `:loop` for
 * there-and-back — twice the ground, and not the same contest. Only a
 * *completed* route that beats the stored one replaces it; a walk ended early
 * is never a best, however quick its first kilometre.
 *
 * Guests have no bests, for the same reason [History] does not record them.
 */
class RouteBests(
    private val file: File,
    private val log: (warn: Boolean, line: String) -> Unit =
        { warn, line -> if (warn) Log.w(TAG, line) else Log.i(TAG, line) },
) {

    /** One stored best: split times in seconds at 100, 200, … m, and the finish. */
    data class Best(val splits: List<Double>, val finishSec: Double, val distanceM: Double) {
        fun json(): JSONObject = JSONObject()
            .put("splits", JSONArray().apply { splits.forEach { put(Math.round(it * 10) / 10.0) } })
            .put("finish", Math.round(finishSec * 10) / 10.0)
            .put("distance", Math.round(distanceM))

        companion object {
            fun from(o: JSONObject): Best? {
                val arr = o.optJSONArray("splits") ?: return null
                val splits = (0 until arr.length()).map { arr.optDouble(it, Double.NaN) }
                val finish = o.optDouble("finish", Double.NaN)
                val dist = o.optDouble("distance", Double.NaN)
                if (splits.any { it.isNaN() || it < 0 } || finish.isNaN() || finish <= 0 ||
                    dist.isNaN() || dist <= 0) return null
                return Best(splits, finish, dist)
            }
        }
    }

    /** What [offer] made of a finished walk, for the summary line. */
    sealed class Outcome {
        /** Nothing to compare or store: a guest, no route, or not finished. */
        object None : Outcome()
        /** The first completed walk of this route, now the best. */
        data class First(val finishSec: Double) : Outcome()
        /** Faster than the stored best, which it replaces. */
        data class NewBest(val bySec: Double) : Outcome()
        /** Slower; the stored best stands. */
        data class Slower(val bySec: Double) : Outcome()

        /** One line for the summary, beside the achievements; null for [None]. */
        fun line(): String? = when (this) {
            is None -> null
            is First -> "First time round this route: ${clock(finishSec)}"
            is NewBest -> "New route best, ${clock(bySec)} faster"
            is Slower -> "${clock(bySec)} off your route best"
        }
    }

    @Volatile private var bests: Map<String, Best> = load()

    private fun load(): Map<String, Best> {
        if (!file.exists()) return emptyMap()
        return try {
            val o = JSONObject(file.readText())
            val out = HashMap<String, Best>()
            for (k in o.keys()) o.optJSONObject(k)?.let { Best.from(it) }?.let { out[k] = it }
            out
        } catch (e: Exception) {
            // A corrupt file is "no best", not a crash and not a guess.
            log(true, "route bests unreadable (${e.message}) — starting empty")
            emptyMap()
        }
    }

    /** The stored best for this walker on this route, or null. */
    fun best(who: String, routeKey: String): Best? =
        if (who.isBlank() || routeKey.isBlank()) null else bests[key(who, routeKey)]

    /**
     * A walk has reached the end of its route, or not: compare it with the
     * best, and store it if it is the first or the fastest.
     *
     * @param splits     moving seconds at each [SPLIT_M] crossing so far
     * @param finishSec  moving seconds at the finish line
     * @param finished   whether the route was walked to its end
     */
    @Synchronized
    fun offer(who: String, routeKey: String, splits: List<Double>, finishSec: Double,
              distanceM: Double, finished: Boolean): Outcome {
        if (!finished || who.isBlank() || routeKey.isBlank() || finishSec <= 0 || distanceM <= 0)
            return Outcome.None
        val k = key(who, routeKey)
        val was = bests[k]
        val outcome = when {
            was == null -> Outcome.First(finishSec)
            finishSec < was.finishSec -> Outcome.NewBest(was.finishSec - finishSec)
            else -> Outcome.Slower(finishSec - was.finishSec)
        }
        if (outcome !is Outcome.Slower) {
            bests = bests + (k to Best(splits, finishSec, distanceM))
            save()
        }
        log(false, "route best for $who on $routeKey: ${outcome.line()}")
        return outcome
    }

    private fun save() {
        val o = JSONObject()
        for ((k, b) in bests) o.put(k, b.json())
        try {
            // Written whole and moved into place, like History.save: power
            // goes off mid-walk on this console as a matter of course.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(o.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            log(true, "could not save route bests (${e.message})")
        }
    }

    companion object {
        private const val TAG = "StrideBests"

        /** A split every this many metres of route. */
        const val SPLIT_M = 100.0

        private fun key(who: String, routeKey: String) = "$who|$routeKey"

        /**
         * Seconds behind the best at [metres] into the route (negative is
         * ahead), with the best's time there interpolated between its splits.
         * Null when the walk has gone past the ground the best covers.
         */
        fun delta(best: Best, metres: Double, elapsedSec: Double): Double? {
            if (metres < 0 || metres > best.distanceM) return null
            return elapsedSec - timeAt(best, metres)
        }

        /** The best's moving time at [metres]: (0, 0), each split, the finish. */
        fun timeAt(best: Best, metres: Double): Double {
            val i = (metres / SPLIT_M).toInt()
            val m0 = i * SPLIT_M
            val t0 = if (i == 0) 0.0 else best.splits.getOrNull(i - 1) ?: best.finishSec
            val m1: Double
            val t1: Double
            if (i < best.splits.size) { m1 = (i + 1) * SPLIT_M; t1 = best.splits[i] }
            else { m1 = best.distanceM; t1 = best.finishSec }
            if (m1 <= m0) return t1
            return t0 + (t1 - t0) * ((metres - m0) / (m1 - m0)).coerceIn(0.0, 1.0)
        }

        /** m:ss, or h:mm:ss past the hour. */
        fun clock(sec: Double): String {
            val s = Math.round(sec).toInt()
            val h = s / 3600
            val m = s % 3600 / 60
            val r = s % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
        }
    }
}
