package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * Splits by distance and the heart's recovery in the cool-down: the two parts
 * of a run's summary that the 10-second trace is too coarse to give.
 *
 * Asked for by the owner on 19 Dec 2026, with the layout agreed before any of
 * it was written: a Splits page (time, distance, pace, average speed and
 * average pulse for each mile or kilometre, then the part-unit left over), and
 * a Recovery page (the pulse through the cool-down, marked at one and two
 * minutes). **The cool-down counts for nothing but the recovery** — the splits
 * are fed only while the run itself is on (see MainActivity's poll loop), and
 * the recovery only while the cool-down is.
 *
 * Splits are found live, from the board's own distance counter at 5 Hz, and
 * not rebuilt afterwards from the trace: a trace bucket is 10 to 20 seconds of
 * running by the end of a long run, which is 30 to 60 m of uncertainty about
 * where a mile ended. The crossing is interpolated between the two frames
 * either side of it, so a split's time is good to a fraction of a second.
 *
 * Pure, so it can be tested off the device.
 */
object RunDetail {

    /** One split: its number from 1, its moving time and distance, the
     *  mean pulse over its frames (0 when the strap said nothing in it), and
     *  the metres climbed in it — ascent only, the run's own climb figure
     *  (owner, 19 Dec 2026). */
    data class Split(val n: Int, val secs: Double, val metres: Double, val avgPulse: Int,
                     val climbM: Double = 0.0) {
        val kph: Double get() = if (secs > 0.0) metres / secs * 3.6 else 0.0
    }

    /**
     * Splits of one length, accumulated frame by frame.
     *
     * [lengthM] is a mile or a kilometre. Two of these run side by side so the
     * summary can follow the units setting whenever it is opened, not
     * whichever it was on the day — see [Pair].
     */
    class Splits(private val lengthM: Double) {
        private val done = ArrayList<Split>()
        private var startSec = Double.NaN
        private var startM = 0.0
        private var lastSec = 0.0
        private var lastM = 0.0
        private var startClimb = 0.0
        private var lastClimb = 0.0
        private var hrSum = 0L
        private var hrN = 0

        /**
         * One frame of the run. [atSec] is moving time and [metres] the run's
         * distance, both from the run's own zero; a pause simply stops the
         * frames, and moving time does not advance across it, so a pause costs
         * a split nothing.
         *
         * A frame that goes backwards in distance is ignored: the board resets
         * its own counter now and again, and the session already guards
         * against that the same way.
         */
        @Synchronized fun add(atSec: Double, metres: Double, bpm: Int, climbM: Double = 0.0) {
            if (startSec.isNaN()) {
                startSec = atSec; startM = metres; lastSec = atSec; lastM = metres
                startClimb = climbM; lastClimb = climbM
            }
            if (metres < lastM) return
            // Every boundary this frame crossed — normally none, and never
            // more than one at treadmill speeds, but a frame after a long
            // stall can arrive with a jump in it.
            var boundary = startM + lengthM
            while (metres >= boundary) {
                val frac = if (metres > lastM) (boundary - lastM) / (metres - lastM) else 1.0
                val at = lastSec + frac * (atSec - lastSec)
                // Shared out by the same fraction: climb accrues with ground.
                val up = lastClimb + frac * (climbM - lastClimb)
                done.add(Split(done.size + 1, at - startSec, lengthM, mean(), up - startClimb))
                startSec = at; startM = boundary; startClimb = up
                hrSum = 0L; hrN = 0
                boundary = startM + lengthM
            }
            if (bpm > 0) { hrSum += bpm; hrN++ }
            lastSec = atSec; lastM = metres; lastClimb = climbM
        }

        private fun mean() = if (hrN > 0) Math.round(hrSum.toDouble() / hrN).toInt() else 0

        /**
         * Every whole split, then the part-split from the last boundary to the
         * run's end at [endSec] and [endM] — the frozen totals, so the part
         * stops where the run did rather than where the cool-down did.
         *
         * A part shorter than [MIN_PART] of a unit is left off: a 5k ends
         * 0.11 mi past the third mile, which is worth a row, but a walk
         * stopped 3 m after a mile marker is not.
         */
        @Synchronized fun result(endSec: Double, endM: Double, endClimb: Double = lastClimb): List<Split> {
            val out = ArrayList(done)
            if (!startSec.isNaN()) {
                val m = endM - startM
                val s = endSec - startSec
                if (m >= lengthM * MIN_PART && s > 0.0)
                    out.add(Split(out.size + 1, s, m, mean(), (endClimb - startClimb).coerceAtLeast(0.0)))
            }
            return out
        }

        @Synchronized fun clear() {
            done.clear(); startSec = Double.NaN; startM = 0.0
            lastSec = 0.0; lastM = 0.0; startClimb = 0.0; lastClimb = 0.0; hrSum = 0L; hrN = 0
        }
    }

    /** Miles and kilometres together, fed the same frames. */
    class Pair {
        val mi = Splits(RunTotals.M_PER_MI)
        val km = Splits(1000.0)
        fun add(atSec: Double, metres: Double, bpm: Int, climbM: Double = 0.0) {
            mi.add(atSec, metres, bpm, climbM); km.add(atSec, metres, bpm, climbM)
        }
        fun clear() { mi.clear(); km.clear() }
    }

    /**
     * The pulse through the cool-down, one point a second, timed from the
     * cool-down's start.
     *
     * One a second because the figure it exists for — how far the pulse fell
     * in the first minute — is read off it, and a five-second bucket would
     * blur that by more than the fall in a fit walker's first few seconds.
     * Capped at [RECOVERY_CAP] seconds, far past any cool-down the setting
     * allows. Readings of 0 are no reading and are left out; a second with
     * none in it is simply missing.
     */
    class Recovery {
        private val pts = ArrayList<IntArray>()
        private var sec = -1
        private var sum = 0L
        private var n = 0

        @Synchronized fun add(sinceSec: Double, bpm: Int) {
            if (sinceSec < 0.0 || bpm <= 0) return
            val s = sinceSec.toInt()
            if (s >= RECOVERY_CAP) return
            if (s != sec) { flush(); sec = s }
            sum += bpm; n++
        }

        private fun flush() {
            if (sec >= 0 && n > 0) pts.add(intArrayOf(sec, Math.round(sum.toDouble() / n).toInt()))
            sum = 0L; n = 0
        }

        /** [second, bpm] pairs, oldest first, the second still filling included. */
        @Synchronized fun samples(): List<IntArray> {
            val out = ArrayList(pts)
            if (sec >= 0 && n > 0) out.add(intArrayOf(sec, Math.round(sum.toDouble() / n).toInt()))
            return out
        }

        @Synchronized fun clear() { pts.clear(); sec = -1; sum = 0L; n = 0 }
    }

    const val MIN_PART = 0.01
    const val RECOVERY_CAP = 1200

    fun splitsJson(splits: List<Split>): JSONArray {
        val a = JSONArray()
        for (s in splits) a.put(JSONArray()
            .put(s.n)
            .put(Math.round(s.secs * 10.0) / 10.0)
            .put(Math.round(s.metres * 10.0) / 10.0)
            .put(s.avgPulse)
            .put(Math.round(s.climbM * 10.0) / 10.0))
        return a
    }

    fun splitsFrom(a: JSONArray?): List<Split> {
        if (a == null) return emptyList()
        return List(a.length()) {
            val p = a.getJSONArray(it)
            Split(p.getInt(0), p.getDouble(1), p.getDouble(2), p.optInt(3, 0), p.optDouble(4, 0.0))
        }
    }

    fun recoveryJson(pts: List<IntArray>): JSONArray {
        val a = JSONArray()
        for (p in pts) a.put(JSONArray().put(p[0]).put(p[1]))
        return a
    }

    fun recoveryFrom(a: JSONArray?): List<IntArray> {
        if (a == null) return emptyList()
        return List(a.length()) {
            val p = a.getJSONArray(it)
            intArrayOf(p.getInt(0), p.getInt(1))
        }
    }

    /** What a run keeps beside its trace: splits both ways, and the recovery. */
    class Kept(val mi: List<Split>, val km: List<Split>, val recovery: List<IntArray>) {
        fun into(o: JSONObject): JSONObject = o
            .put("splitsMi", splitsJson(mi))
            .put("splitsKm", splitsJson(km))
            .put("recovery", recoveryJson(recovery))

        companion object {
            val NONE = Kept(emptyList(), emptyList(), emptyList())
            fun from(o: JSONObject) = Kept(
                splitsFrom(o.optJSONArray("splitsMi")),
                splitsFrom(o.optJSONArray("splitsKm")),
                recoveryFrom(o.optJSONArray("recovery")),
            )
        }
    }
}
