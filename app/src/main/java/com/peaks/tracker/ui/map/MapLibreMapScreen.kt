package com.peaks.tracker.ui.map

import android.Manifest
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.peaks.tracker.BuildConfig
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.map.OFFLINE_BASE_INDEX
import com.peaks.tracker.data.map.OfflinePack
import com.peaks.tracker.data.map.preferOfflineInitially
import com.peaks.tracker.data.model.GeoPoint2
import com.peaks.tracker.data.model.Peak
import com.peaks.tracker.data.model.SearchResult
import com.peaks.tracker.data.util.GeoUtils
import com.peaks.tracker.ui.tools.ToolPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import com.peaks.tracker.ui.map.MapNavOverlays
import com.peaks.tracker.ui.map.TrackCameraScreen
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import kotlin.math.abs
import kotlin.math.cos

private val BASE_LAYER_IDS = arrayOf("base-osm", "base-topo", "base-sat", "base-dark")

/** Offline MBTiles layers are "base-offline-<pack>" (index [OFFLINE_BASE_INDEX]). */
private const val OFFLINE_LAYER_PREFIX = "base-offline-"

/** Basemap chips: label + index into [BASE_LAYER_IDS]. */
private val BASE_CHOICES = listOf(
    "نقشه" to 0,
    "توپو" to 1,
    "ماهواره" to 2,
    "تیره" to 3
)

