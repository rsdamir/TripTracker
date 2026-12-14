package com.peaks.tracker.data.map

import java.io.File

/**
 * A downloaded raster pack the MapLibre map can render offline.
 *
 * Only MBTiles archives qualify: MapLibre Native reads them through its
 * `mbtiles://` file source. Mapsforge `.map` country packs (OpenAndroMaps)
 * are a different vector format with no MapLibre renderer, so they are
 * deliberately excluded here instead of silently showing a blank basemap.
 */
data class OfflinePack(
    val file: File,
    val minZoom: Int = 0,
    val maxZoom: Int = 17
) {
    /** Style-source URL MapLibre Native resolves against the local file. */
    val uri: String get() = mbtilesUri(file.absolutePath)

    /** Stable layer/source id suffix derived from the file name. */
    val idSuffix: String
        get() = file.nameWithoutExtension.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
            .ifBlank { "pack" }
}

/** `mbtiles://` URL for an absolute path (MapLibre Native file source). */
fun mbtilesUri(absolutePath: String): String = "mbtiles://$absolutePath"

/**
 * Pick renderable packs from (file, sizeBytes) candidates: `.mbtiles` only,
 * at least [minBytes], largest first so smaller regional packs layer on top
 * of a big country pack when stacked in that order.
 */
fun selectOfflinePacks(
    candidates: List<Pair<File, Long>>,
    minBytes: Long = CountryMapPack.MIN_VALID_MBTILES_BYTES.toLong()
): List<File> = candidates
    .filter { (file, size) ->
        file.extension.equals("mbtiles", ignoreCase = true) && size >= minBytes
    }
    .sortedByDescending { it.second }
    .map { it.first }

/** Basemap index reserved for the offline pack layer(s). */
const val OFFLINE_BASE_INDEX = 4

/** True when the offline basemap should be the initial selection. */
fun preferOfflineInitially(preferOffline: Boolean, packCount: Int): Boolean =
    preferOffline && packCount > 0
