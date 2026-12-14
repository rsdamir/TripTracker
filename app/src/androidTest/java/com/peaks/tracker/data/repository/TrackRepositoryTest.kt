package com.peaks.tracker.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.peaks.tracker.data.db.TrackDatabase
import com.peaks.tracker.data.model.GeoPoint2
import com.peaks.tracker.data.model.RoomTrack
import com.peaks.tracker.data.model.RoomWaypoint
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.TrackMedia
import com.peaks.tracker.data.model.TrackMediaType
import com.peaks.tracker.data.model.Waypoint
import com.peaks.tracker.data.util.GpxExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented tests for [TrackRepository] (Room-backed).
 *
 * The repository exposes a suspend API: [TrackRepository.saveActiveTrack] /
 * [TrackRepository.getActiveTrack] / [TrackRepository.saveTrack] /
 * [TrackRepository.getAllTracks] / [TrackRepository.deleteTrack] / [TrackRepository.count].
 * GPX import itself lives in [GpxExporter.fromGpx] (driven by TrackingViewModel);
 * the repository contract for imported tracks is `saveTrack` + `getAllTracks`,
 * which is what these tests exercise.
 */
@RunWith(AndroidJUnit4::class)
class TrackRepositoryTest {

    private lateinit var repo: TrackRepository
    private lateinit var context: Context
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Context>()
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        repo = TrackRepository(context, scope)
        // Wipe the DB (test-only API) so count()/list assertions are deterministic.
        runTest { repo.clearAllForTest() }
    }

    @After
    fun tearDown() {
        runTest { repo.clearAllForTest() }
    }

    // --- helpers for append-only waypoint storage assertions ---

    private fun wp(i: Int, timestamp: Long = i * 1_000L) = Waypoint(
        lat = 35.0 + i * 0.001,
        lon = 51.0 + i * 0.001,
        elevation = 1_000.0 + i,
        timestamp = timestamp
    )

    private fun trackWith(id: String, points: List<Waypoint>, endTime: Long? = null) = Track(
        id = id,
        name = "Track $id",
        peakName = null,
        waypoints = points,
        startTime = 1_000L,
        endTime = endTime,
        trailPoints = emptyList()
    )

    private suspend fun waypointRows(trackId: String): List<RoomWaypoint> =
        TrackDatabase.getInstance(context).trackDao().getWaypoints(trackId)

    private fun waypointsJson(trackId: String): String? {
        val db = TrackDatabase.getInstance(context).openHelper.readableDatabase
        return db.query(
            "SELECT waypoints_json FROM tracks WHERE id = ?",
            arrayOf<Any>(trackId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    /** Simulate a track written by the old build: points only in JSON. */
    private suspend fun insertLegacyTrack(track: Track, isActive: Boolean) {
        TrackDatabase.getInstance(context).trackDao()
            .insert(RoomTrack.fromDomain(track).copy(isActive = isActive))
    }

    @Test
    fun saveActiveTrack_andGetActiveTrack_roundTrip() = runTest {
        val track = Track(
            id = "active-test-1",
            name = "Active Test",
            peakName = null,
            waypoints = listOf(Waypoint(35.0, 51.0, 1000.0, timestamp = System.currentTimeMillis())),
            startTime = System.currentTimeMillis(),
            endTime = null,
            trailPoints = emptyList()
        )
        repo.saveActiveTrack(track)
        val active = repo.getActiveTrack()
        assertThat(active, notNullValue())
        assertThat(active!!.id, equalTo("active-test-1"))
        assertThat(active.name, equalTo("Active Test"))
        assertThat(active.endTime, nullValue())
    }

    @Test
    fun saveActiveTrack_null_clearsActiveTrack() = runTest {
        repo.saveActiveTrack(trackWith("x", listOf(wp(0), wp(1))))
        repo.saveActiveTrack(null)
        assertThat(repo.getActiveTrack(), nullValue())
        // Null only clears the active flag; it must not delete the track or
        // its points (the FGS finalize sequence calls it right after
        // saveTrack completes a recording).
        val kept = repo.getAllTracks().firstOrNull { it.id == "x" }
        assertThat(kept, notNullValue())
        assertThat(kept!!.waypoints, equalTo(listOf(wp(0), wp(1))))
        assertThat(waypointRows("x").size, equalTo(2))
    }

    @Test
    fun saveTrack_completedTrack_appearsInGetAllTracks() = runTest {
        val track = Track(
            id = "completed-1",
            name = "Completed",
            peakName = "Peak",
            waypoints = listOf(Waypoint(35.0, 51.0, 1000.0, timestamp = System.currentTimeMillis())),
            startTime = System.currentTimeMillis() - 3600000,
            endTime = System.currentTimeMillis(),
            trailPoints = emptyList()
        )
        repo.saveTrack(track)
        val all = repo.getAllTracks()
        assertTrue(all.any { it.id == "completed-1" })
        val found = all.first { it.id == "completed-1" }
        assertThat(found.endTime, notNullValue())
        assertThat(found.peakName, equalTo("Peak"))
        assertThat(repo.count(), equalTo(1L))
    }

    @Test
    fun deleteTrack_removesFromAllTracks() = runTest {
        val track = Track("to-delete", "Delete Me", null, emptyList(), 0, 1000, emptyList())
        repo.saveTrack(track)
        assertTrue(repo.getAllTracks().any { it.id == "to-delete" })
        repo.deleteTrack("to-delete")
        assertFalse(repo.getAllTracks().any { it.id == "to-delete" })
        assertThat(repo.count(), equalTo(0L))
    }

    @Test
    fun activeTrackNotInGetAllTracks() = runTest {
        val active = Track("active-1", "Active", null, emptyList(), 0, null, emptyList())
        repo.saveActiveTrack(active)
        val completed = Track("completed-1", "Done", null, emptyList(), 0, 1000, emptyList())
        repo.saveTrack(completed)

        val all = repo.getAllTracks()
        // Active track lives separately from the completed list (is_active flag).
        assertFalse(all.any { it.id == "active-1" })
        assertTrue(all.any { it.id == "completed-1" })
    }

    @Test
    fun setActiveTrack_clearsPreviousActive() = runTest {
        val first = trackWith("first", listOf(wp(0), wp(1)))
        val second = trackWith("second", listOf(wp(2)))
        repo.saveActiveTrack(first)
        repo.saveActiveTrack(second)
        // Single-active invariant: only the second track is active.
        val active = repo.getActiveTrack()
        assertThat(active!!.id, equalTo("second"))
        // The displaced track is kept as inactive with its points intact
        // (clearing the flag must not lose a recording).
        val displaced = repo.getAllTracks().firstOrNull { it.id == "first" }
        assertThat(displaced, notNullValue())
        assertThat(displaced!!.waypoints, equalTo(listOf(wp(0), wp(1))))
        assertFalse(repo.getAllTracks().any { it.id == "second" })
    }

    @Test
    fun gpxImport_parsesThenSaveTrack_persistsImportedTrack() = runTest {
        // This mirrors the real import path: TrackingViewModel.importTrackFromGpx
        // parses with GpxExporter.fromGpx and persists through TrackRepository.saveTrack.
        val gpx = """<?xml version="1.0"?>
<gpx version="1.1" creator="test">
  <trk>
    <name>GPX Import Test</name>
    <trkseg>
      <trkpt lat="35.7219" lon="51.3347"><ele>1200</ele><time>2024-01-01T10:00:00Z</time></trkpt>
      <trkpt lat="35.7220" lon="51.3348"><ele>1205</ele><time>2024-01-01T10:00:10Z</time></trkpt>
    </trkseg>
  </trk>
</gpx>""".trimIndent()

        val imported = GpxExporter.fromGpx(gpx)
        assertThat(imported, notNullValue())
        assertThat(imported!!.name, equalTo("GPX Import Test"))
        assertThat(imported.waypoints.size, equalTo(2))
        assertThat(imported.waypoints[0].lat, equalTo(35.7219))
        assertThat(imported.waypoints[1].elevation, equalTo(1205.0))

        repo.saveTrack(imported)

        val persisted = repo.getAllTracks().firstOrNull { it.id == imported.id }
        assertThat(persisted, notNullValue())
        assertThat(persisted!!.name, equalTo("GPX Import Test"))
        assertThat(persisted.waypoints.size, equalTo(2))
        assertThat(persisted.waypoints[0].lat, equalTo(35.7219))
        assertThat(persisted.waypoints[1].lon, equalTo(51.3348))
        // Imported tracks are completed tracks with start/end derived from waypoints.
        assertThat(persisted.endTime, notNullValue())
        assertThat(persisted.startTime, equalTo(imported.startTime))
        assertThat(repo.count(), equalTo(1L))
    }

    // --- append-only waypoint storage ---

    @Test
    fun legacyJson_completedTrack_readsThenMigratesOnSave() = runTest {
        val legacy = trackWith("legacy", listOf(wp(0), wp(1), wp(2)), endTime = 9_000L)
        insertLegacyTrack(legacy, isActive = false)
        assertTrue(waypointRows("legacy").isEmpty())
        assertFalse(waypointsJson("legacy").isNullOrBlank() || waypointsJson("legacy") == "[]")

        // Reads hydrate from the legacy JSON, in recorded order.
        val read = repo.getAllTracks().first { it.id == "legacy" }
        assertThat(read.waypoints, equalTo(listOf(wp(0), wp(1), wp(2))))

        // Saving an extension migrates all points into rows, clears the
        // JSON, and neither loses nor duplicates points.
        repo.saveTrack(legacy.copy(waypoints = listOf(wp(0), wp(1), wp(2), wp(3))))
        assertThat(waypointsJson("legacy"), equalTo("[]"))
        assertThat(waypointRows("legacy").size, equalTo(4))
        val migrated = repo.getAllTracks().first { it.id == "legacy" }
        assertThat(migrated.waypoints, equalTo(listOf(wp(0), wp(1), wp(2), wp(3))))
    }

    @Test
    fun legacyJson_activeTrack_resumesAndAppends() = runTest {
        val legacy = trackWith("legacy-active", listOf(wp(0), wp(1)))
        insertLegacyTrack(legacy, isActive = true)

        val resumed = repo.getActiveTrack()
        assertThat(resumed, notNullValue())
        assertThat(resumed!!.waypoints, equalTo(listOf(wp(0), wp(1))))

        // First save after resume migrates the legacy points into rows.
        repo.saveActiveTrack(resumed)
        assertThat(waypointsJson("legacy-active"), equalTo("[]"))
        val migratedIds = waypointRows("legacy-active").map { it.id }
        assertThat(migratedIds.size, equalTo(2))

        // Subsequent appends are suffix-only: migrated rows are untouched.
        repo.saveActiveTrack(resumed.copy(waypoints = listOf(wp(0), wp(1), wp(2))))
        val rows = waypointRows("legacy-active")
        assertThat(rows.size, equalTo(3))
        assertThat(rows.take(2).map { it.id }, equalTo(migratedIds))
        assertThat(repo.getActiveTrack()!!.waypoints, equalTo(listOf(wp(0), wp(1), wp(2))))
    }

    @Test
    fun appendSave_insertsOnlySuffix_andPersistsMetadata() = runTest {
        val initial = trackWith("rec", listOf(wp(0), wp(1), wp(2)))
        repo.saveActiveTrack(initial)
        val firstIds = waypointRows("rec").map { it.id }
        assertThat(firstIds.size, equalTo(3))
        assertThat(waypointsJson("rec"), equalTo("[]"))

        // Throttled save with two new points plus metadata/media/trail edits.
        val updated = initial.copy(
            name = "Renamed",
            waypoints = listOf(wp(0), wp(1), wp(2), wp(3), wp(4)),
            trailPoints = listOf(GeoPoint2(35.0, 51.0), GeoPoint2(35.1, 51.1)),
            media = listOf(TrackMedia(TrackMediaType.PHOTO, "photo1.jpg", 5_000L))
        )
        repo.saveActiveTrack(updated)

        val rows = waypointRows("rec")
        assertThat(rows.size, equalTo(5))
        // Earlier rows were not rewritten: same ids, same order.
        assertThat(rows.take(3).map { it.id }, equalTo(firstIds))

        val active = repo.getActiveTrack()!!
        assertThat(active.name, equalTo("Renamed"))
        assertThat(active.waypoints, equalTo(updated.waypoints))
        assertThat(active.trailPoints, equalTo(updated.trailPoints))
        assertThat(active.media, equalTo(updated.media))

        // A media-only save (same points) inserts no new rows.
        repo.saveActiveTrack(
            updated.copy(media = updated.media + TrackMedia(TrackMediaType.VIDEO, "v.mp4", 6_000L))
        )
        assertThat(waypointRows("rec").map { it.id }, equalTo(rows.map { it.id }))
        assertThat(repo.getActiveTrack()!!.media.size, equalTo(2))
    }

    @Test
    fun prefixMismatchAndShrink_replaceWaypointRows() = runTest {
        repo.saveTrack(trackWith("edit", listOf(wp(0), wp(1), wp(2)), endTime = 9_000L))
        val originalIds = waypointRows("edit").map { it.id }.toSet()
        assertThat(originalIds.size, equalTo(3))

        // Edited middle point: rows are replaced transactionally.
        val edited = listOf(wp(0), wp(9), wp(2))
        repo.saveTrack(trackWith("edit", edited, endTime = 9_000L))
        var rows = waypointRows("edit")
        assertThat(rows.size, equalTo(3))
        assertTrue(rows.none { it.id in originalIds })
        assertThat(repo.getAllTracks().first { it.id == "edit" }.waypoints, equalTo(edited))

        // Shrinking also replaces: no stale trailing rows remain.
        repo.saveTrack(trackWith("edit", listOf(wp(0)), endTime = 9_000L))
        rows = waypointRows("edit")
        assertThat(rows.size, equalTo(1))
        assertThat(repo.getAllTracks().first { it.id == "edit" }.waypoints, equalTo(listOf(wp(0))))
    }

    @Test
    fun deleteTrack_removesWaypointRows() = runTest {
        repo.saveTrack(trackWith("gone", listOf(wp(0), wp(1), wp(2)), endTime = 9_000L))
        repo.saveActiveTrack(trackWith("gone-active", listOf(wp(3), wp(4))))
        assertThat(waypointRows("gone").size, equalTo(3))
        assertThat(waypointRows("gone-active").size, equalTo(2))

        repo.deleteTrack("gone")
        assertTrue(waypointRows("gone").isEmpty())
        assertFalse(repo.getAllTracks().any { it.id == "gone" })

        repo.deleteTrack("gone-active")
        assertTrue(waypointRows("gone-active").isEmpty())
        assertThat(repo.getActiveTrack(), nullValue())
        assertThat(repo.count(), equalTo(0L))
    }

    @Test
    fun completion_withFinalFix_doesNotDuplicatePoints() = runTest {
        val active = trackWith("finish", listOf(wp(0), wp(1), wp(2)))
        repo.saveActiveTrack(active)
        val activeIds = waypointRows("finish").map { it.id }

        // FGS finalize sequence: saveTrack(completed) then saveActiveTrack(null).
        val completed = active.copy(
            endTime = 9_000L,
            waypoints = listOf(wp(0), wp(1), wp(2), wp(3))
        )
        repo.saveTrack(completed)
        repo.saveActiveTrack(null)

        assertThat(repo.getActiveTrack(), nullValue())
        val all = repo.getAllTracks().filter { it.id == "finish" }
        assertThat(all.size, equalTo(1))
        assertThat(all[0].endTime, equalTo(9_000L))
        assertThat(all[0].waypoints, equalTo(completed.waypoints))
        val rows = waypointRows("finish")
        assertThat(rows.size, equalTo(4))
        assertThat(rows.take(3).map { it.id }, equalTo(activeIds))
    }

    @Test
    fun waypoints_keepRecordedOrder_notTimestampOrder() = runTest {
        // Timestamps deliberately out of order; insertion order must win.
        val points = listOf(wp(0, timestamp = 3_000L), wp(1, timestamp = 1_000L), wp(2, timestamp = 2_000L))
        repo.saveActiveTrack(trackWith("order", points))
        repo.saveActiveTrack(trackWith("order", points + wp(3, timestamp = 500L)))
        assertThat(
            repo.getActiveTrack()!!.waypoints.map { it.lat },
            equalTo((points + wp(3)).map { it.lat })
        )
    }

    @Test
    fun flows_emitAppendedWaypoints() = runBlocking {
        repo.saveActiveTrack(trackWith("flow", listOf(wp(0), wp(1))))
        val first = withTimeout(5_000) {
            repo.activeTrackFlow.first { it?.id == "flow" && it.waypoints.size == 2 }
        }
        assertThat(first!!.waypoints, equalTo(listOf(wp(0), wp(1))))

        repo.saveActiveTrack(trackWith("flow", listOf(wp(0), wp(1), wp(2), wp(3))))
        val appended = withTimeout(5_000) {
            repo.activeTrackFlow.first { it?.id == "flow" && it.waypoints.size == 4 }
        }
        assertThat(appended!!.waypoints, equalTo(listOf(wp(0), wp(1), wp(2), wp(3))))

        repo.saveTrack(trackWith("flow", listOf(wp(0), wp(1), wp(2), wp(3)), endTime = 9_000L))
        val completed = withTimeout(5_000) {
            repo.allTracksFlow.first { tracks ->
                tracks.any { it.id == "flow" && it.waypoints.size == 4 }
            }
        }
        assertThat(
            completed.first { it.id == "flow" }.waypoints,
            equalTo(listOf(wp(0), wp(1), wp(2), wp(3)))
        )
    }
}