/**
 * ONE MapLibre map surface that serves both 2D and 3D, switched purely by
 * [MapUiState.viewMode] (camera pitch + behaviour). This is the unified engine
 * that replaces the osmdroid 2D screen and the separate MapLibre 3D screen.
 *
 * @param mapViewModel shared view model (same instance as the rest of the app —
 *        recording has exactly one writer; we only READ [trackRepo.activeTrackFlow]).
 * @param initialMode mode to enter when this surface opens (e.g. 3D from the old
 *        terrain route). Driven into [MapUiState.viewMode] once on launch.
 * @param cameraController shared handle so the next UI round can re-center / follow.
 * @param onRouteToDestination invoked after a non-peak tap ("route to here").
 *        Suspends so the caller can run routing; default is a no-op.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapLibreMapScreen(
    mapViewModel: MapViewModel,
    initialMode: MapViewMode = MapViewMode.MAP_2D,
    cameraController: MapCameraController = remember { MapCameraController() },
    onBack: (() -> Unit)? = null,
    onNavigateToPeakInfo: (Peak) -> Unit = {},
    onNavigateToTracks: () -> Unit = {},
    onNavigateToCommunity: () -> Unit = {},
    onNavigateToTools: (ToolPage) -> Unit = {},
    onNavigateToOfflineMaps: () -> Unit = {},
    onNavigateToTerrain3D: (Double, Double) -> Unit = { _, _ -> },
    onNavigateToSkyEvents: () -> Unit = {},
    onRouteToDestination: suspend (Double, Double) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context) // mandatory before MapView ctor (throws otherwise)
        MapView(context).also { it.onCreate(null) }
    }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    val container = remember { PeaksApplication.from(context).container }
    val trackRepo = remember { container.trackRepository }
    var baseIndex by remember { mutableIntStateOf(1) } // topo default
    var baseTouched by remember { mutableStateOf(false) }
    var offlinePacks by remember { mutableStateOf<List<OfflinePack>>(emptyList()) }
    val offlineRegions by container.offlineMapManager.regions
        .collectAsStateWithLifecycle()
    var styleReady by remember { mutableStateOf(false) }
    var userInteracting by remember { mutableStateOf(false) }
    val touchHandler = remember { Handler(Looper.getMainLooper()) }
    val touchTimeout = remember {
        Runnable { userInteracting = false }
    }
    var showMenu by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val uiState by mapViewModel.uiState.collectAsStateWithLifecycle()
    val gps by mapViewModel.gpsHud.collectAsStateWithLifecycle()
    val activeTrack by trackRepo.activeTrackFlow.collectAsStateWithLifecycle(initialValue = null)

    val permissionLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    val scope = rememberCoroutineScope()

    // Apply the requested opening mode once.
    LaunchedEffect(Unit) {
        if (mapViewModel.uiState.value.viewMode != initialMode) {
            mapViewModel.setViewMode(initialMode)
        }
    }

    // Downloaded MBTiles packs -> offline basemap layers. Reload whenever
    // the installed-region list changes (download finished / pack removed).
    LaunchedEffect(offlineRegions) {
        val packs = withContext(Dispatchers.IO) {
            container.offlineMapManager.mbtilesPacks
        }
        offlinePacks = packs
        if (!baseTouched &&
            preferOfflineInitially(container.prefs.preferOfflineMbtiles, packs.size)
        ) {
            baseIndex = OFFLINE_BASE_INDEX
        } else if (baseIndex == OFFLINE_BASE_INDEX && packs.isEmpty()) {
            baseIndex = 1
        }
    }

    LaunchedEffect(offlinePacks, styleReady, baseIndex) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        ensureOfflineLayers(map, offlinePacks, visible = baseIndex == OFFLINE_BASE_INDEX)
    }

    // --- Layer feeding (single source of truth = uiState) -------------------

    LaunchedEffect(uiState.peaks, styleReady) {
        val map = mapRef ?: return@LaunchedEffect
        ensurePeaksLayer(map, buildPeaksGeoJson(uiState.peaks))
    }

    LaunchedEffect(activeTrack, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val style = map.getStyle() ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>("track-line")
            ?.setGeoJson(buildLineGeoJson(activeTrack?.waypoints?.map { GeoPoint2(it.lat, it.lon) }))
    }

    LaunchedEffect(gps.gpsHasFix, gps.userLat, gps.userLon, styleReady) {
        if (!styleReady || !gps.gpsHasFix) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        map.getStyle()?.getSourceAs<GeoJsonSource>("user-loc")
            ?.setGeoJson(pointFeatureJson(gps.userLat, gps.userLon))
    }

    LaunchedEffect(uiState.tappedPoint, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val json = uiState.tappedPoint?.let { pointFeatureJson(it.lat, it.lon) }
            ?: "{\"type\":\"FeatureCollection\",\"features\":[]}"
        map.getStyle()?.getSourceAs<GeoJsonSource>("tap-point")?.setGeoJson(json)
    }

    LaunchedEffect(uiState.trails, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val lines = uiState.trails.mapNotNull { it.points.takeIf { p -> p.size >= 2 } }
        map.getStyle()?.getSourceAs<GeoJsonSource>("trails-line")
            ?.setGeoJson(buildMultiLineGeoJson(lines))
    }

    LaunchedEffect(uiState.communityTrails, uiState.showCommunityOnMap, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val lines = if (uiState.showCommunityOnMap) {
            uiState.communityTrails.mapNotNull { t ->
                t.geometry?.map { GeoPoint2(it.lat, it.lon) }?.takeIf { p -> p.size >= 2 }
            }
        } else emptyList()
        map.getStyle()?.getSourceAs<GeoJsonSource>("community-line")
            ?.setGeoJson(buildMultiLineGeoJson(lines))
    }

    LaunchedEffect(uiState.route, uiState.driveRoute, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        val routePts = uiState.route.ifEmpty { uiState.driveRoute }
        map.getStyle()?.getSourceAs<GeoJsonSource>("route-line")
            ?.setGeoJson(buildLineGeoJson(routePts))
    }

    LaunchedEffect(uiState.searchResults, styleReady) {
        if (!styleReady) return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        map.getStyle()?.getSourceAs<GeoJsonSource>("search-marks")
            ?.setGeoJson(buildSearchGeoJson(uiState.searchResults))
    }

    // --- Camera: per-GPS-tick follow loop (third-person nav) ---------------

    LaunchedEffect(Unit) {
        var lastFollowMs = 0L
        mapViewModel.gpsHud.collect { g ->
            val map = mapRef ?: return@collect
            if (!styleReady) return@collect
            val mode = mapViewModel.uiState.value.viewMode
            if (mode != MapViewMode.FOLLOW_NAV || !g.gpsHasFix || userInteracting) return@collect
            // ponytail: GPS is ~1 Hz, so this already meets the ≤5 Hz ceiling.
            // If the fix rate ever rises we cap here; we intentionally do NOT
            // detect manual pan/zoom interruption yet — follow simply resumes on
            // the next GPS tick (acceptable per spec). Upgrade path: track
            // MapLibreMap's move-by-user events to pause/resume with a timeout.
            val now = System.currentTimeMillis()
            if (now - lastFollowMs < 180) return@collect
            lastFollowMs = now
            followCamera(map, g.userLat, g.userLon, effectiveHeading(g))
        }
    }

    // --- Camera: mode transitions (animate tilt/bearing on switch) ----------

    LaunchedEffect(uiState.viewMode, styleReady) {
        val map = mapRef ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val cur = map.cameraPosition
        when (uiState.viewMode) {
            MapViewMode.MAP_2D -> {
                // Flat, north-up. Manual pan/zoom is allowed; do not fight the user.
                map.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(cur.target)
                            .zoom(cur.zoom)
                            .tilt(0.0)
                            .bearing(0.0)
                            .build()
                    )
                )
            }
            MapViewMode.ORBIT_3D -> {
                // Free orbit: tilt, keep current bearing.
                map.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(cur.target)
                            .zoom(cur.zoom)
                            .tilt(60.0)
                            .bearing(cur.bearing)
                            .build()
                    )
                )
            }
            MapViewMode.FOLLOW_NAV -> {
                // Let the follow loop take over; start immediately if we have a fix.
                val g = mapViewModel.gpsHud.value
                if (g.gpsHasFix) followCamera(map, g.userLat, g.userLon, effectiveHeading(g))
            }
        }
    }

    DisposableEffect(lifecycle, mapView) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onDestroy()
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B1C33))) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize()) { mv ->
            if (mapRef != null) return@AndroidView  // already set up — skip on recomposition
            mv.getMapAsync { map ->
                mapRef = map
                cameraController.map = map
                // Pause follow-camera while user is manually panning/zooming.
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        userInteracting = true
                        touchHandler.removeCallbacks(touchTimeout)
                    }
                }
                map.addOnCameraIdleListener {
                    touchHandler.removeCallbacks(touchTimeout)
                    touchHandler.postDelayed(touchTimeout, 1000)
                }
                val start = mapViewModel.uiState.value
                map.setStyle(Style.Builder().fromJson(MAP_STYLE_JSON)) {
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(
                                    LatLng(
                                        if (start.gpsHasFix || start.userLat != 0.0) start.userLat
                                        else 35.7219,
                                        if (start.gpsHasFix || start.userLon != 0.0) start.userLon
                                        else 51.3347
                                    )
                                )
                                .zoom(12.5)
                                .tilt(if (initialMode == MapViewMode.ORBIT_3D) 60.0 else 0.0)
                                .bearing(0.0)
                                .build()
                        )
                    )
                    ensurePeaksLayer(map, buildPeaksGeoJson(start.peaks))
                    ensureTrackLayer(map)
                    ensureUserLocLayer(map)
                    ensureTapPointLayer(map)
                    ensureLineLayer(map, "trails-line-layer", "trails-line", "#7E57C2", 3f)
                    ensureLineLayer(map, "community-line-layer", "community-line", "#26A69A", 3f)
                    ensureLineLayer(map, "route-line-layer", "route-line", "#00C853", 5f)
                    ensureSearchLayer(map)
                    styleReady = true

                    map.addOnMapClickListener { clickLatLng ->
                        val style = map.getStyle() ?: return@addOnMapClickListener false
                        val pixel = map.getProjection().toScreenLocation(clickLatLng)
                        val hit = map.queryRenderedFeatures(pixel, "peaks-layer").firstOrNull()
                        if (hit != null) {
                            val idStr = hit.getStringProperty("id")
                            val id = runCatching { idStr.toLong() }.getOrNull()
                            val peak = id?.let { i ->
                                mapViewModel.uiState.value.peaks.firstOrNull { p -> p.id == i }
                            }
                            if (peak != null) {
                                mapViewModel.selectPeak(peak)
                                onNavigateToPeakInfo(peak)
                            }
                            true
                        } else {
                            mapViewModel.clearSelection()
                            mapViewModel.onMapTap(clickLatLng.latitude, clickLatLng.longitude)
                            scope.launch { onRouteToDestination(clickLatLng.latitude, clickLatLng.longitude) }
                            true
                        }
                    }
                }
            }
        }

        onBack?.let { back ->
            FilledIconButton(
                onClick = back,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(12.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
        }

        // My location + app menu (top-end column).
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledIconButton(
                onClick = {
                    val map = mapRef ?: return@FilledIconButton
                    val loc = if (gps.gpsHasFix) gps.userLat to gps.userLon
                    else currentLocation(context)
                    if (loc != null) {
                        if (uiState.viewMode == MapViewMode.FOLLOW_NAV) {
                            followCamera(map, loc.first, loc.second, effectiveHeading(gps))
                        } else {
                            map.animateCamera(
                                CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(LatLng(loc.first, loc.second))
                                        .zoom(13.5)
                                        .tilt(if (uiState.viewMode == MapViewMode.ORBIT_3D) 60.0 else 0.0)
                                        .build()
                                )
                            )
                        }
                    }
                },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(Icons.Filled.MyLocation, contentDescription = "My location")
            }
            FilledIconButton(
                onClick = { showMenu = true },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(Icons.Filled.Menu, contentDescription = "منو")
            }
        }

        // Record track button (bottom-end).
        FilledIconButton(
            onClick = {
                if (activeTrack == null) {
                    if (ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_FINE_LOCATION
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    } else {
                        mapViewModel.startTracking()
                    }
                } else {
                    mapViewModel.stopTracking()
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (activeTrack == null) Color(0xFFE53935) else Color(0xFFC62828),
                contentColor = Color.White
            )
        ) {
            Icon(
                if (activeTrack == null) Icons.Filled.FiberManualRecord else Icons.Filled.Stop,
                contentDescription = if (activeTrack == null) "شروع ضبط" else "توقف ضبط"
            )
        }

        // Recording strip (bottom-center).
        var showCamera by remember { mutableStateOf(false) }

        if (activeTrack != null && !showCamera) {
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f)
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.FiberManualRecord,
                        contentDescription = null,
                        tint = Color(0xFFE53935),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "در حال ضبط مسیر",
                            color = Color(0xFFE53935),
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                        activeTrack?.let { t ->
                            Text(
                                buildString {
                                    append(GeoUtils.formatDistance(t.distance))
                                    append(" · ")
                                    append(t.waypoints.size)
                                    append(" نقطه")
                                    if (t.elevationGain > 0) {
                                        append(" · +")
                                        append(t.elevationGain.toInt())
                                        append('m')
                                    }
                                },
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                    FilledIconButton(
                        onClick = { showCamera = true },
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Icon(
                            Icons.Filled.PhotoCamera,
                            contentDescription = "دوربین",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    FilledTonalButton(
                        onClick = { mapViewModel.stopTracking() },
                        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFFC62828),
                            contentColor = Color.White
                        ),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 8.dp, vertical = 4.dp
                        ),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = "توقف ضبط",
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Camera overlay
        val cameraTrack = activeTrack
        if (showCamera && cameraTrack != null) {
            TrackCameraScreen(
                trackId = cameraTrack.id,
                onPhotoCaptured = { path ->
                    mapViewModel.addTrackMedia(com.peaks.tracker.data.model.TrackMediaType.PHOTO, path)
                },
                onVideoCaptured = { path ->
                    mapViewModel.addTrackMedia(com.peaks.tracker.data.model.TrackMediaType.VIDEO, path)
                },
                onClose = { showCamera = false }
            )
        }

        
        // New navigation overlays: view-mode, nav-profile, route-to-here, speed/altitude gauges
        MapNavOverlays(
            mapViewModel = mapViewModel,
            gps = gps,
            uiState = uiState,
            baseIndex = baseIndex,
            offlineAvailable = offlinePacks.isNotEmpty(),
            onSwitchBasemap = { idx ->
                baseTouched = true
                baseIndex = idx
                switchBasemap(mapRef, idx)
            },
            onRouteToHere = { lat, lon -> scope.launch { mapViewModel.navigateTo(lat, lon) } },
            onCloseTap = { mapViewModel.clearTappedPoint() }
        )
    }

    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            sheetState = sheetState
        ) {
            MenuRow(Icons.Filled.Timeline, "مسیرهای من") {
                onNavigateToTracks()
                showMenu = false
            }
            HorizontalDivider()
            MenuRow(Icons.Filled.Group, "انجمن") {
                onNavigateToCommunity()
                showMenu = false
            }
            HorizontalDivider()
            MenuRow(Icons.Filled.Build, "ابزارها") {
                onNavigateToTools(ToolPage.HUB)
                showMenu = false
            }
            HorizontalDivider()
            MenuRow(Icons.Filled.Download, "نقشههای آفلاین") {
                onNavigateToOfflineMaps()
                showMenu = false
            }
            HorizontalDivider()
            MenuRow(Icons.Filled.Star, "رویدادهای نجومی") {
                onNavigateToSkyEvents()
                showMenu = false
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun MenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Third-person navigation camera. Places the subject (user) in the LOWER third of
 * the screen by aiming the camera target AHEAD of the subject along the heading —
 * so the user icon sits below center while we look down the direction of travel.
 *
 * (Spec text says "offset backwards along the bearing"; that wording would place
 * the subject in the upper third. We honour the explicit requirement — subject in
 * the lower third — by offsetting the camera target forward.)
 */
