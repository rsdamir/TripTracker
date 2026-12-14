package com.peaks.tracker.data.util

import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.Waypoint
import kotlin.math.round

/**
 * Privacy shaping applied to a track before it leaves the device for the
 * community server. Pure logic so it can be unit-tested without Android.
 *
 * For anything other than a fully private trail:
 *  - the first and last [TRIM_METERS] of the route are cut, so the exact
 *    home / trailhead start and finish are not published;
 *  - coordinates are rounded to [COORD_DECIMALS] decimals (~11 m), which
 *    keeps the trail useful for navigation without pinpointing a doorstep.
 *
 * Private trails are uploaded unchanged: only the author can read them.
 */
object PublishPrivacy {

    const val TRIM_METERS = 200.0
    const val COORD_DECIMALS = 4

    const val VISIBILITY_PUBLIC = "public"
    const val VISIBILITY_UNLISTED = "unlisted"
    const val VISIBILITY_PRIVATE = "private"

    /** Safer default than public: reachable by link, not listed or searchable. */
    const val DEFAULT_VISIBILITY = VISIBILITY_UNLISTED

    fun sanitize(track: Track, visibility: String): Track {
        if (visibility == VISIBILITY_PRIVATE) return track
        val trimmed = trimEnds(track.waypoints, TRIM_METERS)
        val rounded = trimmed.map { wp ->
            wp.copy(
                lat = roundCoord(wp.lat),
                lon = roundCoord(wp.lon)
            )
        }
        return track.copy(waypoints = rounded)
    }

    fun roundCoord(value: Double, decimals: Int = COORD_DECIMALS): Double {
        val factor = Math.pow(10.0, decimals.toDouble())
        return round(value * factor) / factor
    }

    /**
     * Drop points within [trimMeters] of route distance from either end.
     * If the whole track is shorter than twice the trim (or trimming would
     * leave fewer than 2 points), keep the middle portion only when that is
     * still possible; otherwise return the points unchanged rather than
     * publishing an empty trail.
     */
    fun trimEnds(points: List<Waypoint>, trimMeters: Double): List<Waypoint> {
        if (points.size < 3 || trimMeters <= 0.0) return points
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cumulative[i] = cumulative[i - 1] + GeoUtils.haversineMeters(
                points[i - 1].lat, points[i - 1].lon,
                points[i].lat, points[i].lon
            )
        }
        val total = cumulative.last()
        if (total <= trimMeters * 2) return points
        val kept = points.filterIndexed { i, _ ->
            cumulative[i] >= trimMeters && (total - cumulative[i]) >= trimMeters
        }
        return if (kept.size >= 2) kept else points
    }
}
