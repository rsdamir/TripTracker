package com.peaks.tracker.ui.tools
import com.peaks.tracker.ui.i18n.AppStrings
import com.peaks.tracker.R
import androidx.compose.ui.res.stringResource

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peaks.tracker.BuildConfig
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.map.MapStyleHelper
import com.peaks.tracker.data.map.MapTileSources
import com.peaks.tracker.data.map.DownloadState
import com.peaks.tracker.data.map.CountryMapPack
import com.peaks.tracker.data.map.DownloadedRegion
import com.peaks.tracker.data.map.OfflineMapManager
import com.peaks.tracker.data.map.ManagedMapEntry
import com.peaks.tracker.data.map.ManagedKind
import com.peaks.tracker.data.map.RegionPreset
import com.peaks.tracker.data.map.RegionPresets
import com.peaks.tracker.data.map.ResumableTileDownloader
import com.peaks.tracker.data.map.formatBytesFa
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val TAG = "OfflineMapsPage"

/**
 * Offline maps: per-country MBTiles packs, area tile cache, and storage management.
 */
@Composable
fun OfflineMapsPage(
    modifier: Modifier = Modifier,
    userLat: Double = 35.6892,
    userLon: Double = 51.3890
) {
    val context = LocalContext.current

    // Never crash the composition if DI/application cast fails.
    val app = remember(context) {
        try {
            PeaksApplication.from(context)
        } catch (e: Exception) {
            Log.e(TAG, "PeaksApplication.from failed", e)
            null
        }
    }
    if (app == null) {
        ErrorBox(modifier, AppStrings.get(R.string.t_58d77f5e0e66))
        return
    }

    val container = app.container
    val offlineManager = remember { container.offlineMapManager }
    val prefs = remember { container.prefs }

    val downloadState by offlineManager.state.collectAsStateWithLifecycle()
    val regions by offlineManager.regions.collectAsStateWithLifecycle()

    var downloadingCountryId by remember { mutableStateOf<String?>(null) }
    var lastMessage by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var terrain3d by remember { mutableStateOf(prefs.terrain3dEnabled) }
    var preferMbtiles by remember { mutableStateOf(prefs.preferOfflineMbtiles) }
    var mapStyleName by remember { mutableStateOf(prefs.mapStyleName) }

    // Android 13+: notification permission so background FGS progress is visible.
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* best-effort */ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Catalog is pure data — never touch disk here.
    val countryPacks = remember { offlineManager.listCountryPacks() }

    // Keep downloadingCountryId in sync with manager state.
    // CRITICAL: clear on Done/Failed/Idle — otherwise after Done→Idle the row and the
    // "Starting download…" panel stay stuck until the user leaves and re-enters the page.
    LaunchedEffect(downloadState) {
        when (val ds = downloadState) {
            is DownloadState.Progress ->
                if (ds.countryId != null) downloadingCountryId = ds.countryId
            is DownloadState.Paused ->
                if (ds.countryId != null) downloadingCountryId = ds.countryId
            is DownloadState.Starting -> Unit
            is DownloadState.Done -> {
                // Leave id set briefly so Done panel can show the name, then clear.
                // Actual clear happens below after reset; also clear if already installed.
                if (ds.countryId != null) downloadingCountryId = ds.countryId
            }
            is DownloadState.Failed -> {
                // Keep id so Resume knows which pack; panel shows Failed.
            }
            is DownloadState.Idle -> {
                downloadingCountryId = null
            }
        }
    }

    // Heavy disk walks off the main thread so opening this page cannot ANR/crash.
    var managedMaps by remember { mutableStateOf<List<ManagedMapEntry>>(emptyList()) }
    var totalSizeBytes by remember { mutableStateOf(0L) }
    var storageLoading by remember { mutableStateOf(true) }

    fun bump() {
        refreshTick++
    }

    LaunchedEffect(refreshTick, downloadState, regions) {
        storageLoading = true
        val result = withContext(Dispatchers.IO) {
            try {
                val maps = offlineManager.listManagedMaps()
                val size = offlineManager.getMbtilesSizeBytes() + offlineManager.getTileCacheSizeBytes()
                maps to size
            } catch (e: Exception) {
                Log.e(TAG, "listManagedMaps failed", e)
                emptyList<ManagedMapEntry>() to 0L
            }
        }
        managedMaps = result.first
        totalSizeBytes = result.second
        storageLoading = false
    }

    LaunchedEffect(downloadState) {
        when (val ds = downloadState) {
            is DownloadState.Done -> {
                // Refresh installed list immediately so the row flips to "Installed"
                // without requiring leave/re-enter.
                refreshTick++
                // Install auto-enables offline basemap in OfflineMapManager — mirror UI toggle.
                preferMbtiles = prefs.preferOfflineMbtiles
                lastMessage = ds.message.ifBlank {
                    AppStrings.get(R.string.t_6444492e094c)
                } + if (offlineManager.isOfflineRenderableInstalled) {
                    " · offline map ready"
                } else {
                    ""
                }
                // Apply offline basemap to live MapView if present.
                try {
                    container.mapViewRef?.get()?.let { mv ->
                        MapStyleHelper.applyMapStyle(
                            context = context,
                            mapView = mv,
                            preferOfflineMbtiles = prefs.preferOfflineMbtiles &&
                                offlineManager.isOfflineRenderableInstalled,
                            mbtilesFile = offlineManager.mbtilesFile,
                            styleName = mapStyleName,
                            mapFiles = offlineManager.mapsforgeMapFiles
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "apply offline after install failed", e)
                }
                delay(4_000)
                downloadingCountryId = null
                offlineManager.reset()
                refreshTick++
            }
            is DownloadState.Failed -> {
                // Keep Failed visible longer so user can tap resume; don't wipe pending job.
                delay(20_000)
                if (offlineManager.hasResumableJob()) {
                    // leave as-is or show paused
                } else {
                    downloadingCountryId = null
                    offlineManager.reset()
                }
            }
            else -> Unit
        }
    }

    val isDownloadingNow = downloadState is DownloadState.Starting ||
        downloadState is DownloadState.Progress

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) })
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        HeaderCard()

        // Prominent progress panel — always first so user sees % without scrolling.
        DownloadProgressPanel(
            downloadState = downloadState,
            downloadingCountryId = downloadingCountryId,
            countryPacks = countryPacks,
            onPause = {
                offlineManager.pauseDownload()
                lastMessage = AppStrings.get(R.string.t_714ba5c6a6a2)
            },
            onResume = {
                downloadingCountryId = offlineManager.resumableCountryId
                lastMessage = AppStrings.get(R.string.t_a0b307072d1e)
                offlineManager.resumeDownload(downloadingCountryId!!)
                bump()
                lastMessage = AppStrings.get(R.string.t_a0b307072d1e)
            },
            onCancel = {
                offlineManager.cancel()
                downloadingCountryId = null
                bump()
                lastMessage = AppStrings.get(R.string.t_1f5f5046a28f)
            }
        )

        CountryPacksCard(
            packs = countryPacks,
            offlineManager = offlineManager,
            downloadState = downloadState,
            downloadingCountryId = downloadingCountryId,
            refreshTick = refreshTick,
            onDownload = { pack ->
                if (!pack.available) {
                    lastMessage = AppStrings.get(R.string.fmt_map_coming_soon, pack.nameFa)
                    return@CountryPacksCard
                }
                if (isDownloadingNow) {
                    lastMessage = AppStrings.get(R.string.t_412e3edc6201)
                    return@CountryPacksCard
                }
                downloadingCountryId = pack.id
                lastMessage =
                    AppStrings.get(R.string.fmt_download_started, pack.nameFa, pack.sizeHintFa()) +
                        AppStrings.get(R.string.t_2309c1b6624f) +
                        AppStrings.get(R.string.t_16e0be18d925)
                try {
                    offlineManager.downloadCountry(
                        pack = pack
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "downloadCountry failed", e)
                    downloadingCountryId = null
                    lastMessage = AppStrings.get(R.string.fmt_download_start_error, e.message ?: "")
                }
            },
            onDelete = { pack ->
                try {
                    offlineManager.removeCountry(pack.id)
                    bump()
                    lastMessage = AppStrings.get(R.string.fmt_map_deleted, pack.nameFa)
                } catch (e: Exception) {
                    Log.e(TAG, "removeCountry failed", e)
                    lastMessage = AppStrings.get(R.string.fmt_delete_error, e.message ?: "")
                }
            }
        )

        lastMessage?.let { msg ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(msg, modifier = Modifier.padding(16.dp), fontWeight = FontWeight.Medium)
            }
        }

        MapStylePickerCard(
            selectedName = mapStyleName,
            onSelect = { name ->
                mapStyleName = name
                try {
                    prefs.mapStyleName = name
                    container.mapViewRef?.get()?.let { mv ->
                        MapStyleHelper.applyMapStyle(
                            context = context,
                            mapView = mv,
                            preferOfflineMbtiles = preferMbtiles &&
                                offlineManager.isOfflineRenderableInstalled,
                            mbtilesFile = offlineManager.mbtilesFile,
                            styleName = name,
                            mapFiles = offlineManager.mapsforgeMapFiles
                        )
                    }
                    lastMessage = "Map style: ${MapTileSources.displayLabelFa(MapTileSources.byName(name))}"
                } catch (e: Exception) {
                    Log.e(TAG, "map style change failed", e)
                    lastMessage = AppStrings.get(R.string.t_37d902b663c4)
                }
            }
        )

        ToggleCard(
            title = AppStrings.get(R.string.t_8e2fb30522e3),
            subtitle = AppStrings.get(R.string.t_26ca98242a6b),
            checked = terrain3d,
            onCheckedChange = {
                terrain3d = it
                try {
                    prefs.terrain3dEnabled = it
                    container.mapViewRef?.get()?.let { mv ->
                        MapStyleHelper.applyTerrain3d(mv, it)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "terrain3d toggle failed", e)
                }
                lastMessage = if (it) AppStrings.get(R.string.t_d674d64cfde0) else AppStrings.get(R.string.t_0d92c619b941)
            }
        )

        ToggleCard(
            title = AppStrings.get(R.string.t_8ae5c90f8ba4),
            subtitle = AppStrings.get(R.string.t_4ed2dcf96bed),
            checked = preferMbtiles,
            onCheckedChange = {
                preferMbtiles = it
                try {
                    prefs.preferOfflineMbtiles = it
                    // Offline basemap: .mbtiles (raster) or OpenAndroMaps .map (Mapsforge).
                    // When OFF, topo/street/satellite styles work normally online.
                    container.mapViewRef?.get()?.let { mv ->
                        MapStyleHelper.applyMapStyle(
                            context = context,
                            mapView = mv,
                            preferOfflineMbtiles = it &&
                                offlineManager.isOfflineRenderableInstalled,
                            mbtilesFile = offlineManager.mbtilesFile,
                            styleName = mapStyleName,
                            mapFiles = offlineManager.mapsforgeMapFiles
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "preferMbtiles failed", e)
                }
                lastMessage = if (it) {
                    when {
                        // MapLibre renders MBTiles packs as the offline basemap.
                        offlineManager.isMbtilesInstalled ->
                            AppStrings.get(R.string.t_9a53286fb8f6)
                        offlineManager.isMapsforgeInstalled ->
                            "Mapsforge .map packs cannot render on the MapLibre map yet — " +
                                "download a region tile pack for offline use"
                        else ->
                            "No offline pack installed yet — download a region tile pack first"
                    }
                } else {
                    AppStrings.get(R.string.t_9e1e5ae25a8f)
                }
            }
        )

        ManagedMapsCard(
            managedMaps = managedMaps,
            totalSizeBytes = totalSizeBytes,
            loading = storageLoading,
            onDelete = { entry ->
                try {
                    offlineManager.deleteManaged(entry)
                    bump()
                    lastMessage = AppStrings.get(R.string.fmt_item_deleted, entry.title)
                } catch (e: Exception) {
                    Log.e(TAG, "deleteManaged failed", e)
                    lastMessage = AppStrings.get(R.string.t_cb7622491d49)
                }
            },
            onClearAll = {
                try {
                    offlineManager.clearTileCache()
                    offlineManager.removeMbtiles()
                    bump()
                    lastMessage = AppStrings.get(R.string.t_8f4c4481b359)
                } catch (e: Exception) {
                    Log.e(TAG, "clear all failed", e)
                    lastMessage = AppStrings.get(R.string.t_1e9680840150)
                }
            }
        )

        TileDownloadCard(
            disabled = isDownloadingNow,
            onDownload = { region, style ->
                downloadingCountryId = region.id
                val est = ResumableTileDownloader.countTiles(region.box, region.zMin, region.zMax) *
                    MapTileSources.avgTileBytes(style)
                lastMessage = AppStrings.get(
                    R.string.fmt_tile_download_started,
                    region.nameFa,
                    MapTileSources.displayLabelFa(style)
                ) + " · " + AppStrings.get(R.string.fmt_tile_estimate, formatBytesFa(est))
                try {
                    offlineManager.startTileDownload(region = region, style = style)
                } catch (e: Exception) {
                    Log.e(TAG, "startTileDownload failed", e)
                    downloadingCountryId = null
                    lastMessage = AppStrings.get(R.string.fmt_download_start_error, e.message ?: "")
                }
            }
        )

        SpecsCard()
    }
}

