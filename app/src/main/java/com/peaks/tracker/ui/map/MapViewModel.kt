package com.peaks.tracker.ui.map

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.location.NavNearest
import com.peaks.tracker.data.location.TrackingLocationService
import com.peaks.tracker.data.media.TrackMediaStore
import com.peaks.tracker.data.model.GeoPoint2
import com.peaks.tracker.data.model.Peak
import com.peaks.tracker.data.model.PlaceCategory
import com.peaks.tracker.data.model.SearchResult
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.TrackMedia
import com.peaks.tracker.data.model.TrackMediaType
import com.peaks.tracker.data.model.Trail
import com.peaks.tracker.data.model.Waypoint
import com.peaks.tracker.data.util.GeoUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Map camera / rendering mode shared by the single MapLibre map engine. */
enum class MapViewMode(val key: String) {
    /** Flat, north-up 2D view (tilt 0). */
    MAP_2D("2d"),
    /** Tilted, free-orbit 3D view. */
    ORBIT_3D("3d"),
    /** Third-person navigation camera that follows the subject. */
    FOLLOW_NAV("follow")
}

/** Routing profile for navigation (OSRM profile). */
enum class NavProfile(val key: String, val osrmProfile: String) {
    CAR("car", "driving"),
    MOTORCYCLE("motorcycle", "driving"),
    BICYCLE("bicycle", "cycling"),
    WALKING("walking", "foot");

    companion object {
        fun fromKey(key: String?): NavProfile =
            entries.firstOrNull { it.key == key } ?: CAR
    }
}

/**
 * High-frequency GPS / nav HUD fields.
 * Updated every location tick without forcing structural map recomposition.
 */
data class MapGpsHudState(
    val userLat: Double = 35.7219,
    val userLon: Double = 51.3347,
    val userAltitude: Double? = null,
    val userAltitudeSource: String = "—",
    val gpsHasFix: Boolean = false,
    val gpsAccuracy: Float = 0f,
    val gpsSpeedMps: Float = 0f,
    /** Device/GPS heading in degrees (0=N). Valid when [hasCompassHeading] or GPS seeded. */
    val userBearing: Float = 0f,
    /** True once compass (or GPS course seed) has produced a real heading — 0° is valid north. */
    val hasCompassHeading: Boolean = false,
    /** Active fix provider: gps / network / fused / passive / last. */
    val locationProvider: String = "none",
    /** True when using coarse or alternate (non-GNSS) positioning. */
    val locationDegraded: Boolean = false,
    val distanceToSelected: Double? = null,
    val bearingToSelected: Double? = null,
    val distanceToTarget: Double? = null,
    val bearingToTarget: Double? = null,
    val distanceToNavEnd: Double? = null,
    val bearingToNavEnd: Double? = null,
    val navProgressIndex: Int = 0,
    val gpsCourseDeg: Float = 0f,
    val hasGpsCourse: Boolean = false,
    val navTurn: NavTurn = NavTurn.STRAIGHT,
    val navTurnDistanceM: Double? = null,
    val etaMinutes: Int? = null,
    val navOffRoute: Boolean = false
)

/**
 * Structural map state (peaks, routes, search, tracking flag, etc.).
 * GPS position fields are mirrored here at low frequency for call sites that only
 * read [uiState]; prefer [MapGpsHudState] for HUD widgets.
 */
data class MapUiState(
    val peaks: List<Peak> = emptyList(),
    val isLoadingPeaks: Boolean = false,
    val userLat: Double = 35.7219,
    val userLon: Double = 51.3347,
    val lastKnownLat: Double = 35.7219,
    val lastKnownLon: Double = 51.3347,
    val userAltitude: Double? = null,
    val userAltitudeSource: String = "—",
    val gpsHasFix: Boolean = false,
    val gpsAccuracy: Float = 0f,
    val gpsSpeedMps: Float = 0f,
    val userBearing: Float = 0f,
    val locationProvider: String = "none",
    val locationDegraded: Boolean = false,
    val selectedPeak: Peak? = null,
    val targetPeak: Peak? = null,
    val route: List<GeoPoint2> = emptyList(),
    val routeDistance: Double? = null,
    val isLoadingRoute: Boolean = false,
    val trails: List<Trail> = emptyList(),
    val isLoadingTrails: Boolean = false,
    val selectedTrail: Trail? = null,
    val driveRoute: List<GeoPoint2> = emptyList(),
    val driveDistance: Double? = null,
    val isLoadingDrive: Boolean = false,
    val isTracking: Boolean = false,
    val currentTrack: Track? = null,
    val appliedTrack: Track? = null,
    val isNavigating: Boolean = false,
    val distanceToNavEnd: Double? = null,
    val bearingToNavEnd: Double? = null,
    val navProgressIndex: Int = 0,
    val searchQuery: String = "",
    val searchResults: List<SearchResult> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val minElevationFilter: Int? = null,
    /** Live-search / map POI category filter (peak, waterfall, lake, …). */
    val placeCategory: PlaceCategory = PlaceCategory.ALL,
    val tappedPoint: GeoPoint2? = null,
    val tappedElevation: Double? = null,
    val isLoadingTappedElev: Boolean = false,
    val peaksError: String? = null,
    val distanceToSelected: Double? = null,
    val bearingToSelected: Double? = null,
    val isOnline: Boolean = true,
    val bearingToTarget: Double? = null,
    val distanceToTarget: Double? = null,
    /** Nearby community trails (with optional geometry) for map layer. */
    val communityTrails: List<com.peaks.tracker.data.model.CommunityTrail> = emptyList(),
    val showCommunityOnMap: Boolean = true,
    val isLoadingCommunity: Boolean = false,
    val selectedCommunityTrailId: String? = null,
    /** One-shot user-visible error (community nav, etc.). */
    val mapMessage: String? = null,
    /** Waze-like driving camera + speedometer + car routing. */
    val drivingMode: Boolean = false,
    /** Camera/rendering mode for the single MapLibre map. */
    val viewMode: MapViewMode = MapViewMode.MAP_2D,
    /** Routing profile for navigation. */
    val navProfile: NavProfile = NavProfile.CAR
)

