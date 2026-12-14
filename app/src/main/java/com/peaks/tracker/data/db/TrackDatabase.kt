package com.peaks.tracker.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.peaks.tracker.data.model.ListConverters
import com.peaks.tracker.data.model.RoomTrack
import com.peaks.tracker.data.model.RoomWaypoint

@Database(entities = [RoomTrack::class, RoomWaypoint::class], version = 2, exportSchema = true)
@TypeConverters(ListConverters::class)
abstract class TrackDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao

    companion object {
        @Volatile
        private var INSTANCE: TrackDatabase? = null

        /**
         * v1 shipped in two shapes, both named `peaks_tracks.db` at version 1:
         *
         * 1. Legacy raw SQLiteOpenHelper: `tracks` only, snake_case columns,
         *    nullable `trail_points_json`, extra indexes, no `waypoints` table.
         * 2. Early Room: `tracks` only, camelCase columns (`startTime`,
         *    `endTime`, `isActive`), no `waypoints` table, no `media_json`.
         *
         * The previous migration only added `media_json`, so Room schema
         * validation failed on first open for both shapes and upgraders
         * crash-looped with their tracks inaccessible. This migration
         * recreates `tracks` with the exact v2 schema, copying rows from
         * whichever column naming is present, and creates `waypoints`.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                val columns = mutableSetOf<String>()
                database.query("PRAGMA table_info(tracks)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIndex >= 0) columns += cursor.getString(nameIndex)
                    }
                }

                fun column(vararg candidates: String, default: String): String =
                    candidates.firstOrNull { it in columns }?.let { "`$it`" } ?: default

                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tracks_new` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `peak_name` TEXT,
                        `start_time` INTEGER NOT NULL,
                        `end_time` INTEGER,
                        `waypoints_json` TEXT NOT NULL,
                        `trail_points_json` TEXT NOT NULL,
                        `media_json` TEXT NOT NULL,
                        `is_active` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                if (columns.isNotEmpty()) {
                    database.execSQL(
                        """
                        INSERT OR REPLACE INTO `tracks_new`
                            (id, name, peak_name, start_time, end_time,
                             waypoints_json, trail_points_json, media_json, is_active)
                        SELECT
                            ${column("id", default = "''")},
                            COALESCE(${column("name", default = "''")}, ''),
                            ${column("peak_name", "peakName", default = "NULL")},
                            COALESCE(${column("start_time", "startTime", default = "0")}, 0),
                            ${column("end_time", "endTime", default = "NULL")},
                            COALESCE(${column("waypoints_json", default = "'[]'")}, '[]'),
                            COALESCE(${column("trail_points_json", default = "'[]'")}, '[]'),
                            COALESCE(${column("media_json", default = "'[]'")}, '[]'),
                            COALESCE(${column("is_active", "isActive", default = "0")}, 0)
                        FROM `tracks`
                        """.trimIndent()
                    )
                    // Dropping the old table also drops its legacy indexes,
                    // which Room does not expect in the v2 schema.
                    database.execSQL("DROP TABLE `tracks`")
                }
                database.execSQL("ALTER TABLE `tracks_new` RENAME TO `tracks`")
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `waypoints` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `track_id` TEXT NOT NULL,
                        `lat` REAL NOT NULL,
                        `lon` REAL NOT NULL,
                        `elevation` REAL NOT NULL,
                        `source` TEXT,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): TrackDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TrackDatabase::class.java,
                    "peaks_tracks.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }

    /** For testing only – wipe all tables. */
    suspend fun clearAllTablesForTest() {
        openHelper.writableDatabase.delete("waypoints", null, null)
        openHelper.writableDatabase.delete("tracks", null, null)
    }
}
