package com.peaks.tracker.di

import android.content.Context
import com.peaks.tracker.data.location.LocationService
import com.peaks.tracker.data.location.TrackRecorder
import com.peaks.tracker.data.location.TrackStore
import com.peaks.tracker.data.map.OfflineMapManager
import com.peaks.tracker.data.network.NetworkMonitor
import com.peaks.tracker.data.repository.CommunityRepository
import com.peaks.tracker.data.repository.PeakRepository
import com.peaks.tracker.data.repository.WeatherRepository
import com.peaks.tracker.data.repository.TrackRepository
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.sensors.CompassSensor
import com.peaks.tracker.data.util.PrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.osmdroid.views.MapView
import java.lang.ref.WeakReference

/**
 * Lightweight service locator for shared dependencies.
 * NetworkMonitor is created before OfflineMapManager so download online-checks work.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** App-scoped work that must outlive a ViewModel (e.g. final track flush). */
    val appScope: CoroutineScope get() = coroutineScope

    val prefs: PrefsManager by lazy { PrefsManager(appContext) }
    val trackRepository: TrackRepository by lazy { TrackRepository(appContext, coroutineScope) }
    val peakRepository: PeakRepository by lazy { PeakRepository(appContext) }
    val weatherRepository: WeatherRepository by lazy { WeatherRepository() }
    val communityRepository: CommunityRepository by lazy {
        CommunityRepository(appContext, prefs)
    }
    val locationService: LocationService by lazy { LocationService(appContext) }
    val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(appContext) }
    val offlineMapManager: OfflineMapManager by lazy {
        OfflineMapManager(appContext, networkMonitor, coroutineScope)
    }
    val compassSensor: CompassSensor by lazy { CompassSensor(appContext) }

    /**
     * Recording engine, independent of any UI. The foreground service drives
     * it (start/resume/stop) so recording survives UI teardown and process
     * death; MapViewModel only observes [TrackRecorder.activeTrack].
     */
    val trackRecorder: TrackRecorder by lazy {
        TrackRecorder(
            locationUpdates = { locationService.getLocationUpdates(1_000L) },
            lastStatus = { locationService.getLastStatus() },
            store = object : TrackStore {
                override suspend fun saveActive(track: Track?) =
                    trackRepository.saveActiveTrack(track)

                override suspend fun saveCompleted(track: Track) =
                    trackRepository.saveTrack(track)

                override suspend fun getActive(): Track? =
                    trackRepository.getActiveTrack()
            }
        )
    }

    /** Freshest in-memory active recording (the recorder's live snapshot). */
    val liveActiveTrack: StateFlow<Track?> get() = trackRecorder.activeTrack

    /**
     * Emitted when the tracking FGS notification "Stop" finalizes a recording
     * outside of [com.peaks.tracker.ui.map.MapViewModel] (so UI can clear isTracking).
     */
    private val _trackingStopped = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val trackingStopped: SharedFlow<Unit> = _trackingStopped.asSharedFlow()

    fun notifyTrackingStopped() {
        _trackingStopped.tryEmit(Unit)
    }

    // WeakReference to MapView for access from other screens (e.g., OfflineMapsPage)
    private var _mapViewRef: WeakReference<MapView>? = null
    fun setMapView(mapView: MapView) {
        _mapViewRef = WeakReference(mapView)
    }
    val mapViewRef: WeakReference<MapView>?
        get() = _mapViewRef
}