@Composable
private fun ErrorBox(modifier: Modifier, message: String) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(message, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HeaderCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Filled.CloudDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                AppStrings.get(R.string.t_0af3f3951830),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(Modifier.height(8.dp))
            Text(
                AppStrings.get(R.string.t_cb01bb07180b) +
                    AppStrings.get(R.string.t_59b2adb85dbf) +
                    AppStrings.get(R.string.t_dd04ca9bcc72) +
                    AppStrings.get(R.string.t_1fc3a2bfdec2),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CountryPacksCard(
    packs: List<CountryMapPack>,
    offlineManager: OfflineMapManager,
    downloadState: DownloadState,
    downloadingCountryId: String?,
    refreshTick: Int,
    onDownload: (CountryMapPack) -> Unit,
    onDelete: (CountryMapPack) -> Unit
) {
    val activeCountryId = when (downloadState) {
        is DownloadState.Progress -> downloadState.countryId
        is DownloadState.Starting -> downloadingCountryId
        is DownloadState.Done -> downloadState.countryId
        else -> null
    }
    // refreshTick forces recomposition so isCountryInstalled re-reads disk after Done.
    @Suppress("UNUSED_VARIABLE")
    val tick = refreshTick

    // Hierarchical: region (Iran, Turkey…) → multiple downloadable maps
    val regions = remember(packs) {
        packs.groupBy { it.regionId to it.regionName }
            .toList()
            .sortedBy { (key, _) ->
                when (key.first) {
                    "iran" -> 0
                    "turkey" -> 1
                    "georgia" -> 2
                    "nepal" -> 3
                    "pakistan" -> 4
                    "afghanistan" -> 5
                    "iraq" -> 6
                    "arab" -> 7
                    "alps" -> 8
                    "greece" -> 9
                    "france" -> 10
                    "japan" -> 11
                    "india" -> 12
                    "tibet" -> 13
                    else -> 20
                }
            }
    }
    var expandedRegion by remember { mutableStateOf("iran") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                AppStrings.get(R.string.t_54404d8aea48),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Open a country to browse and manage all maps for that region.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            regions.forEach { (regionKey, regionPacks) ->
                val (regionId, regionName) = regionKey
                val installedCount = regionPacks.count {
                    try {
                        offlineManager.isCountryInstalled(it)
                    } catch (_: Exception) {
                        false
                    }
                }
                val expanded = expandedRegion == regionId
                val flag = regionPacks.firstOrNull()?.flagEmoji ?: "🗺️"

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            expandedRegion = if (expanded) "" else regionId
                        }
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(flag, style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(regionName, fontWeight = FontWeight.Bold)
                                Text(
                                    "${regionPacks.size} maps · $installedCount installed",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                if (expanded) "▲" else "▼",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (expanded) {
                            regionPacks.forEach { pack ->
                                val installed = try {
                                    offlineManager.isCountryInstalled(pack)
                                } catch (_: Exception) {
                                    false
                                }
                                val sizeBytes = try {
                                    offlineManager.getCountrySizeBytes(pack)
                                } catch (_: Exception) {
                                    0L
                                }
                                val isActivePack =
                                    downloadingCountryId == pack.id || activeCountryId == pack.id
                                val isDone = downloadState is DownloadState.Done &&
                                    (downloadState.countryId == pack.id || downloadingCountryId == pack.id)
                                // After Done, show installed — never keep the spinner row.
                                val isDownloading = isActivePack &&
                                    !isDone &&
                                    downloadState !is DownloadState.Idle &&
                                    downloadState !is DownloadState.Failed
                                val rowProgress =
                                    if (isDownloading && downloadState is DownloadState.Progress) {
                                        downloadState
                                    } else {
                                        null
                                    }
                                CountryMapPackRow(
                                    pack = pack,
                                    installed = installed || isDone,
                                    sizeBytes = sizeBytes,
                                    isDownloading = isDownloading,
                                    progress = rowProgress,
                                    onDownload = { onDownload(pack) },
                                    onDelete = { onDelete(pack) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryMapPackRow(
    pack: CountryMapPack,
    installed: Boolean,
    sizeBytes: Long,
    isDownloading: Boolean,
    progress: DownloadState.Progress?,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when {
                isDownloading -> Color(0xFF00897B).copy(alpha = 0.12f)
                installed -> Color(0xFF2E7D32).copy(alpha = 0.10f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    pack.flagEmoji,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(end = 10.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(pack.nameFa, fontWeight = FontWeight.Bold)
                    Text(
                        pack.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        when {
                            isDownloading && progress != null ->
                                AppStrings.get(R.string.fmt_download_progress, progress.percent, formatBytesFa(progress.downloadedBytes), formatBytesFa(progress.totalBytes))
                            isDownloading -> AppStrings.get(R.string.t_59102619d5c4)
                            installed && sizeBytes > 0L ->
                                AppStrings.get(R.string.fmt_installed_size, formatBytesFa(sizeBytes))
                            installed -> AppStrings.get(R.string.t_0cc02f5f3f93)
                            !pack.available -> AppStrings.get(R.string.t_f2578713aadf)
                            else -> pack.sizeHintFa()
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            isDownloading -> Color(0xFF00897B)
                            installed -> Color(0xFF2E7D32)
                            !pack.available -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
                when {
                    isDownloading -> {
                        Text(
                            "${progress?.percent ?: 0}%",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00897B),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    installed -> {
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Filled.Delete, contentDescription = AppStrings.get(R.string.t_3b9854e1bb2b), tint = Color(0xFFE53935))
                        }
                    }
                    pack.available -> {
                        FilledTonalButton(onClick = onDownload) {
                            Icon(Icons.Filled.FileDownload, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_24bab7c19d37))
                        }
                    }
                    else -> {
                        Text(
                            AppStrings.get(R.string.t_f2578713aadf),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (isDownloading) {
                Spacer(Modifier.height(10.dp))
                val fraction = ((progress?.percent ?: 0) / 100f).coerceIn(0f, 1f)
                if (progress != null && progress.percent > 0) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                        color = Color(0xFF00897B),
                        trackColor = Color(0xFF00897B).copy(alpha = 0.2f)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                        color = Color(0xFF00897B),
                        trackColor = Color(0xFF00897B).copy(alpha = 0.2f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        AppStrings.get(R.string.fmt_received, formatBytesFa(progress?.downloadedBytes ?: 0L)),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF00897B)
                    )
                    Text(
                        AppStrings.get(R.string.fmt_remaining, formatBytesFa(progress?.remainingBytes ?: pack.estimateSizeBytes())),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Large, always-visible download progress (percent + bar + bytes) with pause/resume/cancel.
 */
@Composable
private fun DownloadProgressPanel(
    downloadState: DownloadState,
    downloadingCountryId: String?,
    countryPacks: List<CountryMapPack>,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onCancel: () -> Unit = {}
) {
    when (val ds = downloadState) {
        is DownloadState.Starting -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF00897B).copy(alpha = 0.15f))
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        AppStrings.get(R.string.t_0a6ed2368dfa),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF00897B),
                        style = MaterialTheme.typography.titleMedium
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        color = Color(0xFF00897B),
                        trackColor = Color(0xFF00897B).copy(alpha = 0.2f)
                    )
                    Text(
                        AppStrings.get(R.string.t_eb82e1cac0f2),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCancel) {
                            Icon(Icons.Filled.Stop, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_f7c41ff9d422))
                        }
                    }
                }
            }
        }
        is DownloadState.Progress -> {
            val name = countryPacks.find { it.id == ds.countryId }?.nameFa
                ?: countryPacks.find { it.id == downloadingCountryId }?.nameFa
                ?: AppStrings.get(R.string.t_39ab91bd579d)
            val fraction = (ds.percent / 100f).coerceIn(0f, 1f)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF00897B).copy(alpha = 0.15f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            AppStrings.get(R.string.t_c2fdcbbef004, name),
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00897B),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "${ds.percent}%",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00897B),
                            style = MaterialTheme.typography.headlineSmall
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp),
                        color = Color(0xFF00897B),
                        trackColor = Color(0xFF00897B).copy(alpha = 0.2f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            AppStrings.get(R.string.fmt_received_nl, formatBytesFa(ds.downloadedBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF00897B),
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            AppStrings.get(R.string.fmt_approx_total_nl, formatBytesFa(ds.totalBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            AppStrings.get(R.string.fmt_remaining_nl, formatBytesFa(ds.remainingBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End
                        )
                    }
                    if (ds.label.isNotBlank()) {
                        Text(
                            ds.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        AppStrings.get(R.string.t_a6807415bab0),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF2E7D32),
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(onClick = onPause, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Pause, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_6836d22455ee))
                        }
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Stop, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_f7c41ff9d422))
                        }
                    }
                }
            }
        }
        is DownloadState.Paused -> {
            val name = countryPacks.find { it.id == ds.countryId }?.nameFa
                ?: countryPacks.find { it.id == downloadingCountryId }?.nameFa
                ?: AppStrings.get(R.string.t_39ab91bd579d)
            val fraction = (ds.percent / 100f).coerceIn(0f, 1f)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF9A825).copy(alpha = 0.15f))
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        AppStrings.get(R.string.fmt_paused_name, name, ds.percent),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF57F17),
                        style = MaterialTheme.typography.titleMedium
                    )
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        color = Color(0xFFF9A825),
                        trackColor = Color(0xFFF9A825).copy(alpha = 0.2f)
                    )
                    Text(
                        ds.label.ifBlank {
                            AppStrings.get(R.string.t_5c37605049c7)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        AppStrings.get(R.string.fmt_saved_bytes, formatBytesFa(ds.downloadedBytes), formatBytesFa(ds.totalBytes)),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = onResume, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_2b189dfe295e))
                        }
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Stop, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_f7c41ff9d422))
                        }
                    }
                }
            }
        }
        is DownloadState.Done -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2E7D32).copy(alpha = 0.15f))
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        AppStrings.get(R.string.t_6444492e094c),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF2E7D32),
                        style = MaterialTheme.typography.titleMedium
                    )
                    LinearProgressIndicator(
                        progress = { 1f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        color = Color(0xFF2E7D32),
                        trackColor = Color(0xFF2E7D32).copy(alpha = 0.2f)
                    )
                    Text(
                        ds.message.ifBlank { AppStrings.get(R.string.t_346c2a1fc900) },
                        color = Color(0xFF2E7D32)
                    )
                    if (ds.totalBytes > 0) {
                        Text(
                            AppStrings.get(R.string.fmt_stored_size, formatBytesFa(ds.totalBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        is DownloadState.Failed -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE53935).copy(alpha = 0.12f))
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        AppStrings.get(R.string.t_b57ea359e9d6),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE53935),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(AppStrings.get(R.string.fmt_error, ds.reason), color = Color(0xFFE53935))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = onResume, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.get(R.string.t_0e240f1290dd))
                        }
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Text(AppStrings.get(R.string.t_f7c41ff9d422))
                        }
                    }
                }
            }
        }
        else -> {
            // Only show a transient "starting" shell for Starting-adjacent states.
            // Idle + leftover downloadingCountryId used to spin forever after Done→reset.
            if (downloadingCountryId != null && downloadState is DownloadState.Starting) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF00897B).copy(alpha = 0.12f))
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            AppStrings.get(R.string.t_e795800f2473),
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00897B)
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp),
                            color = Color(0xFF00897B)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun ManagedMapsCard(
    managedMaps: List<ManagedMapEntry>,
    totalSizeBytes: Long,
    loading: Boolean,
    onDelete: (ManagedMapEntry) -> Unit,
    onClearAll: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                AppStrings.get(R.string.t_066ddcb52fa7),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    AppStrings.get(R.string.t_e550891a2780),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    AppStrings.get(R.string.fmt_total_size, formatBytesFa(totalSizeBytes)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (!loading && managedMaps.isEmpty()) {
                Text(
                    AppStrings.get(R.string.t_12ee933402a5),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                managedMaps.forEach { entry: ManagedMapEntry ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                when (entry.kind) {
                                    "COUNTRY" -> Icons.Filled.Map
                                    "TILE_CACHE" -> Icons.Filled.Storage
                                    else -> Icons.Filled.Place
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, fontWeight = FontWeight.SemiBold)
                                Text(
                                    entry.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    formatBytesFa(entry.sizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = { onDelete(entry) }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = AppStrings.get(R.string.t_3b9854e1bb2b),
                                    tint = Color(0xFFE53935)
                                )
                            }
                        }
                    }
                }
                if (managedMaps.isNotEmpty()) {
                    OutlinedButton(onClick = onClearAll, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.DeleteSweep, null, tint = Color(0xFFE53935))
                        Spacer(Modifier.width(6.dp))
                        Text(AppStrings.get(R.string.t_3ec912bf99bd))
                    }
                }
            }
        }
    }
}