class MapViewModel(application: Application) : AndroidViewModel(application) {
    private val container = PeaksApplication.from(application).container
    private val peakRepository = container.peakRepository
    private val trackRepository = container.trackRepository
    private val communityRepository = container.communityRepository
    private val locationService = container.locationService
    private val prefs = container.prefs
    private val networkMonitor = container.networkMonitor
    private val weatherRepository = container.weatherRepository

    private val startPos = run {
        val last = locationService.getLastStatus()
        when {
            last != null -> Triple(last.lat, last.lon, true)
            prefs.hasLastMapLocation -> Triple(prefs.lastMapLat, prefs.lastMapLon, false)
            else -> Triple(35.7219, 51.3347, false)
        }
    }

    private val _uiState = MutableStateFlow(
        MapUiState(
            isOnline = networkMonitor.isOnline,
            userLat = startPos.first,
            userLon = startPos.second,
            lastKnownLat = startPos.first,
            lastKnownLon = startPos.second,
            gpsHasFix = startPos.third,
            drivingMode = prefs.drivingMode
        )
    )
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    private val _gpsHud = MutableStateFlow(
        MapGpsHudState(
            userLat = startPos.first,
            userLon = startPos.second,
            gpsHasFix = startPos.third
        )
    )
    val gpsHud: StateFlow<MapGpsHudState> = _gpsHud.asStateFlow()

    private val _weather = MutableStateFlow<com.peaks.tracker.data.model.WeatherSnapshot?>(null)
    val weather: StateFlow<com.peaks.tracker.data.model.WeatherSnapshot?> = _weather.asStateFlow()

    private var searchJob: Job? = null
    private var routeJob: Job? = null
    private var communityJob: Job? = null
    private var elevJob: Job? = null
    private var gpsJob: Job? = null
    private var lastActiveSaveMs: Long = 0L
    private var lastUiMirrorMs: Long = 0L
    private var lastDriveRecalcMs: Long = 0L
    private var driveRecalcJob: Job? = null
    private var weatherJob: Job? = null
    /** Previous nearest-vertex index for [computeNavMetrics] windowed search. */
    private var lastNavHintIndex: Int = 0
    private var lastNavTrack: Track? = null
    private var lastNavPrefix: DoubleArray? = null

    init {
        viewModelScope.launch {
            // Prefer the live holder (config-change: last ~5s may not be in Room yet).
            val activeTrack = container.liveActiveTrack.value
                ?: trackRepository.getActiveTrack()
            // Do not overwrite a recording the user already started while
            // recovery was still reading from Room.
            if (activeTrack != null && !_uiState.value.isTracking &&
                _uiState.value.currentTrack == null
            ) {
                _uiState.update {
                    it.copy(isTracking = true, currentTrack = activeTrack)
                }
                publishLiveActive(activeTrack)
                // Resume FGS if a recording was mid-flight when the process died.
                TrackingLocationService.start(getApplication())
            }
        }
        _uiState.update {
            it.copy(
                searchHistory = prefs.getSearchHistory(),
                showCommunityOnMap = prefs.showCommunityOnMap
            )
        }
        startGps()
        observeNetwork()
        observeTrackingStopped()
        loadPeaksNearby()
        loadCommunityNearby()
    }

    private fun observeTrackingStopped() {
        viewModelScope.launch {
            container.trackingStopped.collect {
                // Notification "Stop" already finalized the track in DB.
                publishLiveActive(null)
                _uiState.update {
                    it.copy(
                        isTracking = false,
                        currentTrack = null,
                        targetPeak = null,
                        route = emptyList(),
                        distanceToTarget = null,
                        bearingToTarget = null
                    )
                }
            }
        }
    }

    fun clearMapMessage() {
        _uiState.update { it.copy(mapMessage = null) }
    }

    /** Select the MapLibre camera mode (2D / 3D orbit / third-person nav). */
    fun setViewMode(mode: MapViewMode) {
        _uiState.update { it.copy(viewMode = mode) }
    }

    /** Select the routing profile used when navigating to a tapped point. */
    fun setNavProfile(profile: NavProfile) {
        prefs.navProfile = profile
        _uiState.update { it.copy(navProfile = profile) }
    }

    private fun observeNetwork() {
        viewModelScope.launch {
            networkMonitor.connectivityFlow().collect { online ->
                _uiState.update { it.copy(isOnline = online) }
                if (online && _uiState.value.showCommunityOnMap) {
                    loadCommunityNearby()
                }
            }
        }
    }

    fun setShowCommunityOnMap(show: Boolean) {
        prefs.showCommunityOnMap = show
        _uiState.update {
            it.copy(
                showCommunityOnMap = show,
                communityTrails = if (show) it.communityTrails else emptyList(),
                selectedCommunityTrailId = if (show) it.selectedCommunityTrailId else null
            )
        }
        if (show) loadCommunityNearby()
    }