private fun followCamera(
    map: MapLibreMap,
    lat: Double,
    lon: Double,
    headingDeg: Float
) {
    val bearingRad = Math.toRadians(headingDeg.toDouble())
    val d = 420.0 // metres ahead → lower-third placement
    val earthR = 6371000.0
    val dLat = (d / earthR) * kotlin.math.cos(bearingRad)
    val safeLat = if (abs(lat) > 89.0) 89.0 * kotlin.math.sign(lat) else lat
    val dLon = (d / (earthR * cos(Math.toRadians(safeLat)))) * kotlin.math.sin(bearingRad)
    val targetLat = lat + Math.toDegrees(dLat)
    val targetLon = lon + Math.toDegrees(dLon)
    map.animateCamera(
        CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(LatLng(targetLat, targetLon))
                .zoom(15.5)
                .tilt(62.0)
                .bearing(headingDeg.toDouble())
                .build()
        )
    )
}

/** Effective heading: compass owns it, else GPS course, else 0. */
private fun effectiveHeading(g: MapGpsHudState): Float =
    when {
        g.hasCompassHeading -> g.userBearing
        g.hasGpsCourse -> g.gpsCourseDeg
        else -> 0f
    }

private fun switchBasemap(map: MapLibreMap?, index: Int) {
    val style = map?.getStyle() ?: return
    BASE_LAYER_IDS.forEachIndexed { i, id ->
        style.getLayerAs<RasterLayer>(id)?.setProperties(
            PropertyValue(
                "visibility",
                if (i == index) Property.VISIBLE else Property.NONE
            )
        )
    }
    style.layers
        .filter { it.id.startsWith(OFFLINE_LAYER_PREFIX) }
        .forEach { layer ->
            layer.setProperties(
                PropertyValue(
                    "visibility",
                    if (index == OFFLINE_BASE_INDEX) Property.VISIBLE else Property.NONE
                )
            )
        }
}