@Composable
private fun TileDownloadCard(
    disabled: Boolean,
    onDownload: (RegionPreset, OnlineTileSourceBase) -> Unit
) {
    var styleName by remember { mutableStateOf(MapTileSources.OPEN_TOPO_MAP.name()) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Terrain, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    AppStrings.get(R.string.dl_tiles_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                AppStrings.get(R.string.dl_tiles_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Style chips (topo / satellite / streets / …)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MapTileSources.SELECTABLE_STYLES.forEach { source ->
                    FilterChip(
                        selected = styleName == source.name(),
                        onClick = { styleName = source.name() },
                        label = { Text(MapTileSources.displayLabelFa(source)) }
                    )
                }
            }
            val style = MapTileSources.byName(styleName)
            RegionPresets.ALL.forEach { region ->
                val est = ResumableTileDownloader.countTiles(region.box, region.zMin, region.zMax) *
                    MapTileSources.avgTileBytes(style)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !disabled) { onDownload(region, style) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(region.nameFa, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text(
                        AppStrings.get(R.string.fmt_tile_estimate, formatBytesFa(est)) +
                            " · z${region.zMin}–${region.zMax}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = { onDownload(region, style) },
                        enabled = !disabled
                    ) {
                        Icon(
                            Icons.Filled.CloudDownload,
                            contentDescription = AppStrings.get(
                                R.string.fmt_tile_download_started,
                                region.nameFa,
                                MapTileSources.displayLabelFa(style)
                            ),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MapStylePickerCard(
    selectedName: String,
    onSelect: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Layers, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    AppStrings.get(R.string.t_6fc03fbf9bad),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                AppStrings.get(R.string.t_b0ed358bc578),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            MapTileSources.SELECTABLE_STYLES.forEach { source ->
                val name = source.name()
                val selected = name == selectedName
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(name) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (name) {
                                MapTileSources.OPEN_TOPO_MAP.name(),
                                MapTileSources.ESRI_WORLD_TOPO.name() -> Icons.Filled.Terrain
                                MapTileSources.ESRI_SATELLITE.name() -> Icons.Filled.Public
                                MapTileSources.CARTO_DARK.name() -> Icons.Filled.DarkMode
                                else -> Icons.Filled.Map
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                MapTileSources.displayLabelFa(source),
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                MapTileSources.displaySubtitleFa(source),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (selected) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecsCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(AppStrings.get(R.string.t_5615a8ac034e), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            SpecRow(AppStrings.get(R.string.t_ab87c08d1e80), AppStrings.get(R.string.t_5aef613ae672))
            SpecRow(AppStrings.get(R.string.t_e0aa8687c055), AppStrings.get(R.string.t_db3a253ba831))
            SpecRow(AppStrings.get(R.string.t_7717f8afe795), AppStrings.get(R.string.t_bf9d2feb84fb))
            SpecRow(AppStrings.get(R.string.t_24bab7c19d37), AppStrings.get(R.string.t_cd65be66ac05))
            SpecRow(AppStrings.get(R.string.t_980be2a8d8cf), AppStrings.get(R.string.t_2f3ef00b8ad5))
            SpecRow(AppStrings.get(R.string.t_24f4ed36d290), "PeaksTracker ${BuildConfig.VERSION_NAME}")
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}
