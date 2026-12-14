package com.peaks.tracker.data.location

import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.TrackMedia
import com.peaks.tracker.data.model.TrackMediaType
import com.peaks.tracker.data.model.Waypoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackRecorderTest {

    private class FakeStore : TrackStore {
        var active: Track? = null
        val completed = mutableListOf<Track>()
        var activeSaves = 0
        override suspend fun saveActive(track: Track?) {
            activeSaves++
            active = track
        }
        override suspend fun saveCompleted(track: Track) {
            completed += track
            if (active?.id == track.id) active = null
        }
        override suspend fun getActive(): Track? = active
    }

    private fun status(
        lat: Double,
        lon: Double,
        timeMs: Long,
        altitude: Double = 1200.0,
        hasAltitude: Boolean = true
    ) = GpsStatus(
        lat = lat, lon = lon, altitude = altitude, accuracy = 5f,
        hasFix = true, provider = "gps", hasAltitude = hasAltitude, timeMs = timeMs
    )

    private fun recorder(
        store: FakeStore,
        fixes: MutableSharedFlow<GpsStatus>,
        scope: CoroutineScope,
        last: () -> GpsStatus? = { null },
        now: () -> Long = { 1_000_000L }
    ) = TrackRecorder(
        locationUpdates = { fixes },
        lastStatus = last,
        store = store,
        scope = scope,
        saveIntervalMs = 5_000L,
        clock = now
    )

    @Test
    fun appendFixIfFar_skipsCloseFix_andFallsBackElevation() {
        val track = Track(
            waypoints = listOf(Waypoint(35.7219, 51.3347, 1200.0, timestamp = 1_000L))
        )
        val close = appendFixIfFar(track, status(35.72191, 51.33471, 2_000L), 1250.0)
        assertTrue(close === track)

        val far = appendFixIfFar(
            track,
            status(35.7230, 51.3347, 2_000L, altitude = 0.0, hasAltitude = false),
            lastAltitude = 1250.0
        )
        assertEquals(2, far.waypoints.size)
        assertEquals(1250.0, far.waypoints.last().elevation, 0.001)
        assertEquals(2_000L, far.waypoints.last().timestamp)
    }

    @Test
    fun start_appendsFixes_andStopFinalizes() = runBlocking {
        val store = FakeStore()
        val fixes = MutableSharedFlow<GpsStatus>(extraBufferCapacity = 16)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var last: GpsStatus? = null
        val rec = recorder(store, fixes, scope, last = { last })

        val track = Track(
            id = "t1", name = "Hike", startTime = 900_000L,
            waypoints = listOf(Waypoint(35.7219, 51.3347, 1200.0, timestamp = 900_000L))
        )
        assertTrue(rec.start(track))
        assertEquals("t1", store.active?.id)
        // Second start while recording is rejected, same id is a no-op success.
        assertFalse(rec.start(Track(id = "other")))
        assertTrue(rec.start(track))

        fixes.subscriptionCount.first { it > 0 } // collector subscribed
        fixes.emit(status(35.7230, 51.3347, 950_000L))
        fixes.emit(status(35.7240, 51.3347, 960_000L))
        rec.activeTrack.first { (it?.waypoints?.size ?: 0) >= 3 }
        assertEquals(3, rec.activeTrack.value?.waypoints?.size)

        last = status(35.7250, 51.3347, 970_000L)
        val done = rec.stop()
        assertNotNull(done)
        assertEquals(4, done!!.waypoints.size) // last fix appended
        assertNotNull(done.endTime)
        assertNull(rec.activeTrack.value)
        assertNull(store.active)
        assertEquals(listOf("t1"), store.completed.map { it.id })
        scope.cancel()
    }

    @Test
    fun resumeIfNeeded_recoversStoredTrack_andContinuesAppending() = runBlocking {
        val store = FakeStore()
        // Simulate process death: only storage knows about the recording.
        store.active = Track(
            id = "resumed", name = "Hike", startTime = 900_000L,
            waypoints = listOf(Waypoint(35.7219, 51.3347, 1200.0, timestamp = 900_000L))
        )
        val fixes = MutableSharedFlow<GpsStatus>(extraBufferCapacity = 16)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rec = recorder(store, fixes, scope)

        val resumed = rec.resumeIfNeeded()
        assertEquals("resumed", resumed?.id)
        fixes.subscriptionCount.first { it > 0 }
        fixes.emit(status(35.7230, 51.3347, 950_000L))
        rec.activeTrack.first { (it?.waypoints?.size ?: 0) >= 2 }
        assertEquals(2, rec.activeTrack.value?.waypoints?.size)

        // A fresh recorder over the same store (another process death)
        // resumes the same track instead of starting over.
        val rec2 = recorder(store, fixes, scope)
        assertEquals("resumed", rec2.resumeIfNeeded()?.id)
        scope.cancel()
    }

    @Test
    fun resumeIfNeeded_nothingStored_returnsNull() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rec = recorder(FakeStore(), MutableSharedFlow(), scope)
        assertNull(rec.resumeIfNeeded())
        assertFalse(rec.isRecording)
        scope.cancel()
    }

    @Test
    fun stop_withoutResume_finalizesStoredTrack() = runBlocking {
        val store = FakeStore()
        store.active = Track(
            id = "stored", name = "", peakName = "Damavand", startTime = 900_000L,
            waypoints = listOf(Waypoint(35.7219, 51.3347, 1200.0, timestamp = 900_000L))
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rec = recorder(store, MutableSharedFlow(), scope)
        val done = rec.stop()
        assertEquals("stored", done?.id)
        assertEquals("Damavand", done?.name)
        assertNull(store.active)
        assertEquals(1, store.completed.size)
        scope.cancel()
    }

    @Test
    fun addMedia_persistsOnActiveTrack() = runBlocking {
        val store = FakeStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rec = recorder(store, MutableSharedFlow(), scope)
        assertFalse(rec.addMedia(TrackMedia(TrackMediaType.PHOTO, "a.jpg")))
        assertTrue(rec.start(Track(id = "m1")))
        assertTrue(rec.addMedia(TrackMedia(TrackMediaType.PHOTO, "a.jpg")))
        assertEquals(1, store.active?.media?.size)
        assertEquals(1, rec.activeTrack.value?.media?.size)
        scope.cancel()
    }
}