/**
 * Add/remove one raster layer per downloaded MBTiles pack, below the
 * hillshade and every overlay. Packs arrive largest-first, so smaller
 * regional packs stack on top; missing tiles are transparent and the pack
 * below (or the background) shows through. MapLibre Native resolves the
 * `mbtiles://` source URL against the local file — no network involved.
 */
private fun ensureOfflineLayers(
    map: MapLibreMap,
    packs: List<OfflinePack>,
    visible: Boolean
) {
    val style = map.getStyle() ?: return
    val wanted = packs.associateBy { OFFLINE_LAYER_PREFIX + it.idSuffix }
    // Drop layers/sources for packs that were deleted.
    style.layers
        .filter { it.id.startsWith(OFFLINE_LAYER_PREFIX) && it.id !in wanted }
        .forEach { layer ->
            style.removeLayer(layer.id)
            style.removeSource(layer.id)
        }
    packs.forEach { pack ->
        val id = OFFLINE_LAYER_PREFIX + pack.idSuffix
        if (style.getLayer(id) == null) {
            style.addSource(RasterSource(id, pack.uri))
            val layer = RasterLayer(id, id)
            layer.minZoom = pack.minZoom.toFloat()
            layer.maxZoom = pack.maxZoom.toFloat()
            layer.setProperties(
                PropertyValue(
                    "visibility",
                    if (visible) Property.VISIBLE else Property.NONE
                )
            )
            if (style.getLayer("hillshade") != null) {
                style.addLayerBelow(layer, "hillshade")
            } else {
                style.addLayer(layer)
            }
        }
    }
    // Visibility for layers that already existed (basemap switch).
    wanted.keys.forEach { id ->
        style.getLayerAs<RasterLayer>(id)?.setProperties(
            PropertyValue(
                "visibility",
                if (visible) Property.VISIBLE else Property.NONE
            )
        )
    }
}

