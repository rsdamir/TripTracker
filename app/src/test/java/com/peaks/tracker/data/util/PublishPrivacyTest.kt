package com.peaks.tracker.data.util

import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.Waypoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishPrivacyTest {

    /** Points every ~111 m northwards starting at (35.0, 51.0). */
    private fun straightTrack(count: Int): Track {
        val points = (0 until count).map { i ->
            Waypoint(lat = 35.0 + i * 0.001, lon = 51.0, timestamp = i.toLong())
        }
        return Track(name = "t", waypoints = points)
    }

    @Test
    fun trimEndsCutsBothEnds() {
        // 21 points, ~2.2 km total; 200 m trim removes ~2 points per end.
        val trimmed = PublishPrivacy.trimEnds(straightTrack(21).waypoints, 200.0)
        assertTrue(trimmed.size < 21)
        assertTrue(trimmed.first().lat > 35.0)
        assertTrue(trimmed.last().lat < 35.020)
        assertTrue(trimmed.size >= 2)
    }

    @Test
    fun trimEndsKeepsShortTrack() {
        // ~330 m total: shorter than twice the trim, must not be emptied.
        val points = straightTrack(4).waypoints
        assertEquals(points, PublishPrivacy.trimEnds(points, 200.0))
    }

    @Test
    fun trimEndsKeepsTinyPointCount() {
        val points = straightTrack(2).waypoints
        assertEquals(points, PublishPrivacy.trimEnds(points, 200.0))
    }

    @Test
    fun roundCoordRoundsToFourDecimals() {
        assertEquals(35.7219, PublishPrivacy.roundCoord(35.72194567), 0.0)
        assertEquals(51.3347, PublishPrivacy.roundCoord(51.33471), 0.0)
        assertEquals(-0.1235, PublishPrivacy.roundCoord(-0.123456), 0.0)
    }

    @Test
    fun sanitizePrivateLeavesTrackUnchanged() {
        val track = straightTrack(21)
        assertEquals(track, PublishPrivacy.sanitize(track, PublishPrivacy.VISIBILITY_PRIVATE))
    }

    @Test
    fun sanitizePublicTrimsAndRounds() {
        val track = Track(
            name = "t",
            waypoints = (0 until 21).map { i ->
                Waypoint(lat = 35.000123 + i * 0.001, lon = 51.000987, timestamp = i.toLong())
            }
        )
        val out = PublishPrivacy.sanitize(track, PublishPrivacy.VISIBILITY_PUBLIC)
        assertTrue(out.waypoints.size < track.waypoints.size)
        out.waypoints.forEach { wp ->
            assertEquals(wp.lat, PublishPrivacy.roundCoord(wp.lat), 0.0)
            assertEquals(wp.lon, PublishPrivacy.roundCoord(wp.lon), 0.0)
        }
    }

    @Test
    fun defaultVisibilityIsNotPublic() {
        assertEquals("unlisted", PublishPrivacy.DEFAULT_VISIBILITY)
    }
}