    fun loadCommunityNearby() {
        if (!prefs.showCommunityOnMap) return
        communityJob?.cancel()
        communityJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCommunity = true) }
            val s = _uiState.value
            val lat = if (s.gpsHasFix) s.userLat else s.lastKnownLat
            val lon = if (s.gpsHasFix) s.userLon else s.lastKnownLon
            communityRepository.listNearby(
                lat = lat,
                lon = lon,
                radiusM = 120_000.0,
                includeGeometry = true,
                limit = 30
            ).fold(
                onSuccess = { list ->
                    _uiState.update {
                        it.copy(communityTrails = list, isLoadingCommunity = false)
                    }
                },
                onFailure = {
                    _uiState.update { it.copy(isLoadingCommunity = false) }
                }
            )
        }
    }

    fun selectCommunityTrail(id: String?) {
        _uiState.update { it.copy(selectedCommunityTrailId = id) }
    }

    /**
     * Download community trail GPX, save locally, and start navigation on map.
     */
    fun navigateCommunityTrail(trailId: String) {
        viewModelScope.launch {
            communityRepository.downloadGpx(trailId).fold(
                onSuccess = { gpx ->
                    val track = com.peaks.tracker.data.util.GpxExporter.fromGpx(gpx)
                    if (track == null || track.waypoints.size < 2) {
                        _uiState.update {
                            it.copy(mapMessage = "Could not open trail (invalid GPX)")
                        }
                        return@fold
                    }
                    val title = _uiState.value.communityTrails.find { it.id == trailId }?.title
                    val named = if (!title.isNullOrBlank()) track.copy(name = title) else track
                    viewModelScope.launch {
                        trackRepository.saveTrack(named)
                    }
                    applySavedTrack(named)
                    _uiState.update { it.copy(selectedCommunityTrailId = null) }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(mapMessage = e.message ?: "Failed to download trail")
                    }
                }
            )
        }
    }

    fun startGps() {
        if (gpsJob?.isActive == true) return
        gpsJob = viewModelScope.launch {
            // Shared LocationService retries after permission grant; 1s multi-provider stream.
            locationService.getLocationUpdates(1000)
                .collect { status ->
                    val prevUi = _uiState.value
                    val prevHud = _gpsHud.value
                    val justGotFix = status.hasFix && !prevHud.gpsHasFix
                    // Use provider altitude whenever present — including 0 / below MSL (Caspian, etc.).
                    val resolvedAlt = if (status.hasFix && status.hasAltitude) {
                        status.altitude
                    } else {
                        prevHud.userAltitude
                    }
                    // Label altitude by active provider (gps / fused / network / …), not always "gps".
                    val resolvedSource = when {
                        status.hasFix && status.hasAltitude -> status.provider
                        else -> prevHud.userAltitudeSource
                    }
                    val locProvider = if (status.hasFix) status.provider else prevHud.locationProvider
                    val locDegraded = if (status.hasFix) status.isDegraded else true

                    // Compass owns facing direction. Seed from GPS course only once,
                    // and never treat 0° (north) as "unset".
                    val (bearing, hasHeading) = when {
                        prevHud.hasCompassHeading ->
                            prevHud.userBearing to true
                        status.hasFix && status.bearing != 0f ->
                            status.bearing to true
                        else ->
                            prevHud.userBearing to prevHud.hasCompassHeading
                    }

                    val selected = prevUi.selectedPeak
                    val dist = selected?.let {
                        GeoUtils.haversineMeters(status.lat, status.lon, it.lat, it.lon)
                    }
                    val bearingSel = selected?.let {
                        GeoUtils.bearingDegrees(status.lat, status.lon, it.lat, it.lon)
                    }
                    val target = prevUi.targetPeak
                    val distTarget = target?.let {
                        GeoUtils.haversineMeters(status.lat, status.lon, it.lat, it.lon)
                    }
                    val bearingTarget = target?.let {
                        GeoUtils.bearingDegrees(status.lat, status.lon, it.lat, it.lon)
                    }

                    val navMetrics = if (prevUi.isNavigating && prevUi.appliedTrack != null) {
                        computeNavMetrics(status.lat, status.lon, prevUi.appliedTrack)
                    } else {
                        null
                    }
                    val hasCourse = status.hasFix && status.speedMps >= 0.8f
                    val instr = if (navMetrics != null && prevUi.appliedTrack != null) {
                        NavGuidance.instruction(
                            track = prevUi.appliedTrack,
                            progressIndex = navMetrics.nearestIndex,
                            lat = status.lat,
                            lon = status.lon,
                            remainingM = navMetrics.remainingM,
                            speedMps = status.speedMps,
                            nearestDistM = navMetrics.nearestDistM
                        )
                    } else {
                        null
                    }
                    if (prevUi.drivingMode && navMetrics != null && navMetrics.nearestDistM > 90) {
                        maybeRecalcDriving(status.lat, status.lon)
                    }

                    // High-frequency path: HUD only (avoids recomposing the whole map tree).
                    _gpsHud.value = MapGpsHudState(
                        userLat = status.lat,
                        userLon = status.lon,
                        userAltitude = resolvedAlt,
                        userAltitudeSource = resolvedSource,
                        gpsHasFix = status.hasFix,
                        gpsAccuracy = status.accuracy,
                        gpsSpeedMps = status.speedMps,
                        userBearing = bearing,
                        hasCompassHeading = hasHeading,
                        locationProvider = locProvider,
                        locationDegraded = locDegraded,
                        distanceToSelected = dist,
                        bearingToSelected = bearingSel,
                        distanceToTarget = distTarget,
                        bearingToTarget = bearingTarget,
                        distanceToNavEnd = navMetrics?.remainingM ?: prevHud.distanceToNavEnd,
                        bearingToNavEnd = navMetrics?.bearingToEnd ?: prevHud.bearingToNavEnd,
                        navProgressIndex = navMetrics?.nearestIndex ?: prevHud.navProgressIndex,
                        gpsCourseDeg = if (hasCourse) status.bearing else prevHud.gpsCourseDeg,
                        hasGpsCourse = hasCourse || prevHud.hasGpsCourse,
                        navTurn = instr?.turn ?: NavTurn.STRAIGHT,
                        navTurnDistanceM = instr?.distanceM,
                        etaMinutes = instr?.etaMinutes,
                        navOffRoute = instr?.offRoute ?: false
                    )

                    // Low-frequency mirror into structural state (first fix / every 5s).
                    val now = System.currentTimeMillis()
                    if (justGotFix || now - lastUiMirrorMs > 5_000L) {
                        lastUiMirrorMs = now
                        if (status.hasFix) {
                            prefs.saveLastMapLocation(status.lat, status.lon)
                        }
                        _uiState.update {
                            it.copy(
                                userLat = status.lat,
                                userLon = status.lon,
                                lastKnownLat = status.lat,
                                lastKnownLon = status.lon,
                                userAltitude = resolvedAlt,
                                userAltitudeSource = resolvedSource,
                                gpsHasFix = status.hasFix,
                                gpsAccuracy = status.accuracy,
                                gpsSpeedMps = status.speedMps,
                                userBearing = bearing,
                                locationProvider = locProvider,
                                locationDegraded = locDegraded,
                                distanceToSelected = dist,
                                bearingToSelected = bearingSel,
                                distanceToTarget = distTarget,
                                bearingToTarget = bearingTarget,
                                distanceToNavEnd = navMetrics?.remainingM ?: it.distanceToNavEnd,
                                bearingToNavEnd = navMetrics?.bearingToEnd ?: it.bearingToNavEnd,
                                navProgressIndex = navMetrics?.nearestIndex ?: it.navProgressIndex
                            )
                        }
                    }

                    // DEM fallback when GNSS altitude missing or coarse network-only fix.
                    val needsElevApi = status.hasFix && (
                        !status.hasAltitude ||
                            (status.isDegraded && prevHud.userAltitudeSource != "api")
                        ) && (prevHud.userAltitude == null || justGotFix)
                    if (needsElevApi && prevHud.userAltitudeSource != "api") {
                        fetchElevationForUser(status.lat, status.lon)
                    }

                    if (status.hasFix) {
                        maybeRefreshWeather(status.lat, status.lon, force = justGotFix)
                    }

                    if (justGotFix) {
                        // First real fix: reload nearby data around actual position.
                        loadPeaksNearby()
                        if (prefs.showCommunityOnMap) loadCommunityNearby()
                        prevUi.targetPeak?.let { loadRouteToPeak(it) }
                    }

                    if (prevUi.isTracking && status.hasFix) {
                        addWaypointFromGps(
                            status.lat,
                            status.lon,
                            resolvedAlt ?: 0.0
                        )
                    }
                }
        }
    }

    /** Call after runtime location permission is granted so providers (re)start promptly. */
    fun onLocationPermissionGranted() {
        startGps()
    }

    private data class NavMetrics(
        val remainingM: Double,
        val bearingToEnd: Double,
        val nearestIndex: Int,
        val nearestDistM: Double = 0.0
    )

    private fun computeNavMetrics(lat: Double, lon: Double, track: Track): NavMetrics {
        val wps = track.waypoints
        if (wps.isEmpty()) {
            lastNavHintIndex = 0
            lastNavTrack = track
            lastNavPrefix = null
            return NavMetrics(0.0, 0.0, 0, 0.0)
        }
        if (lastNavTrack !== track) {
            lastNavHintIndex = 0
            lastNavPrefix = null
            lastNavTrack = track
        }
        val hit = NavNearest.nearest(lat, lon, wps, hintIndex = lastNavHintIndex)
        lastNavHintIndex = hit.index
        val nearest = hit.index
        val nearestD = hit.distM
        val remaining = remainingFromNearest(track, nearest, nearestD)
        val end = wps.last()
        val bearingEnd = GeoUtils.bearingDegrees(lat, lon, end.lat, end.lon)
        return NavMetrics(remaining, bearingEnd, nearest, nearestD)
    }

    /** Along-track remaining = user→nearest + prefix[end]−prefix[nearest]. */
    private fun remainingFromNearest(track: Track, nearest: Int, nearestD: Double): Double {
        val wps = track.waypoints
        if (nearest >= wps.lastIndex) return nearestD
        val prefix = prefixDistances(track)
        return nearestD + (prefix[wps.lastIndex] - prefix[nearest])
    }

    private fun prefixDistances(track: Track): DoubleArray {
        lastNavPrefix?.let { cached ->
            if (lastNavTrack === track) return cached
        }
        val wps = track.waypoints
        val p = DoubleArray(wps.size)
        for (i in 1 until wps.size) {
            p[i] = p[i - 1] + GeoUtils.haversineMeters(
                wps[i - 1].lat, wps[i - 1].lon, wps[i].lat, wps[i].lon
            )
        }
        lastNavPrefix = p
        lastNavTrack = track
        return p
    }

    fun setDrivingMode(on: Boolean) {
        prefs.drivingMode = on
        _uiState.update { it.copy(drivingMode = on) }
        if (on && _uiState.value.isNavigating) {
            maybeRecalcDriving(_gpsHud.value.userLat, _gpsHud.value.userLon, force = true)
        }
    }

    private suspend fun fetchNavRoute(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double
    ) = if (_uiState.value.drivingMode) {
        peakRepository.getDrivingRouteWithOfflineCache(startLat, startLon, endLat, endLon)
    } else {
        peakRepository.getWalkingRouteWithOfflineCache(startLat, startLon, endLat, endLon)
    }

    private fun routeProfile(): String =
        _uiState.value.navProfile.osrmProfile

    private fun maybeRecalcDriving(lat: Double, lon: Double, force: Boolean = false) {
        if (!_uiState.value.drivingMode || !_uiState.value.isNavigating) return
        if (driveRecalcJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force && now - lastDriveRecalcMs < 14_000L) return
        lastDriveRecalcMs = now
        val track = _uiState.value.appliedTrack ?: return
        val end = track.waypoints.lastOrNull() ?: return
        driveRecalcJob = viewModelScope.launch {
            val pts = peakRepository.getDrivingRouteWithOfflineCache(lat, lon, end.lat, end.lon)
            if (pts != null && pts.size >= 2 &&
                _uiState.value.isNavigating && _uiState.value.drivingMode
            ) {
                val newTrack = track.copy(
                    waypoints = pts.map {
                        com.peaks.tracker.data.model.Waypoint(lat = it.lat, lon = it.lon)
                    }
                )
                val metrics = computeNavMetrics(lat, lon, newTrack)
                _uiState.update {
                    it.copy(
                        appliedTrack = newTrack,
                        route = pts,
                        routeDistance = computeRouteDistance(pts),
                        distanceToNavEnd = metrics.remainingM,
                        bearingToNavEnd = metrics.bearingToEnd,
                        navProgressIndex = metrics.nearestIndex
                    )
                }
            }
        }
    }

    /** Apply a saved track on the map and enter live third-person navigation. */
    fun applySavedTrack(track: Track) {
        if (track.waypoints.size < 2) return
        val g = _gpsHud.value
        val metrics = computeNavMetrics(g.userLat, g.userLon, track)
        _uiState.update {
            it.copy(
                appliedTrack = track,
                isNavigating = true,
                selectedPeak = null,
                selectedTrail = null,
                distanceToNavEnd = metrics.remainingM,
                bearingToNavEnd = metrics.bearingToEnd,
                navProgressIndex = metrics.nearestIndex
            )
        }
        _gpsHud.update {
            it.copy(
                distanceToNavEnd = metrics.remainingM,
                bearingToNavEnd = metrics.bearingToEnd,
                navProgressIndex = metrics.nearestIndex
            )
        }
    }

    fun applySavedTrackById(trackId: String) {
        viewModelScope.launch {
            val track = trackRepository.getAllTracks().firstOrNull { it.id == trackId } ?: return@launch
            applySavedTrack(track)
        }
    }

    /** Navigate from the current position to an arbitrary tapped point using [MapUiState.navProfile]. */
    fun navigateTo(destLat: Double, destLon: Double) {
        val g = _gpsHud.value
        viewModelScope.launch {
            val pts = peakRepository.getRouteWithOfflineCache(
                routeProfile(), g.userLat, g.userLon, destLat, destLon
            )
            if (pts != null && pts.size >= 2) {
                applySavedTrack(
                    Track(
                        name = "مسیر به مقصد",
                        waypoints = pts.map { Waypoint(lat = it.lat, lon = it.lon) }
                    )
                )
                _uiState.update { it.copy(viewMode = MapViewMode.FOLLOW_NAV) }
            } else {
                _uiState.update { it.copy(mapMessage = "مسیری به این مقصد پیدا نشد") }
            }
        }
    }

    fun stopNavigation() {
        _uiState.update {
            it.copy(
                appliedTrack = null,
                isNavigating = false,
                distanceToNavEnd = null,
                bearingToNavEnd = null,
                navProgressIndex = 0
            )
        }
        _gpsHud.update {
            it.copy(distanceToNavEnd = null, bearingToNavEnd = null, navProgressIndex = 0)
        }
    }

    /**
     * Update heading from the device compass (sensor rate).
     * Used for the my-location marker direction and heading-up map orientation.
     * 0° (north) is a valid heading — tracked via [MapGpsHudState.hasCompassHeading].
     */
    fun updateCompassBearing(azimuth: Float) {
        val normalized = ((azimuth % 360f) + 360f) % 360f
        _gpsHud.update {
            it.copy(userBearing = normalized, hasCompassHeading = true)
        }
    }

    fun refreshWeather() {
        val g = _gpsHud.value
        maybeRefreshWeather(g.userLat, g.userLon, force = true)
    }

    private fun maybeRefreshWeather(lat: Double, lon: Double, force: Boolean) {
        if (!networkMonitor.isOnline) return
        if (weatherJob?.isActive == true) return
        val prev = _weather.value
        if (!force && prev != null) {
            val age = System.currentTimeMillis() - prev.fetchedAtMs
            val moved = GeoUtils.haversineMeters(prev.lat, prev.lon, lat, lon)
            if (age < 8 * 60_000L && moved < 2_500) return
        }
        weatherJob = viewModelScope.launch {
            _weather.value = weatherRepository.fetch(lat, lon, force)
        }
    }

    private fun fetchElevationForUser(lat: Double, lon: Double) {
        // Single in-flight DEM fetch — avoid launching one coroutine per GPS tick.
        if (elevJob?.isActive == true) return
        elevJob = viewModelScope.launch {
            val elev = peakRepository.getElevation(lat, lon)
            val source = if (elev != null) "api" else "—"
            _gpsHud.update {
                it.copy(userAltitude = elev ?: it.userAltitude, userAltitudeSource = source)
            }
            _uiState.update {
                it.copy(userAltitude = elev ?: it.userAltitude, userAltitudeSource = source)
            }
        }
    }

    fun loadPeaksNearby() {
        val state = _uiState.value
        val category = state.placeCategory
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPeaks = true, peaksError = null) }
            if (!networkMonitor.isOnline) {
                _uiState.update {
                    it.copy(
                        isLoadingPeaks = false,
                        peaksError = "No nearby places found"
                    )
                }
                return@launch
            }
            val places = peakRepository.getPlacesNearby(
                state.userLat,
                state.userLon,
                category = category
            ).take(MAX_MAP_PEAKS)
            _uiState.update {
                it.copy(
                    peaks = places,
                    isLoadingPeaks = false,
                    peaksError = if (places.isEmpty()) "No nearby places found" else null
                )
            }
            // Elev for a few only — full batch was causing map jank
            enrichPeakElevations(places.take(8))
            // Trails only when a place is selected (not on every nearby refresh)
        }
        // Community layer is independent and already rate-limited
        loadCommunityNearby()
    }

    fun setPlaceCategory(category: PlaceCategory) {
        val prev = _uiState.value.placeCategory
        if (prev == category) return
        _uiState.update { it.copy(placeCategory = category) }
        // Refresh nearby markers + re-run active search under the new filter
        loadPeaksNearby()
        val q = _uiState.value.searchQuery
        if (q.trim().length >= 2) {
            setSearchQuery(q)
        }
    }

    private fun enrichPeakElevations(peaks: List<Peak>) {
        val missing = peaks.filter { it.elevation == null }.take(8)
        if (missing.isEmpty()) return
        viewModelScope.launch {
            val points = missing.map { it.lat to it.lon }
            val elevs = peakRepository.getElevations(points)
            val elevMap = missing.mapIndexed { idx, p -> p.id to elevs.getOrNull(idx) }
                .filter { it.second != null }
                .toMap()
            if (elevMap.isEmpty()) return@launch
            // Only update elevations in-place; overlay key ignores elev so map won't rebuild
            _uiState.update { state ->
                state.copy(
                    peaks = state.peaks.map { p ->
                        elevMap[p.id]?.let { e -> p.copy(elevation = e) } ?: p
                    }
                )
            }
        }
    }

    fun selectPeak(peak: Peak) {
        val s = _uiState.value
        val dist = GeoUtils.haversineMeters(s.userLat, s.userLon, peak.lat, peak.lon)
        val bearing = GeoUtils.bearingDegrees(s.userLat, s.userLon, peak.lat, peak.lon)
        _uiState.update {
            it.copy(
                selectedPeak = peak,
                trails = emptyList(),
                selectedTrail = null,
                isLoadingTrails = false,
                driveRoute = emptyList(),
                driveDistance = null,
                distanceToSelected = dist,
                bearingToSelected = bearing
            )
        }
        // Overpass پاکوب layer removed — only OSRM route + community trails remain
        loadRouteToPeak(peak)
        if (peak.elevation == null) {
            viewModelScope.launch {
                val elev = peakRepository.getElevation(peak.lat, peak.lon)
                _uiState.update { cur ->
                    cur.copy(
                        selectedPeak = cur.selectedPeak?.copy(elevation = elev),
                        peaks = cur.peaks.map { if (it.id == peak.id) it.copy(elevation = elev) else it }
                    )
                }
            }
        }
    }

    fun clearSelection() {
        _uiState.update {
            it.copy(
                selectedPeak = null,
                distanceToSelected = null,
                bearingToSelected = null
            )
        }
    }

    fun setTargetPeak(peak: Peak) {
        val s = _uiState.value
        val dist = GeoUtils.haversineMeters(s.userLat, s.userLon, peak.lat, peak.lon)
        val bearing = GeoUtils.bearingDegrees(s.userLat, s.userLon, peak.lat, peak.lon)
        _uiState.update {
            it.copy(
                targetPeak = peak,
                distanceToTarget = dist,
                bearingToTarget = bearing
            )
        }
        loadRouteToPeak(peak)
    }

    /**
     * Enter live navigation toward a peak.
     * Instant straight-line path first (no lag), then upgrade to walking route in background.
     */
    fun startLiveNavToPeak(peak: Peak) {
        val s = _uiState.value
        val g = _gpsHud.value
        val startLat = if (g.gpsHasFix) g.userLat else if (s.gpsHasFix) s.userLat else s.lastKnownLat
        val startLon = if (g.gpsHasFix) g.userLon else if (s.gpsHasFix) s.userLon else s.lastKnownLon
        val dist = GeoUtils.haversineMeters(startLat, startLon, peak.lat, peak.lon)
        val bearing = GeoUtils.bearingDegrees(startLat, startLon, peak.lat, peak.lon)

        // Immediate straight-line so UI never freezes waiting on OSRM
        val instantTrack = Track(
            name = peak.name ?: "Destination",
            peakName = peak.name,
            waypoints = listOf(
                Waypoint(lat = startLat, lon = startLon, elevation = g.userAltitude ?: 0.0),
                Waypoint(
                    lat = peak.lat,
                    lon = peak.lon,
                    elevation = peak.elevation ?: 0.0
                )
            )
        )
        val instantMetrics = computeNavMetrics(startLat, startLon, instantTrack)
        _uiState.update {
            it.copy(
                targetPeak = peak,
                selectedPeak = null,
                selectedTrail = null,
                distanceToTarget = dist,
                bearingToTarget = bearing,
                appliedTrack = instantTrack,
                isNavigating = true,
                isLoadingRoute = true,
                route = emptyList(),
                routeDistance = dist,
                distanceToNavEnd = instantMetrics.remainingM,
                bearingToNavEnd = instantMetrics.bearingToEnd,
                navProgressIndex = instantMetrics.nearestIndex
            )
        }
        _gpsHud.update {
            it.copy(
                distanceToNavEnd = instantMetrics.remainingM,
                bearingToNavEnd = instantMetrics.bearingToEnd,
                navProgressIndex = instantMetrics.nearestIndex
            )
        }

        // Background: upgrade to real walking route when network answers
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            val routePts = try {
                if (startLat != 0.0 || startLon != 0.0) {
                    fetchNavRoute(startLat, startLon, peak.lat, peak.lon)
                } else null
            } catch (_: Exception) {
                null
            }

            if (routePts != null && routePts.size >= 2) {
                val waypoints = routePts.map { Waypoint(lat = it.lat, lon = it.lon) }
                val track = Track(
                    name = peak.name ?: "Destination",
                    peakName = peak.name,
                    waypoints = waypoints
                )
                val metrics = computeNavMetrics(startLat, startLon, track)
                // Only apply if still navigating to same peak
                if (_uiState.value.isNavigating &&
                    _uiState.value.targetPeak?.id == peak.id
                ) {
                    _uiState.update {
                        it.copy(
                            route = routePts,
                            routeDistance = computeRouteDistance(routePts),
                            appliedTrack = track,
                            isLoadingRoute = false,
                            distanceToNavEnd = metrics.remainingM,
                            bearingToNavEnd = metrics.bearingToEnd,
                            navProgressIndex = metrics.nearestIndex
                        )
                    }
                    _gpsHud.update {
                        it.copy(
                            distanceToNavEnd = metrics.remainingM,
                            bearingToNavEnd = metrics.bearingToEnd,
                            navProgressIndex = metrics.nearestIndex
                        )
                    }
                    peakRepository.saveRouteForOffline(
                        routeProfile(), startLat, startLon, peak.lat, peak.lon, routePts
                    )
                }
            } else {
                _uiState.update { it.copy(isLoadingRoute = false) }
            }
        }
    }

    fun clearTarget() {
        _uiState.update {
            it.copy(
                targetPeak = null,
                route = emptyList(),
                routeDistance = null,
                distanceToTarget = null,
                bearingToTarget = null
            )
        }
    }

    fun loadRouteToPeak(peak: Peak) {
        val s = _uiState.value
        val g = _gpsHud.value
        // Always use current GPS location if available, fallback to last known
        val startLat = if (g.gpsHasFix) g.userLat else s.lastKnownLat
        val startLon = if (g.gpsHasFix) g.userLon else s.lastKnownLon
        if (startLat == 0.0 && startLon == 0.0) return
        routeJob?.cancel()
        val peakId = peak.id
        routeJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingRoute = true) }
            // Use offline-capable route fetching
            val route = fetchNavRoute(startLat, startLon, peak.lat, peak.lon)
            // Ignore stale results if the user selected another peak meanwhile
            val stillCurrent = _uiState.value.targetPeak?.id == peakId ||
                _uiState.value.selectedPeak?.id == peakId
            if (!stillCurrent) {
                _uiState.update { it.copy(isLoadingRoute = false) }
                return@launch
            }
            _uiState.update {
                it.copy(
                    route = route ?: emptyList(),
                    routeDistance = route?.let { pts -> computeRouteDistance(pts) },
                    isLoadingRoute = false
                )
            }
            // Save for offline use
            route?.let {
                peakRepository.saveRouteForOffline(
                    routeProfile(), startLat, startLon, peak.lat, peak.lon, it
                )
            }
        }
    }

    fun selectTrail(trail: Trail) {
        val s = _uiState.value
        val peak = s.selectedPeak ?: s.targetPeak ?: return
        // Always use GPS location if available
        val startLat = if (s.gpsHasFix) s.userLat else s.lastKnownLat
        val startLon = if (s.gpsHasFix) s.userLon else s.lastKnownLon
        val trailStart = trail.points.firstOrNull() ?: return
        // Enter live nav when a trail path is chosen on the map
        val pseudoTrack = Track(
            name = trail.name ?: "Trail",
            peakName = peak.name,
            waypoints = trail.points.map { Waypoint(lat = it.lat, lon = it.lon) }
        )
        val metrics = computeNavMetrics(s.userLat, s.userLon, pseudoTrack)
        _uiState.update {
            it.copy(
                selectedTrail = trail,
                targetPeak = peak,
                appliedTrack = pseudoTrack,
                isNavigating = true,
                distanceToNavEnd = metrics.remainingM,
                bearingToNavEnd = metrics.bearingToEnd,
                navProgressIndex = metrics.nearestIndex
            )
        }
        if (startLat != 0.0 || startLon != 0.0) {
            viewModelScope.launch {
                _uiState.update { it.copy(isLoadingDrive = true) }
                val drive = peakRepository.getDrivingRouteWithOfflineCache(
                    startLat, startLon, trailStart.lat, trailStart.lon
                )
                _uiState.update {
                    it.copy(
                        driveRoute = drive ?: emptyList(),
                        driveDistance = drive?.let { pts -> computeRouteDistance(pts) },
                        isLoadingDrive = false
                    )
                }
            }
        }
    }

    private fun computeRouteDistance(points: List<GeoPoint2>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoUtils.haversineMeters(
                points[i - 1].lat, points[i - 1].lon,
                points[i].lat, points[i].lon
            )
        }
        return total
    }

    /**
     * Live search with debounce. Does NOT rebuild map markers on each keystroke
     * (that was the main search-panel jank). Markers update only on explicit search / click.
     */
    fun setSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q, searchError = null) }
        searchJob?.cancel()
        val trimmed = q.trim()
        if (trimmed.length < 2) {
            _uiState.update {
                it.copy(searchResults = emptyList(), isSearching = false)
            }
            return
        }
        searchJob = viewModelScope.launch {
            // Debounce longer so we don't spam Nominatim while typing
            delay(550)
            // Skip if query changed again during debounce (job would be cancelled anyway)
            if (_uiState.value.searchQuery.trim() != trimmed) return@launch
            _uiState.update { it.copy(isSearching = true) }
            val state = _uiState.value
            val results = peakRepository.liveSearch(
                trimmed,
                state.userLat,
                state.userLon,
                category = state.placeCategory
            )
            val filtered = applyElevationFilter(results, state.minElevationFilter).take(20)
            val err = when {
                filtered.isNotEmpty() -> null
                !networkMonitor.isOnline ->
                    getApplication<Application>().getString(com.peaks.tracker.R.string.t_32eae61947b9)
                else ->
                    getApplication<Application>().getString(com.peaks.tracker.R.string.search_no_results)
            }
            _uiState.update {
                it.copy(
                    searchResults = filtered,
                    isSearching = false,
                    searchError = err
                )
            }
            // Intentionally do NOT push results into map peaks here — keeps pan/zoom smooth
        }
    }

    private fun applyElevationFilter(
        results: List<SearchResult>,
        min: Int?
    ): List<SearchResult> {
        if (min == null) return results
        return results.filter { (it.peak.elevation ?: 0.0) >= min }
    }

    fun setMinElevationFilter(meters: Int?) {
        _uiState.update { it.copy(minElevationFilter = meters) }
        val q = _uiState.value.searchQuery
        if (q.trim().length >= 2) {
            // Re-run search so unfiltered remote results are available when clearing filter
            setSearchQuery(q)
        }
    }

    fun commitSearchToHistory() {
        val q = _uiState.value.searchQuery.trim()
        if (q.isNotBlank()) {
            prefs.addSearchHistory(q)
            _uiState.update { it.copy(searchHistory = prefs.getSearchHistory()) }
        }
    }

    fun applyHistoryQuery(q: String) {
        setSearchQuery(q)
    }

    fun clearSearchHistory() {
        prefs.clearSearchHistory()
        _uiState.update { it.copy(searchHistory = emptyList()) }
    }

    fun searchPeaks() {
        searchJob?.cancel()
        val state = _uiState.value
        val q = state.searchQuery.trim()
        if (q.isBlank()) return
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, searchError = null) }
            val results = peakRepository.liveSearch(
                q,
                state.userLat,
                state.userLon,
                category = state.placeCategory
            )
            val filtered = applyElevationFilter(results, state.minElevationFilter)
            prefs.addSearchHistory(q)
            val err = when {
                filtered.isNotEmpty() -> null
                !networkMonitor.isOnline ->
                    getApplication<Application>().getString(com.peaks.tracker.R.string.t_32eae61947b9)
                else ->
                    getApplication<Application>().getString(com.peaks.tracker.R.string.search_no_results)
            }
            // Explicit Search: show hits on map (capped)
            val mapPeaks = if (filtered.isNotEmpty()) {
                filtered.map { it.peak }.take(MAX_MAP_PEAKS)
            } else {
                _uiState.value.peaks
            }
            _uiState.update {
                it.copy(
                    searchResults = filtered.take(20),
                    isSearching = false,
                    searchHistory = prefs.getSearchHistory(),
                    searchError = err,
                    peaks = mapPeaks
                )
            }
        }
    }

    companion object {
        /** Hard cap for map overlay performance. */
        private const val MAX_MAP_PEAKS = 36
    }

    fun onMapTap(lat: Double, lon: Double) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    tappedPoint = GeoPoint2(lat, lon),
                    isLoadingTappedElev = true,
                    tappedElevation = null
                )
            }
            val elev = peakRepository.getElevation(lat, lon)
            _uiState.update {
                it.copy(tappedElevation = elev, isLoadingTappedElev = false)
            }
        }
    }

    fun clearTappedPoint() {
        _uiState.update { it.copy(tappedPoint = null, tappedElevation = null) }
    }

    fun startTracking(peakName: String? = null) {
        // Double-tap / stale UI state must not start a second recording.
        if (_uiState.value.isTracking || _uiState.value.currentTrack != null) return
        val s = _uiState.value
        val g = _gpsHud.value
        val defaultName = "Track ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())}"
        var track = Track(
            name = peakName?.takeIf { it.isNotBlank() } ?: defaultName,
            peakName = peakName
        )
        if (g.gpsHasFix) {
            track = track.withWaypoint(
                Waypoint(
                    lat = g.userLat,
                    lon = g.userLon,
                    elevation = g.userAltitude ?: 0.0,
                    source = g.userAltitudeSource
                )
            )
        }
        _uiState.update {
            it.copy(
                isTracking = true,
                currentTrack = track,
                targetPeak = peakName?.let { name ->
                    s.peaks.firstOrNull { p -> p.name == name }
                } ?: s.targetPeak
            )
        }
        publishLiveActive(track)
        viewModelScope.launch {
            trackRepository.saveActiveTrack(track)
        }
        TrackingLocationService.start(getApplication())
    }

    private fun addWaypointFromGps(lat: Double, lon: Double, altitude: Double) {
        val track = _uiState.value.currentTrack ?: return
        val last = track.waypoints.lastOrNull()
        if (last != null) {
            val d = GeoUtils.haversineMeters(lat, lon, last.lat, last.lon)
            if (d < 5.0) return
        }
        val updated = track.withWaypoint(
            Waypoint(
                lat = lat,
                lon = lon,
                elevation = altitude,
                source = _uiState.value.userAltitudeSource
            )
        )
        _uiState.update { it.copy(currentTrack = updated) }
        // Publish every append so FGS Stop sees the last ~5s not yet in Room.
        publishLiveActive(updated)
        val now = System.currentTimeMillis()
        if (now - lastActiveSaveMs > 5000) {
            lastActiveSaveMs = now
            viewModelScope.launch {
                trackRepository.saveActiveTrack(updated)
            }
        }
    }

    /**
     * Add a photo or video to the currently recording track.
     * This is the SINGLE WRITER for media on the active track.
     */
    fun addTrackMedia(type: TrackMediaType, path: String) {
        val track = _uiState.value.currentTrack ?: return
        val media = TrackMedia(type, path)
        val updated = track.copy(media = track.media + media)
        _uiState.update { it.copy(currentTrack = updated) }
        publishLiveActive(updated)
        viewModelScope.launch {
            trackRepository.saveActiveTrack(updated)
        }
    }

    fun stopTracking() {
        if (!_uiState.value.isTracking) return
        val track = _uiState.value.currentTrack ?: return
        val fallbackName =
            "Track ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(track.startTime))}"
        val completed = track.copy(
            endTime = System.currentTimeMillis(),
            name = track.peakName?.takeIf { it.isNotBlank() }
                ?: track.name.takeIf { it.isNotBlank() }
                ?: fallbackName
        )
        publishLiveActive(null)
        viewModelScope.launch {
            trackRepository.saveTrack(completed)
        }
        _uiState.update {
            it.copy(
                isTracking = false,
                currentTrack = null,
                targetPeak = null,
                route = emptyList(),
                distanceToTarget = null,
                bearingToTarget = null
            )
        }
        // saveTrack above replaces this row as inactive; a separate
        // clear-active call could race and clear a newly started track.
        TrackingLocationService.stop(getApplication())
    }

    private fun publishLiveActive(track: Track?) {
        container.liveActiveTrack.value = track
    }

    override fun onCleared() {
        searchJob?.cancel()
        routeJob?.cancel()
        communityJob?.cancel()
        elevJob?.cancel()
        gpsJob?.cancel()
        val track = _uiState.value.currentTrack
        if (track != null) {
            // Keep the live holder populated so notification Stop still has the
            // last ~5s if the ViewModel dies while FGS continues (config change).
            publishLiveActive(track)
            // viewModelScope is cancelled during clearing; flush on the
            // app scope so the last waypoints actually reach Room.
            container.appScope.launch {
                trackRepository.saveActiveTrack(track)
            }
            // Keep FGS running if recording continues after ViewModel clear (config change).
        }
        super.onCleared()
    }
}