private fun ensurePeaksLayer(map: MapLibreMap, json: String) {
    val style = map.getStyle() ?: return
    if (style.getLayer("peaks-layer") == null) {
        style.addSource(GeoJsonSource("peaks", json))
        val layer = CircleLayer("peaks-layer", "peaks")
        layer.setProperties(
            PropertyValue("circle-radius", 5f),
            PropertyValue("circle-color", "#C62828"),
            PropertyValue("circle-stroke-width", 1.5f),
            PropertyValue("circle-stroke-color", "#FFFFFF")
        )
        style.addLayer(layer)
    } else {
        style.getSourceAs<GeoJsonSource>("peaks")?.setGeoJson(json)
    }
}

private fun ensureTrackLayer(map: MapLibreMap) {
    val style = map.getStyle() ?: return
    if (style.getLayer("track-line-layer") == null) {
        style.addSource(GeoJsonSource("track-line", buildLineGeoJson(null)))
        val layer = LineLayer("track-line-layer", "track-line")
        layer.setProperties(
            PropertyValue("line-color", "#1E88E5"),
            PropertyValue("line-width", 4f),
            PropertyValue("line-cap", "round"),
            PropertyValue("line-join", "round")
        )
        style.addLayer(layer)
    }
}

private fun ensureUserLocLayer(map: MapLibreMap) {
    val style = map.getStyle() ?: return
    if (style.getLayer("user-loc-layer") == null) {
        style.addSource(GeoJsonSource("user-loc", "{\"type\":\"FeatureCollection\",\"features\":[]}"))
        val layer = CircleLayer("user-loc-layer", "user-loc")
        layer.setProperties(
            PropertyValue("circle-radius", 7f),
            PropertyValue("circle-color", "#1E88E5"),
            PropertyValue("circle-stroke-width", 2f),
            PropertyValue("circle-stroke-color", "#FFFFFF")
        )
        style.addLayer(layer)
    }
}

