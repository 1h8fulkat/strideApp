package dev.stride.hud

/**
 * The route flat offset: how much steeper than the outdoor grade the deck is
 * set while a route is walked.
 *
 * From Scott-Ain's fork, where a belt at 0% felt easier than the pavement it
 * stood in for, so his import added 1% to every grade (TREADMILL_FLAT in his
 * Gpx.kt). Here it is a setting (0, 0.5 or 1.0, default 0), and it is applied
 * when the route is walked, not when it is imported, so:
 *
 *  * cached routes do not need syncing again when it changes;
 *  * a route's stored segments, its `climb_m` and route bests stay outdoor
 *    figures, and walks before and after a change compare;
 *  * at 0 nothing anywhere differs from before.
 *
 * Owner decision C-1 (13 Dec 2026): the heart models (HillPace, the HR model,
 * the predictor) see the **outdoor** grade, so [outdoor] is what they are fed
 * while the offset is in force. The walk's climb and incline figures are
 * outdoor too, for the same reason routes' are.
 *
 * Route walks only: guided templates and HIIT phases are already deck settings.
 */
object FlatOffset {
    val VALUES = listOf(0.0, 0.5, 1.0)

    /** A stored value, snapped to one [VALUES] allows; anything else is 0. */
    fun of(stored: Double): Double = VALUES.firstOrNull { Math.abs(it - stored) < 1e-6 } ?: 0.0

    /** The deck setting for an outdoor grade, inside the board's own range. */
    fun deck(outdoor: Double, offset: Double, minGrade: Double, maxGrade: Double): Double =
        (outdoor + offset).coerceIn(minGrade, maxGrade)

    /** The outdoor grade a deck grade stands for while [offset] is in force. */
    fun outdoor(deck: Double, offset: Double): Double = deck - offset
}
