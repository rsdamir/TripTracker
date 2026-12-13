package com.peaks.tracker.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.peaks.tracker.data.db.TrackDatabase
import com.peaks.tracker.data.db.TrackWaypointRow
import com.peaks.tracker.data.model.RoomTrack
import com.peaks.tracker.data.model.RoomWaypoint
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.model.Waypoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Repository for track persistence (Room-backed).
 *
 * Waypoint storage: points live as rows in the `waypoints` table, ordered by
 * autoincrement id (recorded order), and `tracks.waypoints_json` is written
 * as `'[]'`. Throttled active-track saves therefore append only the new
 * suffix instead of rewriting the whole waypoint JSON on every save.
 *
 * Legacy tracks (written before row storage) have a non-empty
 * `waypoints_json` and no rows. A non-empty JSON column is authoritative on
 * read — only legacy code writes it — and the next save of that track
 * migrates its points into rows and clears the JSON, in the same
 * transaction, so points are never lost or duplicated.
 *
 * A single repository instance per process is assumed (AppContainer owns
 * it); the write mutex and the persisted-points cache both rely on that.
 */
class TrackRepository(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val db = TrackDatabase.getInstance(context)
    private val dao = db.trackDao()

    /**
     * Serializes every track write. Snapshots arrive from independent
     * coroutines (throttled waypoint save, media save, stop); without
     * ordering, a stale active snapshot landing after stop would resurrect
     * the finished track as "recording".
     */
    private val writeMutex = Mutex()

    /**
     * Last persisted waypoint list per track id, updated under [writeMutex]
     * after each successful write. Lets an append save check the prefix
     * without re-reading every stored row (there is no index on
     * `waypoints.track_id` in the v2 schema). A cache miss — first save of a
     * track in this process, e.g. recording resumed after process death —
     * loads the stored rows once. Every save also does a primary-key lookup
     * of the track row, so a track deleted or rewritten as legacy JSON
     * outside this instance is detected and the cache is not trusted.
     */
    private val persistedWaypoints =
        object : LinkedHashMap<String, List<Waypoint>>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, List<Waypoint>>
            ): Boolean = size > MAX_CACHED_TRACKS
        }

    /** Active track with full waypoints, shared while subscribed. */
    val activeTrackFlow: Flow<Track?> = dao.getActiveTrackRowsFlow()
        .map { it.toTracks().firstOrNull() }
        .shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            replay = 1
        )

    /** All completed tracks with full waypoints, shared while subscribed. */
    val allTracksFlow: Flow<List<Track>> = dao.getAllTrackRowsFlow()
        .map { it.toTracks() }
        .shareIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            replay = 1
        )

    /**
     * Persist the in-progress recording. MapViewModel is the sole waypoint
     * writer (throttled ~5s); FGS notification Stop only completes/clears, it
     * does not append during recording.
     *
     * Saving a track clears any other active row in the same transaction,
     * enforcing the single-active-track invariant; the displaced track stays
     * stored as inactive (its points are preserved, not deleted).
     *
     * `null` only clears the active flag. It never deletes a track or its
     * waypoint rows, so calling it right after [saveTrack] completes a
     * recording (the FGS finalize sequence) cannot remove or duplicate the
     * just-completed track.
     */
    suspend fun saveActiveTrack(track: Track?) {
        writeMutex.withLock {
            if (track == null) {
                dao.clearActiveFlag()
            } else {
                persistLocked(track, isActive = true)
            }
        }
    }

    suspend fun getActiveTrack(): Track? =
        dao.getActiveTrackRows().toTracks().firstOrNull()

    /** Persist a completed/imported track (stored inactive). */
    suspend fun saveTrack(track: Track) {
        writeMutex.withLock { persistLocked(track, isActive = false) }
    }

    suspend fun deleteTrack(trackId: String) {
        writeMutex.withLock {
            db.withTransaction {
                dao.deleteWaypointsForTrack(trackId)
                dao.deleteById(trackId)
            }
            persistedWaypoints.remove(trackId)
        }
    }

    suspend fun getAllTracks(): List<Track> = dao.getAllTrackRows().toTracks()

    suspend fun count(): Long {
        return db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM tracks").use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getLong(0)
            } else 0L
        }
    }

    /** For testing only – wipe the database. */
    suspend fun clearAllForTest() {
        writeMutex.withLock {
            db.clearAllTablesForTest()
            persistedWaypoints.clear()
        }
    }

    /**
     * Write [track] and its waypoints in one transaction. Caller must hold
     * [writeMutex].
     *
     * If the incoming points extend the stored points exactly (the normal
     * recording append, a media/metadata-only save, or completion with a
     * final fix), only the new suffix rows are inserted. Otherwise — points
     * edited, shrunk, replaced by an import, or still in legacy JSON — the
     * track's rows are replaced wholesale. Metadata, trailPoints and media
     * always persist via the track row, whose `waypoints_json` is cleared.
     */
    private suspend fun persistLocked(track: Track, isActive: Boolean) {
        db.withTransaction {
            if (isActive) dao.clearActiveFlag()

            val existingRow = dao.getTrackById(track.id)
            val stored: List<Waypoint>? = when {
                // New track (or deleted outside this instance): any rows
                // under this id would be orphans, so replace, never append.
                existingRow == null -> null
                // Legacy JSON is authoritative; migrate it into rows below.
                existingRow.waypoints.isNotEmpty() ->
                    existingRow.waypoints.map { it.toDomain() }
                else -> persistedWaypoints[track.id]
                    ?: dao.getWaypoints(track.id).map { it.toDomain() }
            }
            val legacyJson = existingRow != null && existingRow.waypoints.isNotEmpty()
            val appendFrom = if (
                !legacyJson && stored != null &&
                track.waypoints.size >= stored.size &&
                track.waypoints.subList(0, stored.size) == stored
            ) stored.size else null

            dao.insert(
                RoomTrack.fromDomain(track).copy(
                    waypoints = emptyList(),
                    isActive = isActive
                )
            )
            if (appendFrom != null) {
                val suffix = track.waypoints.drop(appendFrom)
                if (suffix.isNotEmpty()) {
                    dao.insertWaypoints(
                        suffix.map { RoomWaypoint.fromDomain(track.id, it) }
                    )
                }
            } else {
                dao.deleteWaypointsForTrack(track.id)
                if (track.waypoints.isNotEmpty()) {
                    dao.insertWaypoints(
                        track.waypoints.map { RoomWaypoint.fromDomain(track.id, it) }
                    )
                }
            }
        }
        persistedWaypoints[track.id] = track.waypoints.toList()
    }

    /**
     * Group join rows into tracks, preserving query order (tracks by
     * start_time DESC, points by row id). Legacy tracks take their points
     * from `waypoints_json`; all others from the joined rows.
     */
    private fun List<TrackWaypointRow>.toTracks(): List<Track> {
        val byId = LinkedHashMap<String, Pair<RoomTrack, MutableList<Waypoint>>>()
        for (row in this) {
            val entry = byId.getOrPut(row.track.id) { row.track to mutableListOf() }
            val lat = row.lat
            val lon = row.lon
            if (row.waypointId != null && lat != null && lon != null) {
                entry.second += Waypoint(
                    lat = lat,
                    lon = lon,
                    elevation = row.elevation ?: 0.0,
                    source = row.source ?: "unknown",
                    timestamp = row.timestamp ?: 0L
                )
            }
        }
        return byId.values.map { (roomTrack, points) ->
            if (roomTrack.waypoints.isNotEmpty()) {
                roomTrack.toDomain()
            } else {
                roomTrack.toDomain().copy(waypoints = points)
            }
        }
    }

    private companion object {
        /** Bound on [persistedWaypoints]; the active track is the hot entry. */
        const val MAX_CACHED_TRACKS = 8
    }
}
