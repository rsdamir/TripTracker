package com.peaks.tracker.data.map

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.peaks.tracker.data.network.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.MapTileIndex
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream

/** Format bytes for UI display. */
fun formatBytesFa(bytes: Long): String {
    return when {
        bytes < 1024 -> "${bytes} B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }
}

enum class ManagedKind {
    COUNTRY,
    TILE_CACHE
}

data class ManagedMapEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val sizeBytes: Long,
    val kind: String,
    val countryId: String? = null,
    val region: DownloadedRegion? = null,
    val pack: CountryMapPack? = null
)

/**
 * Offline map manager — simple HTTP file downloads with Range resume.
 *
 * Packs are large ZIP/MBTiles from normal CDN/FTP servers (OpenAndroMaps etc.).
 * No tile-crawler; just GET + Range: bytes=offset- + partial file on disk.
 */
class OfflineMapManager(
    private val context: Context,
    private val network: NetworkMonitor,
    private val scope: CoroutineScope
) {
    private val TAG = "OfflineMapManager"
    private val stateFlow = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = stateFlow.asStateFlow()

    private val regionsFlow = MutableStateFlow<List<DownloadedRegion>>(emptyList())
    val regions: StateFlow<List<DownloadedRegion>> = regionsFlow.asStateFlow()

    private val currentJob = AtomicReference<Job?>(null)
    private var activeCountryId: String? = null
    private var activeLabel: String = ""
    private var lastProgress: DownloadState.Progress? = null
    private var resumablePackId: String? = null

    private val countryPacksDir = File(context.filesDir, "offline_packs").apply { mkdirs() }
    private val tileCacheDir = File(context.filesDir, "tile_cache").apply { mkdirs() }
    private val partialDir = File(context.filesDir, "offline_partial").apply { mkdirs() }

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // no global call timeout for multi-GB
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    init {
        refreshRegions()
    }

    fun refreshRegions() {
        scope.launch(Dispatchers.IO) {
            try {
                val list = mutableListOf<DownloadedRegion>()
                countryPacksDir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val ext = file.extension.lowercase()
                    if (ext !in setOf("mbtiles", "map", "zip")) return@forEach
                    if (file.length() < 1024 * 100) return@forEach
                    val pack = CountryMapPack.fromFile(context, file)
                        ?: CountryMapPack.ALL_PACKS.firstOrNull {
                            it.id == file.nameWithoutExtension ||
                                it.fileName.removeSuffix(".zip")
                                    .equals(file.nameWithoutExtension, true)
                        }
                    val id = pack?.id ?: file.nameWithoutExtension
                    list.add(
                        DownloadedRegion(
                            id = "pack_$id",
                            name = pack?.nameFa ?: file.name,
                            lat = ((pack?.north ?: 0.0) + (pack?.south ?: 0.0)) / 2,
                            lon = ((pack?.east ?: 0.0) + (pack?.west ?: 0.0)) / 2,
                            radiusMeters = 0.0,
                            zoomMin = pack?.zoomMin ?: 0,
                            zoomMax = pack?.zoomMax ?: 17,
                            tileCount = 0,
                            sizeBytes = file.length(),
                            kind = "COUNTRY_PACK",
                            countryId = id
                        )
                    )
                }
                regionsFlow.value = list
            } catch (e: Exception) {
                Log.e(TAG, "refreshRegions failed", e)
            }
        }
    }

    fun listCountryPacks(): List<CountryMapPack> = CountryMapPack.ALL_PACKS

    fun startCountryPackDownload(pack: CountryMapPack) {
        if (currentJob.get()?.isActive == true) {
            stateFlow.value = DownloadState.Failed("Another download in progress", pack.id)
            return
        }
        if (pack.remoteUrl.isBlank()) {
            stateFlow.value = DownloadState.Failed("No download URL for this pack", pack.id)
            return
        }
        val partial = partialFileFor(pack)
        val resumeOffset = if (partial.exists()) partial.length() else 0L
        downloadHttpFile(
            url = pack.remoteUrl,
            partialFile = partial,
            finalFile = File(countryPacksDir, pack.fileName),
            resumeOffset = resumeOffset,
            expectedTotal = pack.declaredSizeBytes,
            countryId = pack.id,
            label = pack.nameFa,
            unpackZip = pack.fileName.endsWith(".zip", ignoreCase = true)
        )
    }

    fun startRegionDownload(bounds: BoundingBox, zoomMin: Int, zoomMax: Int, label: String) {
        // Area download: kept as a stub — use startTileDownload(region, style) instead.
        stateFlow.value = DownloadState.Failed(
            "Use a country pack below for offline maps (resumable HTTP download)."
        )
    }

    // ── Style-based tile downloads (raster → MBTiles) ────────────────────────────

    private data class TileTask(
        val region: RegionPreset,
        val styleName: String,
        val zMin: Int,
        val zMax: Int
    )

    private var lastTileTask: TileTask? = null

    /**
     * Download a [region] as raster tiles in [style], then export them into an
     * MBTiles file so the existing offline-basemap toggle can render it.
     * Tiles are crawled into the shared osmdroid cache (SqlTileWriter cache.db)
     * and resume across restarts by skipping existing keys.
     */
    fun startTileDownload(region: RegionPreset, style: OnlineTileSourceBase) {
        lastTileTask = TileTask(region, style.name(), region.zMin, region.zMax)
        launchTileTask(lastTileTask!!)
    }

    private fun launchTileTask(task: TileTask) {
        if (currentJob.get()?.isActive == true) {
            stateFlow.value = DownloadState.Failed("Another download in progress", task.region.id)
            return
        }
        val region = task.region
        val style = MapTileSources.byName(task.styleName)
        val label = "${region.nameFa} · ${MapTileSources.displayLabel(style)}"
        activeCountryId = region.id
        activeLabel = label
        lastProgress = null
        resumablePackId = null
        stateFlow.value = DownloadState.Starting
        OfflineMapDownloadService.start(context.applicationContext)

        val job = scope.launch(Dispatchers.IO) {
            try {
                if (!network.isOnline) {
                    stateFlow.value = DownloadState.Failed("No internet connection", region.id)
                    return@launch
                }
                val sources = buildList {
                    add(style)
                    // Prioritise topo/outdoor styles as first fallback, so if the
                    // primary tile server (OpenTopoMap etc.) is blocked the user
                    // still gets a terrain-style map instead of plain streets.
                    val topoFall = listOfNotNull(
                        MapTileSources.ESRI_WORLD_TOPO.takeIf { it.name() != style.name() },
                        MapTileSources.ESRI_TERRAIN.takeIf { it.name() != style.name() },
                        MapTileSources.CYCLOSM.takeIf { it.name() != style.name() },
                    )
                    addAll(topoFall)
                    addAll(MapTileSources.DOWNLOAD_CANDIDATES.filter {
                        it.name() != style.name() &&
                            topoFall.none { fb -> fb.name() == it.name() }
                    })
                }
                val total = ResumableTileDownloader.countTiles(region.box, task.zMin, task.zMax)
                val avgBytes = MapTileSources.avgTileBytes(style)

                val result = ResumableTileDownloader().downloadArea(
                    box = region.box,
                    zoomMin = task.zMin,
                    zoomMax = task.zMax,
                    sources = sources,
                    onProgress = { p ->
                        val progress = DownloadState.Progress(
                            percent = p.percent,
                            downloadedBytes = p.bytesDownloaded,
                            totalBytes = (total * avgBytes).coerceAtLeast(1L),
                            remainingBytes = ((total - p.done) * avgBytes).coerceAtLeast(0L),
                            label = "$label · z${p.currentZoom}",
                            countryId = region.id
                        )
                        lastProgress = progress
                        stateFlow.value = progress
                    }
                )

                when (result) {
                    is ResumableTileDownloader.Result.Success -> {
                        val dest = tileMbtilesFileFor(task)
                        val ok = exportCacheToMbtiles(style, region.box, task.zMin, task.zMax, dest)
                        if (!ok) {
                            stateFlow.value = DownloadState.Failed("Tile export failed", region.id)
                            return@launch
                        }
                        try {
                            val prefs = com.peaks.tracker.data.util.PrefsManager(context)
                            prefs.preferOfflineMbtiles = true
                        } catch (e: Exception) {
                            Log.w(TAG, "auto prefer offline failed", e)
                        }
                        stateFlow.value = DownloadState.Done(
                            tiles = result.downloaded,
                            message = "Installed ${region.nameFa} · ${MapTileSources.displayLabel(style)} · ${formatBytesFa(dest.length())}",
                            totalBytes = dest.length(),
                            countryId = region.id
                        )
                        refreshRegions()
                    }
                    is ResumableTileDownloader.Result.Cancelled -> {
                        stateFlow.value = DownloadState.Paused(
                            percent = lastProgress?.percent ?: 0,
                            downloadedBytes = lastProgress?.downloadedBytes ?: 0L,
                            totalBytes = lastProgress?.totalBytes ?: 0L,
                            label = label,
                            countryId = region.id
                        )
                    }
                    is ResumableTileDownloader.Result.Failed -> {
                        stateFlow.value = DownloadState.Failed(
                            result.reason.ifBlank { "Tile download failed" },
                            region.id
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "tile download failed", e)
                if (isActive) {
                    stateFlow.value = DownloadState.Failed(e.message ?: "Tile download error", region.id)
                }
            } finally {
                currentJob.set(null)
                try {
                    OfflineMapDownloadService.stop(context.applicationContext)
                } catch (_: Exception) {
                }
            }
        }
        currentJob.set(job)
    }

    /** Destination MBTiles file for a tile task: offline_packs/<region>-<StyleName>.mbtiles */
    private fun tileMbtilesFileFor(task: TileTask): File =
        File(countryPacksDir, "${task.region.id}-${task.styleName}.mbtiles")

    /**
     * Export tiles crawled into the osmdroid SqlTileWriter cache (cache.db) into a
     * standard MBTiles archive readable by osmdroid's OfflineTileProvider.
     * MBTiles rows are TMS-flipped (row = 2^z - 1 - y).
     */
    private fun exportCacheToMbtiles(
        style: OnlineTileSourceBase,
        box: BoundingBox,
        zMin: Int,
        zMax: Int,
        dest: File
    ): Boolean {
        val cacheDir = Configuration.getInstance().osmdroidTileCache ?: return false
        val cacheDb = File(cacheDir, "cache.db")
        if (!cacheDb.exists()) return false
        var src: SQLiteDatabase? = null
        var dst: SQLiteDatabase? = null
        return try {
            src = SQLiteDatabase.openDatabase(cacheDb.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            dst = SQLiteDatabase.openOrCreateDatabase(dest, null)
            dst.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
            dst.execSQL("CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            dst.execSQL("CREATE INDEX IF NOT EXISTS tile_index ON tiles (zoom_level, tile_column, tile_row)")
            val format = when {
                style.name() == MapTileSources.ESRI_SATELLITE.name() ||
                    style.name() == MapTileSources.ESRI_WORLD_TOPO.name() ||
                    style.name() == MapTileSources.ESRI_TERRAIN.name() -> "jpg"
                else -> "png"
            }
            fun meta(name: String, value: String) {
                dst.execSQL("INSERT OR REPLACE INTO metadata VALUES (?, ?)", arrayOf(name, value))
            }
            meta("name", dest.nameWithoutExtension)
            meta("format", format)
            meta("minzoom", zMin.toString())
            meta("maxzoom", zMax.toString())
            meta("bounds", "${box.lonWest},${box.latSouth},${box.lonEast},${box.latNorth}")

            val sel = "SELECT key, tile FROM tiles WHERE provider = ?"
            src.rawQuery(sel, arrayOf(style.name())).use { c ->
                dst.beginTransaction()
                try {
                    val stmt = dst.compileStatement(
                        "INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?,?,?,?)"
                    )
                    while (c.moveToNext()) {
                        val key = c.getLong(0)
                        val z = MapTileIndex.getZoom(key)
                        if (z < zMin || z > zMax) continue
                        val x = MapTileIndex.getX(key)
                        val y = MapTileIndex.getY(key)
                        val n = 1 shl z
                        if (x !in 0 until n || y !in 0 until n) continue
                        // Keep tiles inside the requested bbox (rect overlap at zoom level)
                        val xMin = ResumableTileDownloader.lonToTileX(box.lonWest, z).coerceIn(0, n - 1)
                        val xMax = ResumableTileDownloader.lonToTileX(box.lonEast, z).coerceIn(0, n - 1)
                        val yMin = ResumableTileDownloader.latToTileY(box.latNorth, z).coerceIn(0, n - 1)
                        val yMax = ResumableTileDownloader.latToTileY(box.latSouth, z).coerceIn(0, n - 1)
                        if (x < kotlin.math.min(xMin, xMax) || x > kotlin.math.max(xMin, xMax)) continue
                        if (y < kotlin.math.min(yMin, yMax) || y > kotlin.math.max(yMin, yMax)) continue
                        val blob = c.getBlob(1) ?: continue
                        if (blob.size < 100) continue
                        stmt.clearBindings()
                        stmt.bindLong(1, z.toLong())
                        stmt.bindLong(2, x.toLong())
                        stmt.bindLong(3, ((n - 1) - y).toLong()) // TMS row flip
                        stmt.bindBlob(4, blob)
                        stmt.executeInsert()
                    }
                    stmt.close()
                    dst.setTransactionSuccessful()
                } finally {
                    dst.endTransaction()
                }
            }
            dest.length() >= CountryMapPack.MIN_VALID_MBTILES_BYTES
        } catch (e: Exception) {
            Log.e(TAG, "exportCacheToMbtiles failed", e)
            false
        } finally {
            try {
                src?.close()
            } catch (_: Exception) {
            }
            try {
                dst?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun partialFileFor(pack: CountryMapPack): File =
        File(partialDir, "${pack.id}.partial")

    private fun downloadHttpFile(
        url: String,
        partialFile: File,
        finalFile: File,
        resumeOffset: Long,
        expectedTotal: Long,
        countryId: String?,
        label: String,
        unpackZip: Boolean
    ) {
        activeCountryId = countryId
        activeLabel = label
        resumablePackId = countryId
        lastProgress = null
        stateFlow.value = DownloadState.Starting
        OfflineMapDownloadService.start(context.applicationContext)

        val job = scope.launch(Dispatchers.IO) {
            try {
                if (!network.isOnline) {
                    stateFlow.value = DownloadState.Failed("No internet connection", countryId)
                    return@launch
                }

                var offset = resumeOffset.coerceAtLeast(0L)
                if (offset > 0 && !partialFile.exists()) offset = 0L

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header(
                        "User-Agent",
                        "TripTracker/${com.peaks.tracker.BuildConfig.VERSION_NAME} (Android; offline map)"
                    )
                    .header("Accept", "*/*")
                    .get()
                if (offset > 0) {
                    reqBuilder.header("Range", "bytes=$offset-")
                    Log.i(TAG, "Resume $label from byte $offset")
                }

                http.newCall(reqBuilder.build()).execute().use { response ->
                    val code = response.code
                    // 200 = full body, 206 = partial content
                    if (code !in listOf(200, 206)) {
                        val msg = "HTTP $code from server"
                        Log.e(TAG, "Download failed: $msg url=$url")
                        stateFlow.value = DownloadState.Failed(msg, countryId)
                        return@launch
                    }

                    // If server ignored Range and sent 200, restart from 0
                    if (offset > 0 && code == 200) {
                        Log.w(TAG, "Server ignored Range — restarting full download")
                        offset = 0L
                        partialFile.delete()
                    }

                    val body = response.body
                    if (body == null) {
                        stateFlow.value = DownloadState.Failed("Empty response body", countryId)
                        return@launch
                    }

                    val contentLength = body.contentLength()
                    val totalBytes = when {
                        contentLength > 0 && code == 206 -> offset + contentLength
                        contentLength > 0 -> contentLength
                        expectedTotal > 0 -> expectedTotal
                        else -> -1L
                    }

                    partialFile.parentFile?.mkdirs()
                    val raf = RandomAccessFile(partialFile, "rw")
                    if (offset > 0) raf.seek(offset) else raf.setLength(0)

                    val buffer = ByteArray(64 * 1024)
                    var downloaded = offset
                    var lastEmit = 0L
                    val input = body.byteStream()

                    while (isActive) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 400 || downloaded == totalBytes) {
                            lastEmit = now
                            val percent = if (totalBytes > 0) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else 0
                            val progress = DownloadState.Progress(
                                percent = percent,
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes.coerceAtLeast(downloaded),
                                remainingBytes = if (totalBytes > 0) {
                                    (totalBytes - downloaded).coerceAtLeast(0)
                                } else 0,
                                label = label,
                                countryId = countryId,
                                resumable = true
                            )
                            lastProgress = progress
                            stateFlow.value = progress
                        }
                    }
                    raf.close()

                    if (!isActive) {
                        // Paused / cancelled — keep partial for resume
                        val lp = lastProgress
                        stateFlow.value = DownloadState.Paused(
                            percent = lp?.percent ?: 0,
                            downloadedBytes = downloaded,
                            totalBytes = totalBytes.coerceAtLeast(downloaded),
                            label = label,
                            countryId = countryId
                        )
                        return@launch
                    }

                    // Complete: move / unpack.
                    // Only treat as incomplete if we still have a live stream expectation
                    // and got significantly less than declared Content-Length. EOF with
                    // expectedTotal from catalog is OK even when slightly under.
                    val knownRemoteTotal = when {
                        contentLength > 0 && code == 206 -> offset + contentLength
                        contentLength > 0 -> contentLength
                        else -> -1L
                    }
                    if (knownRemoteTotal > 0 && downloaded < knownRemoteTotal * 0.98) {
                        stateFlow.value = DownloadState.Paused(
                            percent = ((downloaded * 100L) / knownRemoteTotal).toInt(),
                            downloadedBytes = downloaded,
                            totalBytes = knownRemoteTotal,
                            label = label,
                            countryId = countryId
                        )
                        return@launch
                    }

                    stateFlow.value = DownloadState.Progress(
                        percent = 99,
                        downloadedBytes = downloaded,
                        totalBytes = downloaded,
                        remainingBytes = 0,
                        label = "$label · installing…",
                        countryId = countryId,
                        resumable = false
                    )

                    finalFile.parentFile?.mkdirs()
                    var installedBytes = downloaded
                    if (unpackZip) {
                        val extracted = unpackMapZip(partialFile, countryId) { written, entryName ->
                            // Keep UI alive during multi‑GB unzip (compose collects StateFlow).
                            val msg = if (entryName != null) {
                                "$label · extract $entryName · ${formatBytesFa(written)}"
                            } else {
                                "$label · installing… ${formatBytesFa(written)}"
                            }
                            stateFlow.value = DownloadState.Progress(
                                percent = 99,
                                downloadedBytes = downloaded,
                                totalBytes = downloaded,
                                remainingBytes = 0,
                                label = msg,
                                countryId = countryId,
                                resumable = false
                            )
                        }
                        if (extracted != null && extracted.exists() && extracted.length() > 0L) {
                            installedBytes = extracted.length()
                            Log.i(TAG, "Unpacked offline pack → ${extracted.name} (${formatBytesFa(installedBytes)})")
                        } else {
                            // Keep zip as-is so user still has the download
                            partialFile.copyTo(finalFile, overwrite = true)
                            installedBytes = finalFile.length().takeIf { it > 0 } ?: downloaded
                            Log.w(TAG, "Unpack produced no map file; kept zip ${finalFile.name}")
                        }
                        if (partialFile.exists()) partialFile.delete()
                    } else {
                        if (finalFile.exists()) finalFile.delete()
                        if (!partialFile.renameTo(finalFile)) {
                            partialFile.copyTo(finalFile, overwrite = true)
                            partialFile.delete()
                        }
                        installedBytes = finalFile.length().takeIf { it > 0 } ?: downloaded
                    }

                    // Marker for installed pack
                    if (countryId != null) {
                        File(countryPacksDir, "$countryId.installed")
                            .writeText(
                                "bytes=$installedBytes\nts=${System.currentTimeMillis()}\n" +
                                    "file=${mbtilesFileFor(countryId)?.name ?: finalFile.name}\n"
                            )
                    }

                    // Emit Done BEFORE refreshRegions so UI leaves the 99% "installing"
                    // spinner immediately (refresh can walk large dirs).
                    stateFlow.value = DownloadState.Done(
                        tiles = 0,
                        message = "Installed · ${formatBytesFa(installedBytes)}",
                        totalBytes = installedBytes,
                        countryId = countryId
                    )
                    // Auto-enable offline basemap so the pack is actually used on the map
                    // (user can still turn it off and pick topo/street online styles).
                    try {
                        val prefs = com.peaks.tracker.data.util.PrefsManager(context)
                        // Only MBTiles renders on the MapLibre map; a
                        // mapsforge .map pack must not flip the basemap.
                        if (isMbtilesInstalled) {
                            prefs.preferOfflineMbtiles = true
                            Log.i(TAG, "preferOfflineMbtiles=true after install")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "auto prefer offline failed", e)
                    }
                    refreshRegions()
                }
            } catch (e: Exception) {
                Log.e(TAG, "HTTP download failed", e)
                if (isActive) {
                    val lp = lastProgress
                    // Network drop mid-way → paused so user can resume
                    if (lp != null && lp.downloadedBytes > 0) {
                        stateFlow.value = DownloadState.Paused(
                            percent = lp.percent,
                            downloadedBytes = lp.downloadedBytes,
                            totalBytes = lp.totalBytes,
                            label = label,
                            countryId = countryId
                        )
                    } else {
                        stateFlow.value = DownloadState.Failed(
                            e.message ?: "Download error",
                            countryId
                        )
                    }
                }
            } finally {
                currentJob.set(null)
                try {
                    OfflineMapDownloadService.stop(context.applicationContext)
                } catch (_: Exception) {
                }
            }
        }
        currentJob.set(job)
    }

    /**
     * Unpack OpenAndroMaps ZIP — extracts the largest .map (or .mbtiles) into packs dir.
     * @return extracted file, or null on failure
     */
    private fun unpackMapZip(
        zipFile: File,
        countryId: String?,
        onProgress: (writtenBytes: Long, entryName: String?) -> Unit = { _, _ -> }
    ): File? {
        return try {
            var bestDest: File? = null
            var bestSize = 0L
            var lastProgressAt = 0L

            ZipInputStream(zipFile.inputStream().buffered(256 * 1024)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.substringAfterLast('/')
                        val lower = name.lowercase()
                        if (lower.endsWith(".map") || lower.endsWith(".mbtiles")) {
                            val destName = if (countryId != null) {
                                if (name.endsWith(".mbtiles", true)) "$countryId.mbtiles"
                                else "$countryId.map"
                            } else name
                            // Stage under a unique temp name so concurrent best-so-far is safe
                            val staged = File(countryPacksDir, ".$destName.extracting")
                            if (staged.exists()) staged.delete()
                            var total = 0L
                            FileOutputStream(staged).use { out ->
                                val buf = ByteArray(128 * 1024)
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    total += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastProgressAt >= 500L) {
                                        lastProgressAt = now
                                        onProgress(total, name)
                                    }
                                }
                            }
                            if (total > bestSize) {
                                // Drop previous best dest if we beat it
                                bestDest?.takeIf { it != staged && it.exists() }?.delete()
                                bestSize = total
                                val dest = File(countryPacksDir, destName)
                                if (dest.exists()) dest.delete()
                                if (!staged.renameTo(dest)) {
                                    staged.copyTo(dest, overwrite = true)
                                    staged.delete()
                                }
                                bestDest = dest
                                onProgress(total, name)
                            } else {
                                staged.delete()
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val minOk = CountryMapPack.MIN_VALID_MAP_BYTES / 5
            if (bestDest != null && bestSize >= minOk) bestDest else null
        } catch (e: Exception) {
            Log.e(TAG, "unpackMapZip failed", e)
            null
        }
    }

    /** Resolved installed map file for a country id, if any. */
    private fun mbtilesFileFor(countryId: String): File? {
        listOf(
            File(countryPacksDir, "$countryId.mbtiles"),
            File(countryPacksDir, "$countryId.map")
        ).forEach { f ->
            if (f.exists() && f.length() > 0L) return f
        }
        return countryPacksDir.listFiles()?.firstOrNull { f ->
            f.isFile &&
                f.nameWithoutExtension.equals(countryId, true) &&
                f.extension.lowercase() in setOf("mbtiles", "map", "zip") &&
                f.length() > 0L
        }
    }

    fun pauseCurrent() = pauseDownload()

    fun isCountryInstalled(pack: CountryMapPack): Boolean {
        if (File(countryPacksDir, "${pack.id}.map").let {
                it.exists() && it.length() >= CountryMapPack.MIN_VALID_MAP_BYTES
            }
        ) return true
        if (File(countryPacksDir, "${pack.id}.mbtiles").let {
                it.exists() && it.length() >= CountryMapPack.MIN_VALID_MBTILES_BYTES
            }
        ) return true
        // extracted with original name
        val base = pack.fileName.removeSuffix(".zip")
        if (File(countryPacksDir, "$base.map").exists()) return true
        if (File(countryPacksDir, pack.fileName).exists() &&
            File(countryPacksDir, pack.fileName).length() > 1_000_000
        ) return true
        return File(countryPacksDir, "${pack.id}.installed").exists()
    }

    fun getCountrySizeBytes(pack: CountryMapPack): Long {
        listOf(
            File(countryPacksDir, "${pack.id}.map"),
            File(countryPacksDir, "${pack.id}.mbtiles"),
            File(countryPacksDir, pack.fileName),
            File(countryPacksDir, pack.fileName.removeSuffix(".zip") + ".map")
        ).forEach { f ->
            if (f.exists() && f.length() > 0) return f.length()
        }
        val partial = partialFileFor(pack)
        if (partial.exists()) return partial.length()
        return 0L
    }

    fun clearAll() {
        scope.launch(Dispatchers.IO) {
            countryPacksDir.listFiles()?.forEach { it.deleteRecursively() }
            partialDir.listFiles()?.forEach { it.delete() }
            tileCacheDir.listFiles()?.forEach { it.deleteRecursively() }
            refreshRegions()
        }
    }

    fun listManagedMaps(): List<ManagedMapEntry> {
        val list = mutableListOf<ManagedMapEntry>()
        val seen = mutableSetOf<String>()
        countryPacksDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val pack = CountryMapPack.fromFile(context, file)
            val id = pack?.id ?: file.nameWithoutExtension
            if (!seen.add(id)) return@forEach
            list.add(
                ManagedMapEntry(
                    id = "pack_$id",
                    title = pack?.nameFa ?: file.name,
                    subtitle = when (file.extension.lowercase()) {
                        "map" -> "Offline map (OpenAndroMaps)"
                        "mbtiles" -> "Offline MBTiles"
                        "zip" -> "Downloaded archive"
                        else -> file.name
                    },
                    sizeBytes = file.length(),
                    kind = "COUNTRY",
                    countryId = id,
                    pack = pack
                )
            )
        }
        CountryMapPack.ALL_PACKS.forEach { pack ->
            if (File(countryPacksDir, "${pack.id}.installed").exists() && !seen.contains(pack.id)) {
                list.add(
                    ManagedMapEntry(
                        id = "pack_${pack.id}",
                        title = pack.nameFa,
                        subtitle = "Installed",
                        sizeBytes = getCountrySizeBytes(pack),
                        kind = "COUNTRY",
                        countryId = pack.id,
                        pack = pack
                    )
                )
            }
        }
        return list
    }

    fun getMbtilesSizeBytes(): Long =
        countryPacksDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    fun getTileCacheSizeBytes(): Long {
        val osm = try {
            org.osmdroid.config.Configuration.getInstance().osmdroidTileCache
                ?.let { dirSize(it) } ?: 0L
        } catch (_: Exception) {
            0L
        }
        return osm + (tileCacheDir.listFiles()?.sumOf { dirSize(it) } ?: 0L)
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    fun reset() {
        currentJob.get()?.cancel()
        currentJob.set(null)
        stateFlow.value = DownloadState.Idle
    }

    fun hasResumableJob(): Boolean {
        if (stateFlow.value is DownloadState.Paused) return true
        return partialDir.listFiles()?.any { it.length() > 0 } == true
    }

    fun pauseDownload() {
        currentJob.get()?.cancel()
        currentJob.set(null)
        val lp = lastProgress
        stateFlow.value = DownloadState.Paused(
            percent = lp?.percent ?: 0,
            downloadedBytes = lp?.downloadedBytes ?: 0L,
            totalBytes = lp?.totalBytes ?: 0L,
            label = activeLabel,
            countryId = activeCountryId
        )
        try {
            OfflineMapDownloadService.stop(context.applicationContext)
        } catch (_: Exception) {
        }
    }

    val resumableCountryId: String?
        get() = when (val s = stateFlow.value) {
            is DownloadState.Paused -> s.countryId
            is DownloadState.Progress -> s.countryId
            is DownloadState.Failed -> s.countryId
            else -> resumablePackId ?: activeCountryId
        }

    fun resumeDownload(countryId: String) {
        CountryMapPack.ALL_PACKS.firstOrNull { it.id == countryId }?.let {
            startCountryPackDownload(it)
            return
        }
        val task = lastTileTask
        if (task != null && (countryId == task.region.id || countryId == task.region.id + "-" + task.styleName)) {
            launchTileTask(task)
            return
        }
    }

    fun cancel() {
        // Cancel and delete partial
        currentJob.get()?.cancel()
        currentJob.set(null)
        activeCountryId?.let { id ->
            File(partialDir, "$id.partial").delete()
        }
        stateFlow.value = DownloadState.Idle
        try {
            OfflineMapDownloadService.stop(context.applicationContext)
        } catch (_: Exception) {
        }
    }

    fun downloadCountry(pack: CountryMapPack) = startCountryPackDownload(pack)

    fun removeCountry(countryId: String) {
        countryPacksDir.listFiles()?.forEach { f ->
            if (f.nameWithoutExtension == countryId ||
                f.name.startsWith(countryId) ||
                CountryMapPack.ALL_PACKS.any {
                    it.id == countryId && (
                        f.name.equals(it.fileName, true) ||
                            f.nameWithoutExtension.equals(
                                it.fileName.removeSuffix(".zip"), true
                            )
                        )
                }
            ) {
                f.delete()
            }
        }
        File(countryPacksDir, "$countryId.installed").delete()
        File(partialDir, "$countryId.partial").delete()
        refreshRegions()
    }

    /**
     * True when a real .mbtiles archive is installed (OfflineTileProvider).
     */
    val isMbtilesInstalled: Boolean
        get() = countryPacksDir.listFiles()?.any { f ->
            f.isFile &&
                f.extension.equals("mbtiles", true) &&
                f.length() >= CountryMapPack.MIN_VALID_MBTILES_BYTES
        } == true

    /**
     * Downloaded MBTiles packs the MapLibre map renders as its offline
     * basemap (largest first), with zoom range from pack metadata when
     * readable. Mapsforge `.map` packs are excluded — MapLibre has no
     * renderer for them.
     */
    val mbtilesPacks: List<OfflinePack>
        get() {
            val files = countryPacksDir.listFiles()
                ?.filter { it.isFile }
                ?.map { it to it.length() }
                ?: emptyList()
            return selectOfflinePacks(files).map { file ->
                val (minZoom, maxZoom) = readMbtilesZoomRange(file)
                OfflinePack(file, minZoom, maxZoom)
            }
        }

    private fun readMbtilesZoomRange(file: File): Pair<Int, Int> {
        var minZoom = 0
        var maxZoom = 17
        try {
            SQLiteDatabase.openDatabase(
                file.absolutePath, null, SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery(
                    "SELECT name, value FROM metadata WHERE name IN ('minzoom','maxzoom')",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val value = c.getString(1)?.toIntOrNull() ?: continue
                        if (c.getString(0) == "minzoom") minZoom = value else maxZoom = value
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "mbtiles metadata unreadable for ${file.name}: ${e.message}")
        }
        return minZoom.coerceIn(0, 22) to maxZoom.coerceIn(minZoom, 22)
    }

    /** True when OpenAndroMaps / mapsforge .map file(s) are installed. */
    val isMapsforgeInstalled: Boolean
        get() = mapsforgeMapFiles.isNotEmpty()

    /**
     * True when any offline basemap that the map view can actually render is present
     * (.mbtiles raster OR .map vector via Mapsforge).
     */
    val isOfflineRenderableInstalled: Boolean
        get() = isMbtilesInstalled || isMapsforgeInstalled

    /** Any offline country pack on disk (.map / .mbtiles / kept .zip). */
    val isOfflinePackInstalled: Boolean
        get() = countryPacksDir.listFiles()?.any { f ->
            if (!f.isFile) return@any false
            when (f.extension.lowercase()) {
                "mbtiles" -> f.length() >= CountryMapPack.MIN_VALID_MBTILES_BYTES
                "map" -> f.length() >= CountryMapPack.MIN_VALID_MAP_BYTES
                "zip" -> f.length() > 1_000_000L
                else -> false
            }
        } == true

    /** All installed .map files large enough for Mapsforge. */
    val mapsforgeMapFiles: Array<File>
        get() = countryPacksDir.listFiles()
            ?.filter {
                it.isFile &&
                    it.extension.equals("map", true) &&
                    it.length() >= CountryMapPack.MIN_VALID_MAP_BYTES
            }
            ?.sortedByDescending { it.length() }
            ?.toTypedArray()
            ?: emptyArray()

    /**
     * Best offline map file for the map view.
     * Prefers real .mbtiles; falls back to largest .map (Mapsforge).
     */
    val mbtilesFile: File
        get() {
            val mbtiles = countryPacksDir.listFiles()
                ?.filter {
                    it.extension.equals("mbtiles", true) &&
                        it.length() >= CountryMapPack.MIN_VALID_MBTILES_BYTES
                }
                ?.maxByOrNull { it.length() }
            if (mbtiles != null) return mbtiles
            mapsforgeMapFiles.firstOrNull()?.let { return it }
            return File(countryPacksDir, "placeholder.mbtiles")
        }

    fun deleteManaged(entry: ManagedMapEntry) {
        val id = entry.countryId ?: entry.pack?.id
        if (id != null) removeCountry(id)
        else refreshRegions()
    }

    fun clearTileCache() {
        scope.launch(Dispatchers.IO) {
            tileCacheDir.listFiles()?.forEach { it.deleteRecursively() }
            try {
                org.osmdroid.config.Configuration.getInstance().osmdroidTileCache
                    ?.listFiles()
                    ?.forEach { it.deleteRecursively() }
            } catch (_: Exception) {
            }
            refreshRegions()
        }
    }

    fun removeMbtiles() {
        scope.launch(Dispatchers.IO) {
            countryPacksDir.listFiles()?.forEach { it.delete() }
            partialDir.listFiles()?.forEach { it.delete() }
            refreshRegions()
        }
    }

    fun downloadArea(bounds: BoundingBox, zoomMin: Int, zoomMax: Int, label: String) {
        startRegionDownload(bounds, zoomMin, zoomMax, label)
    }
}
