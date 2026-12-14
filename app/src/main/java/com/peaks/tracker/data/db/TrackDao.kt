package com.peaks.tracker.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import com.peaks.tracker.data.model.RoomTrack
import com.peaks.tracker.data.model.RoomWaypoint

/**
 * One row of a track LEFT JOIN its waypoint rows. A track with no waypoint
 * rows yields a single row with null `wp_*` columns. Repository reads use
 * these join queries (instead of querying `tracks` alone) so that Flow
 * invalidation observes both tables and every emission is a consistent
 * snapshot of metadata + points.
 */
data class TrackWaypointRow(
    @Embedded val track: RoomTrack,
    @ColumnInfo(name = "wp_id") val waypointId: Long?,
    @ColumnInfo(name = "wp_lat") val lat: Double?,
    @ColumnInfo(name = "wp_lon") val lon: Double?,
    @ColumnInfo(name = "wp_elevation") val elevation: Double?,
    @ColumnInfo(name = "wp_source") val source: String?,
    @ColumnInfo(name = "wp_timestamp") val timestamp: Long?
)

@Dao
interface TrackDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(track: RoomTrack)

    @Query("SELECT * FROM tracks WHERE id = :trackId")
    suspend fun getTrackById(trackId: String): RoomTrack?

    @Query("SELECT * FROM tracks WHERE is_active = 1 ORDER BY start_time DESC LIMIT 1")
    suspend fun getActiveTrack(): RoomTrack?

    @Query("SELECT * FROM tracks WHERE is_active = 0 ORDER BY start_time DESC")
    suspend fun getAllTracks(): List<RoomTrack>

    @Query(
        """
        SELECT t.*, w.id AS wp_id, w.lat AS wp_lat, w.lon AS wp_lon,
               w.elevation AS wp_elevation, w.source AS wp_source,
               w.timestamp AS wp_timestamp
        FROM tracks t
        LEFT JOIN waypoints w ON w.track_id = t.id
        WHERE t.id = (
            SELECT id FROM tracks WHERE is_active = 1
            ORDER BY start_time DESC LIMIT 1
        )
        ORDER BY w.id ASC
        """
    )
    suspend fun getActiveTrackRows(): List<TrackWaypointRow>

    @Query(
        """
        SELECT t.*, w.id AS wp_id, w.lat AS wp_lat, w.lon AS wp_lon,
               w.elevation AS wp_elevation, w.source AS wp_source,
               w.timestamp AS wp_timestamp
        FROM tracks t
        LEFT JOIN waypoints w ON w.track_id = t.id
        WHERE t.id = (
            SELECT id FROM tracks WHERE is_active = 1
            ORDER BY start_time DESC LIMIT 1
        )
        ORDER BY w.id ASC
        """
    )
    fun getActiveTrackRowsFlow(): Flow<List<TrackWaypointRow>>

    @Query(
        """
        SELECT t.*, w.id AS wp_id, w.lat AS wp_lat, w.lon AS wp_lon,
               w.elevation AS wp_elevation, w.source AS wp_source,
               w.timestamp AS wp_timestamp
        FROM tracks t
        LEFT JOIN waypoints w ON w.track_id = t.id
        WHERE t.is_active = 0
        ORDER BY t.start_time DESC, w.id ASC
        """
    )
    suspend fun getAllTrackRows(): List<TrackWaypointRow>

    @Query(
        """
        SELECT t.*, w.id AS wp_id, w.lat AS wp_lat, w.lon AS wp_lon,
               w.elevation AS wp_elevation, w.source AS wp_source,
               w.timestamp AS wp_timestamp
        FROM tracks t
        LEFT JOIN waypoints w ON w.track_id = t.id
        WHERE t.is_active = 0
        ORDER BY t.start_time DESC, w.id ASC
        """
    )
    fun getAllTrackRowsFlow(): Flow<List<TrackWaypointRow>>

    /** Waypoint rows for one track, in recorded (insertion) order. */
    @Query("SELECT * FROM waypoints WHERE track_id = :trackId ORDER BY id ASC")
    suspend fun getWaypoints(trackId: String): List<RoomWaypoint>

    @Insert
    suspend fun insertWaypoints(waypoints: List<RoomWaypoint>)

    @Query("DELETE FROM waypoints WHERE track_id = :trackId")
    suspend fun deleteWaypointsForTrack(trackId: String)

    @Query("UPDATE tracks SET is_active = 0 WHERE is_active = 1")
    suspend fun clearActiveFlag()

    @Query("DELETE FROM tracks WHERE id = :trackId")
    suspend fun deleteById(trackId: String)
}