private fun ensureTapPointLayer(map: MapLibreMap) {
    val style = map.getStyle() ?: return
    if (style.getLayer("tap-point-layer") == null) {
        style.addSource(GeoJsonSource("tap-point", "{\"type\":\"FeatureCollection\",\"features\":[]}"))
        val layer = CircleLayer("tap-point-layer", "tap-point")
        layer.setProperties(
            PropertyValue("circle-radius", 8f),
            PropertyValue("circle-color", "#FFB300"),
            PropertyValue("circle-stroke-width", 2f),
            PropertyValue("circle-stroke-color", "#FFFFFF")
        )
        style.addLayer(layer)
    }
}

private fun ensureLineLayer(
    map: MapLibreMap,
    layerId: String,
    sourceId: String,
    color: String,
    width: Float
) {
    val style = map.getStyle() ?: return
    if (style.getLayer(layerId) == null) {
        style.addSource(GeoJsonSource(sourceId, "{\"type\":\"FeatureCollection\",\"features\":[]}"))
        val layer = LineLayer(layerId, sourceId)
        layer.setProperties(
            PropertyValue("line-color", color),
            PropertyValue("line-width", width),
            PropertyValue("line-cap", "round"),
            PropertyValue("line-join", "round")
        )
        style.addLayer(layer)
    }
}

