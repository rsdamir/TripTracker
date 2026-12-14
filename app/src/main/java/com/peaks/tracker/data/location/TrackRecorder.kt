package com.peaks.tracker.data.location

import android.util.Log
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.TrackMedia
import com.peaks.tracker.data.model.Waypoint
import com.peaks.tracker.data.util.GeoUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persistence the recorder needs; implemented over TrackRepository in AppContainer. */
interface TrackStore {
    suspend fun saveActive(track: Track?)
    suspend fun saveCompleted(track: Track)
    suspend fun getActive(): Track?
}

/**
 * Append [status] to [track] when it moved at least [minDistanceM] from the
 * last waypoint. Elevation falls back to [lastAltitude] (the last real
 * altitude seen) when the fix carries none, matching the old ViewModel
 * behaviour. Returns the unchanged track when the fix is too close.
 */
fun appendFixIfFar(
    track: Track,
    status: GpsStatus,
    lastAltitude: Double?,
    minDistanceM: Double = 5.0
): Track {
    val last = track.waypoints.lastOrNull()
    if (last != null &&
        GeoUtils.haversineMeters(status.lat, status.lon, last.lat, last.lon) < minDistanceM
    ) {
        return track
    }
    val elevation = when {
        status.hasAltitude -> status.altitude
        lastAltitude != null -> lastAltitude
        else -> last?.elevation ?: 0.0
    }
    return track.withWaypoint(
        Waypoint(
            lat = status.lat,
            lon = status.lon,
            elevation = elevation,
            source = status.provider,
            timestamp = if (status.timeMs > 0L) status.timeMs else System.currentTimeMillis()
        )
    )
}

/**
 * Owns track recording independently of any UI.
 *
 * Before this, MapViewModel appended waypoints, so recording silently
 * stopped when the UI/process died even though the foreground service kept
 * the location stream alive. Now the recorder (held by AppContainer, driven
 * by [TrackingLocationService]) is the single waypoint writer:
 *
 * - [start] persists the new active track and begins collecting fixes.
 * - [resumeIfNeeded] reloads the active track from storage and continues
 *   appending — this is the process-death recovery path, called by the
 *   foreground service on (re)start and by the map UI on launch.
 * - [stop] appends the last fix, completes and clears the track.
 *
 * Every mutation and persistence call runs under one mutex, so a throttled
 * active save can never land after [stop]'s completed save and resurrect
 * the track. Storage itself keeps the earlier invariants (serialized
 * writes, single active track, append-only waypoint rows).
 */
class TrackRecorder(
    private val locationUpdates: () -> Flow<GpsStatus>,
    private val lastStatus: () -> GpsStatus?,
    private val store: TrackStore,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val saveIntervalMs: Long = 5_000L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()
    private val _activeTrack = MutableStateFlow<Track?>(null)

    /** Live recording snapshot, published on every append. */
    val activeTrack: StateFlow<Track?> = _activeTrack.asStateFlow()

    private var collectJob: Job? = null
    private var lastSaveMs: Long = 0L
    private var lastAltitude: Double? = null

    val isRecording: Boolean get() = _activeTrack.value != null

    /**
     * Begin recording [track]. Returns false (keeping the current recording)
     * when another track is already active — double-taps and stale UI state
     * must not start a second recording.
     */
    suspend fun start(track: Track): Boolean = mutex.withLock {
        val current = _activeTrack.value
        if (current != null) {
            if (current.id == track.id) ensureCollectingLocked()
            return@withLock current.id == track.id
        }
        _activeTrack.value = track
        lastAltitude = track.waypoints.lastOrNull()?.elevation
        lastSaveMs = clock()
        store.saveActive(track)
        ensureCollectingLocked()
        Log.i(TAG, "recording started ${track.id}")
        true
    }

    /**
     * Continue a recording that storage says is active but this process is
     * not collecting yet (process death, service restart, UI relaunch).
     * Returns the active track, or null when nothing is recording.
     */
    suspend fun resumeIfNeeded(): Track? = mutex.withLock {
        _activeTrack.value?.let {
            ensureCollectingLocked()
            return@withLock it
        }
        val stored = store.getActive() ?: return@withLock null
        _activeTrack.value = stored
        lastAltitude = stored.waypoints.lastOrNull()?.elevation
        lastSaveMs = clock()
        ensureCollectingLocked()
        Log.i(TAG, "recording resumed ${stored.id} (${stored.waypoints.size} points)")
        stored
    }

    /** Attach media to the active recording (single writer for media too). */
    suspend fun addMedia(media: TrackMedia): Boolean = mutex.withLock {
        val track = _activeTrack.value ?: return@withLock false
        val updated = track.copy(media = track.media + media)
        _activeTrack.value = updated
        lastSaveMs = clock()
        store.saveActive(updated)
        true
    }

    /**
     * Finish the recording: append the last known fix when newer, persist as
     * completed (inactive), and clear the active track. Falls back to the
     * stored active track when this process never resumed it, so notification
     * Stop still finalizes after process death. Returns the completed track.
     */
    suspend fun stop(): Track? {
        val completed = mutex.withLock {
            val active = _activeTrack.value ?: store.getActive()
            collectJob?.cancel()
            collectJob = null
            _activeTrack.value = null
            if (active == null) {
                store.saveActive(null)
                return@withLock null
            }
            val last = lastStatus()
            val withLastFix = if (last != null && last.hasFix) {
                appendNewerFix(
                    track = active,
                    lat = last.lat,
                    lon = last.lon,
                    elevation = if (last.hasAltitude) last.altitude
                    else lastAltitude ?: active.waypoints.lastOrNull()?.elevation ?: 0.0,
                    source = last.provider,
                    timeMs = last.timeMs
                )
            } else {
                active
            }
            val fallbackName = "Track " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(Date(withLastFix.startTime))
            val done = withLastFix.copy(
                endTime = clock(),
                name = withLastFix.peakName?.takeIf { it.isNotBlank() }
                    ?: withLastFix.name.takeIf { it.isNotBlank() }
                    ?: fallbackName
            )
            // saveCompleted replaces the row as inactive; no separate
            // clear-active afterwards, which could race a new recording.
            store.saveCompleted(done)
            Log.i(TAG, "recording stopped ${done.id} (${done.waypoints.size} points)")
            done
        }
        return completed
    }

    /** Caller must hold [mutex]. Starts the single location collector. */
    private fun ensureCollectingLocked() {
        if (collectJob?.isActive == true) return
        collectJob = scope.launch {
            locationUpdates().collect { status -> onFix(status) }
        }
    }

    private suspend fun onFix(status: GpsStatus) {
        if (!status.hasFix) return
        mutex.withLock {
            val track = _activeTrack.value ?: return@withLock
            if (status.hasAltitude) lastAltitude = status.altitude
            val updated = appendFixIfFar(track, status, lastAltitude)
            if (updated === track) return@withLock
            _activeTrack.value = updated
            val now = clock()
            if (now - lastSaveMs >= saveIntervalMs) {
                lastSaveMs = now
                store.saveActive(updated)
            }
        }
    }

    private companion object {
        const val TAG = "TrackRecorder"
    }
}
