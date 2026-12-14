package com.peaks.tracker.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Upgraders from both shipped v1 shapes (legacy SQLiteOpenHelper and early
 * Room) must keep their tracks. The old migration only added `media_json`
 * and Room schema validation then crash-looped the app on first open.
 */
@RunWith(AndroidJUnit4::class)
class TrackDatabaseMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DB_NAME)
    }

    private fun createLegacyV1() {
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(DB_NAME), null)
        db.execSQL(
            """
            CREATE TABLE tracks (
              id TEXT PRIMARY KEY NOT NULL,
              name TEXT NOT NULL,
              peak_name TEXT,
              start_time INTEGER NOT NULL,
              end_time INTEGER,
              waypoints_json TEXT NOT NULL,
              trail_points_json TEXT,
              is_active INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_tracks_active ON tracks(is_active)")
        db.execSQL("CREATE INDEX idx_tracks_start ON tracks(start_time)")
        db.execSQL(
            "INSERT INTO tracks VALUES ('legacy-1','Damavand','Damavand',1000,2000,'[]',NULL,0)"
        )
        db.execSQL(
            "INSERT INTO tracks VALUES ('legacy-active','Active',NULL,3000,NULL,'[]','[]',1)"
        )
        db.version = 1
        db.close()
    }

    private fun createEarlyRoomV1() {
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(DB_NAME), null)
        db.execSQL(
            """
            CREATE TABLE tracks (
              id TEXT NOT NULL,
              name TEXT NOT NULL,
              peak_name TEXT,
              startTime INTEGER NOT NULL,
              endTime INTEGER,
              waypoints_json TEXT NOT NULL,
              trail_points_json TEXT NOT NULL,
              isActive INTEGER NOT NULL,
              PRIMARY KEY(id)
            )
            """.trimIndent()
        )
        db.execSQL(
            "INSERT INTO tracks VALUES ('room-1','Tochal',NULL,1000,2000,'[]','[]',0)"
        )
        db.version = 1
        db.close()
    }

    private fun openMigrated(): TrackDatabase =
        Room.databaseBuilder(context, TrackDatabase::class.java, DB_NAME)
            .addMigrations(TrackDatabase.MIGRATION_1_2)
            .build()

    @Test
    fun migrateLegacyV1_keepsTracks() = runTest {
        createLegacyV1()
        val db = openMigrated()
        try {
            val tracks = db.trackDao().getAllTracks()
            assertEquals(1, tracks.size)
            assertEquals("legacy-1", tracks[0].id)
            assertEquals(emptyList<Any>(), tracks[0].trailPoints)
            assertEquals(emptyList<Any>(), tracks[0].media)
            val active = db.trackDao().getActiveTrack()
            assertNotNull(active)
            assertEquals("legacy-active", active!!.id)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrateEarlyRoomV1_keepsTracks() = runTest {
        createEarlyRoomV1()
        val db = openMigrated()
        try {
            val tracks = db.trackDao().getAllTracks()
            assertEquals(1, tracks.size)
            assertEquals("room-1", tracks[0].id)
            assertEquals(1000L, tracks[0].startTime)
        } finally {
            db.close()
        }
    }

    private companion object {
        const val DB_NAME = "migration-test.db"
    }
}