private fun ensureSearchLayer(map: MapLibreMap) {
    val style = map.getStyle() ?: return
    if (style.getLayer("search-marks-layer") == null) {
        style.addSource(GeoJsonSource("search-marks", "{\"type\":\"FeatureCollection\",\"features\":[]}"))
        val layer = CircleLayer("search-marks-layer", "search-marks")
        layer.setProperties(
            PropertyValue("circle-radius", 6f),
            PropertyValue("circle-color", "#FFEE58"),
            PropertyValue("circle-stroke-width", 2f),
            PropertyValue("circle-stroke-color", "#000000")
        )
        style.addLayer(layer)
    }
}

private fun pointFeatureJson(lat: Double, lon: Double): String {
    val fc = JsonObject()
    fc.addProperty("type", "FeatureCollection")
    val f = JsonObject()
    f.addProperty("type", "Feature")
    val g = JsonObject()
    g.addProperty("type", "Point")
    val coords = JsonArray()
    coords.add(lon)
    coords.add(lat)
    g.add("coordinates", coords)
    f.add("geometry", g)
    val features = JsonArray()
    features.add(f)
    fc.add("features", features)
    return fc.toString()
}

private fun buildLineGeoJson(points: List<GeoPoint2>?): String {
    val fc = JsonObject()
    fc.addProperty("type", "FeatureCollection")
    val features = JsonArray()
    if (points != null && points.size >= 2) {
        val f = JsonObject()
        f.addProperty("type", "Feature")
        val g = JsonObject()
        g.addProperty("type", "LineString")
        val coords = JsonArray()
        points.forEach { p ->
            val c = JsonArray()
            c.add(p.lon)
            c.add(p.lat)
            coords.add(c)
        }
        g.add("coordinates", coords)
        f.add("geometry", g)
        features.add(f)
    }
    fc.add("features", features)
    return fc.toString()
}

private fun buildMultiLineGeoJson(lists: List<List<GeoPoint2>>): String {
    val fc = JsonObject()
    fc.addProperty("type", "FeatureCollection")
    val features = JsonArray()
    lists.forEach { pts ->
        if (pts.size < 2) return@forEach
        val f = JsonObject()
        f.addProperty("type", "Feature")
        val g = JsonObject()
        g.addProperty("type", "LineString")
        val coords = JsonArray()
        pts.forEach { p ->
            val c = JsonArray()
            c.add(p.lon)
            c.add(p.lat)
            coords.add(c)
        }
        g.add("coordinates", coords)
        f.add("geometry", g)
        features.add(f)
    }
    fc.add("features", features)
    return fc.toString()
}

private fun buildPeaksGeoJson(peaks: List<Peak>): String {
    val fc = JsonObject()
    fc.addProperty("type", "FeatureCollection")
    val features = JsonArray()
    peaks.take(80).forEach { p ->
        val feature = JsonObject()
        feature.addProperty("type", "Feature")
        val geometry = JsonObject()
        geometry.addProperty("type", "Point")
        val coords = JsonArray()
        coords.add(p.lon)
        coords.add(p.lat)
        geometry.add("coordinates", coords)
        feature.add("geometry", geometry)
        val props = JsonObject()
        props.addProperty("id", p.id.toString())
        props.addProperty("name", p.name ?: "قله")
        p.elevation?.let { props.addProperty("ele", it) }
        feature.add("properties", props)
        features.add(feature)
    }
    fc.add("features", features)
    return fc.toString()
}

