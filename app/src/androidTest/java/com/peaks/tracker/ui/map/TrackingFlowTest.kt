package com.peaks.tracker.ui.map

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.location.TrackingLocationService
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.Waypoint
import com.peaks.tracker.data.repository.TrackRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented tests for the tracking flow architecture.
 *
 * Current architecture: [com.peaks.tracker.data.location.TrackRecorder]
 * (held by AppContainer) is the single writer of the active track. The
 * foreground [TrackingLocationService] drives it — resuming the stored
 * recording on (re)start so process death does not silently stop waypoint
 * appends — and its notification "Stop" finalizes through the recorder.
 * MapViewModel only observes the recorder's live snapshot.
 */
@RunWith(AndroidJUnit4::class)
class TrackingFlowTest {

    private lateinit var app: PeaksApplication
    private lateinit var trackRepository: TrackRepository
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext<Context>()
        app = PeaksApplication.from(context)
        trackRepository = app.container.trackRepository
        runBlocking { trackRepository.clearAllForTest() }
    }

    @After
    fun tearDown() {
        runBlocking {
            app.container.trackRecorder.stop()
            trackRepository.clearAllForTest()
        }
        TrackingLocationService.stop(context)
    }

    @Test
    fun foregroundService_start_withoutActiveTrack_stopsItself() = runBlocking {
        // FGS start with nothing recording (stale START_STICKY restart): it
        // must not invent a track and must not hold the notification forever.
        TrackingLocationService.start(context)
        delay(800)
        assertThat(
            "FGS start must not create an active track",
            trackRepository.getActiveTrack(),
            nullValue()
        )
        assertTrue(
            "Starting the FGS must not create completed tracks",
            trackRepository.getAllTracks().isEmpty()
        )
        awaitCondition(WAIT_MS) {
            activeNotifications().none { it.id == TrackingLocationService.NOTIF_ID }
        }
    }

    @Test
    fun notificationStop_finalizesActiveTrack() = runBlocking {
        // Simulate a recording persisted before process death (recorder not resumed).
        val startMs = System.currentTimeMillis() - 100_000
        val active = Track(
            id = "flow-active-${System.currentTimeMillis()}",
            name = "Flow Active",
            peakName = null,
            waypoints = listOf(
                Waypoint(35.7219, 51.3347, 1200.0, timestamp = startMs),
                Waypoint(35.7220, 51.3348, 1205.0, timestamp = startMs + 10_000)
            ),
            startTime = startMs,
            endTime = null,
            trailPoints = emptyList()
        )
        trackRepository.saveActiveTrack(active)
        assertThat(trackRepository.getActiveTrack(), notNullValue())

        // Subscribe before triggering so the UI-clearing signal is observable.
        val stoppedSignal = async { app.container.trackingStopped.first() }

        // Tap "Stop" in the notification shade.
        context.startService(
            Intent(context, TrackingLocationService::class.java)
                .setAction(TrackingLocationService.ACTION_STOP)
        )

        // Finalization happens asynchronously on the service scope.
        awaitCondition(WAIT_MS) { trackRepository.getActiveTrack() == null }

        // The app-level "tracking stopped" event must be broadcast for the UI.
        assertTrue(
            "trackingStopped should be emitted after notification stop",
            withTimeoutOrNull(5_000) { stoppedSignal.await() } != null
        )

        // The active track became a completed track with an end time.
        val completed = trackRepository.getAllTracks().firstOrNull { it.id == active.id }
        assertThat("Completed track should be saved", completed, notNullValue())
        assertThat("endTime should be set", completed!!.endTime, notNullValue())
        assertTrue("endTime must be after startTime", completed.endTime!! >= completed.startTime)
        assertTrue("waypoints must be preserved", completed.waypoints.size >= active.waypoints.size)
        assertFalse("name must not be blank", completed.name.isBlank())
    }

    @Test
    fun foregroundService_start_resumesStoredRecording() = runBlocking {
        // Recording persisted, then the process died: recorder is empty.
        val startMs = System.currentTimeMillis() - 100_000
        val active = Track(
            id = "flow-resume-${System.currentTimeMillis()}",
            name = "Flow Resume",
            waypoints = listOf(
                Waypoint(35.7219, 51.3347, 1200.0, timestamp = startMs)
            ),
            startTime = startMs,
            endTime = null
        )
        trackRepository.saveActiveTrack(active)
        assertThat(app.container.trackRecorder.activeTrack.value, nullValue())

        // Service (re)start must resume appending ownership of that track.
        TrackingLocationService.start(context)
        awaitCondition(WAIT_MS) {
            app.container.trackRecorder.activeTrack.value?.id == active.id
        }
        awaitCondition(WAIT_MS) {
            activeNotifications().any { it.id == TrackingLocationService.NOTIF_ID }
        }
        assertTrue(app.container.trackRecorder.isRecording)
    }

    @Test
    fun trackRepository_persistsAcrossProcessDeath() = runBlocking {
        // Save a completed track (what MapViewModel.stopTracking persists).
        val track = Track(
            id = "test-persist-${System.currentTimeMillis()}",
            name = "Persisted Track",
            peakName = "Test Peak",
            waypoints = listOf(
                Waypoint(35.7219, 51.3347, 1200.0, timestamp = System.currentTimeMillis()),
                Waypoint(35.7220, 51.3348, 1205.0, timestamp = System.currentTimeMillis() + 1000)
            ),
            startTime = System.currentTimeMillis() - 3600000,
            endTime = System.currentTimeMillis(),
            trailPoints = emptyList()
        )
        trackRepository.saveTrack(track)

        // A fresh repository instance (same DB) simulates a process restart.
        val freshRepo = TrackRepository(
            context,
            CoroutineScope(SupervisorJob() + Dispatchers.IO)
        )
        val found = freshRepo.getAllTracks().firstOrNull { it.id == track.id }

        assertThat("Track should survive repository recreation", found, notNullValue())
        assertThat("Waypoints should persist", found!!.waypoints.size, equalTo(2))
        assertThat("Peak name should persist", found.peakName, equalTo("Test Peak"))
    }

    @Test
    fun gpxRoundTrip_importExport_preservesWaypoints() = runBlocking {
        val original = Track(
            id = "gpx-test-${System.currentTimeMillis()}",
            name = "GPX Round Trip",
            peakName = "GPX Peak",
            waypoints = listOf(
                Waypoint(35.7219, 51.3347, 1200.0, timestamp = 1_700_000_000_000L),
                Waypoint(35.7220, 51.3348, 1205.0, timestamp = 1_700_000_001_000L),
                Waypoint(35.7221, 51.3349, 1210.0, timestamp = 1_700_000_002_000L)
            ),
            startTime = 1_700_000_000_000L,
            endTime = 1_700_000_002_000L,
            trailPoints = emptyList()
        )

        // Export to GPX
        val gpx = com.peaks.tracker.data.util.GpxExporter.toGpx(original)
        assertThat("GPX should not be empty", gpx, notNullValue())
        assertThat("GPX should contain waypoints", gpx!!, containsString("trkpt"))

        // Import back
        val imported = com.peaks.tracker.data.util.GpxExporter.fromGpx(gpx!!)
        assertThat("Imported track should not be null", imported, notNullValue())
        assertThat(
            "Waypoint count preserved",
            imported!!.waypoints.size,
            equalTo(original.waypoints.size)
        )

        for (i in original.waypoints.indices) {
            val o = original.waypoints[i]
            val imp = imported.waypoints[i]
            assertThat("Lat preserved", imp.lat, equalTo(o.lat))
            assertThat("Lon preserved", imp.lon, equalTo(o.lon))
            assertThat("Elevation preserved", imp.elevation, equalTo(o.elevation))
        }
    }

    private fun activeNotifications(): List<android.service.notification.StatusBarNotification> {
        val am = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return am.activeNotifications.toList()
    }

    private suspend fun awaitCondition(timeoutMs: Long, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(100)
        }
        fail("Condition not met within ${timeoutMs}ms")
    }

    companion object {
        private const val WAIT_MS = 8_000L
    }
}