private fun buildSearchGeoJson(results: List<SearchResult>): String {
    val fc = JsonObject()
    fc.addProperty("type", "FeatureCollection")
    val features = JsonArray()
    results.take(80).forEach { r ->
        val p = r.peak
        val feature = JsonObject()
        feature.addProperty("type", "Feature")
        val geometry = JsonObject()
        geometry.addProperty("type", "Point")
        val coords = JsonArray()
        coords.add(p.lon)
        coords.add(p.lat)
        geometry.add("coordinates", coords)
        feature.add("geometry", geometry)
        val props = JsonObject()
        props.addProperty("id", p.id.toString())
        props.addProperty("name", p.name ?: "نتیجه")
        p.elevation?.let { props.addProperty("ele", it) }
        feature.add("properties", props)
        features.add(feature)
    }
    fc.add("features", features)
    return fc.toString()
}

private fun currentLocation(context: android.content.Context): Pair<Double, Double>? {
    val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as LocationManager
    if (ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        return null
    }
    return lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        ?.let { it.latitude to it.longitude }
        ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            ?.let { it.latitude to it.longitude }
}

/**
 * One style, four raster basemaps (visibility-toggled, no reload flicker) +
 * DEM hillshade + real terrain mesh + sky. All tiles come from our own proxy
 * (/tile + /dem) because the original CDN hosts are blocked/slow from Iran.
 * `bg` (not `background`) is used because `background` is a reserved layer id.
 */
private val MAP_STYLE_JSON = """
{
  "version": 8,
  "sources": {
    "base-osm": {
      "type": "raster",
      "tiles": [
        "${BuildConfig.PEAKS_API_BASE_URL}tile/OSMFrance/{z}/{x}/{y}"
      ],
      "tileSize": 256,
      "maxzoom": 19,
      "attribution": "© OpenStreetMap contributors"
    },
    "base-topo": {
      "type": "raster",
      "tiles": [
        "${BuildConfig.PEAKS_API_BASE_URL}tile/OpenTopoMap/{z}/{x}/{y}"
      ],
      "tileSize": 256,
      "maxzoom": 17,
      "attribution": "© OpenTopoMap (CC-BY-SA)"
    },
    "base-sat": {
      "type": "raster",
      "tiles": [
        "${BuildConfig.PEAKS_API_BASE_URL}tile/EsriSatellite/{z}/{x}/{y}"
      ],
      "tileSize": 256,
      "maxzoom": 19,
      "attribution": "© Esri — Maxar, Earthstar Geographics"
    },
    "base-dark": {
      "type": "raster",
      "tiles": [
        "${BuildConfig.PEAKS_API_BASE_URL}tile/CartoDark/{z}/{x}/{y}"
      ],
      "tileSize": 256,
      "maxzoom": 20,
      "attribution": "© OpenStreetMap © CARTO"
    },
    "dem": {
      "type": "raster-dem",
      "tiles": ["${BuildConfig.PEAKS_API_BASE_URL}dem/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "maxzoom": 14,
      "encoding": "terrarium",
      "attribution": "© Mapzen terrain"
    }
  },
  "layers": [
    {"id": "bg", "type": "background", "paint": {"background-color": "#dcd6c9"}},
    {"id": "base-osm", "type": "raster", "source": "base-osm", "layout": {"visibility": "none"}},
    {"id": "base-topo", "type": "raster", "source": "base-topo", "layout": {"visibility": "visible"}},
    {"id": "base-sat", "type": "raster", "source": "base-sat", "layout": {"visibility": "none"}},
    {"id": "base-dark", "type": "raster", "source": "base-dark", "layout": {"visibility": "none"}},
    {"id": "hillshade", "type": "hillshade", "source": "dem",
     "paint": {
       "hillshade-exaggeration": 0.5,
       "hillshade-shadow-color": "#4a3a28",
       "hillshade-highlight-color": "#f7f1e2"
     }}
  ],
  "terrain": {"source": "dem", "exaggeration": 1.4},
  "sky": {
    "sky-color": "#7db2e8",
    "sky-horizon-blend": 0.35,
    "horizon-color": "#dcebe8",
    "fog-color": "#dcebe8",
    "fog-ground-blend": 0.5
  }
}
"""
