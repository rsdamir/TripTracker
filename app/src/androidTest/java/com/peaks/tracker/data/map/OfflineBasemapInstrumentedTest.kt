package com.peaks.tracker.data.map

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.peaks.tracker.PeaksApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/**
 * Downloaded MBTiles packs must surface as MapLibre offline basemap packs
 * (with zoom range from metadata); mapsforge `.map` packs must not, since
 * MapLibre cannot render them.
 */
@RunWith(AndroidJUnit4::class)
class OfflineBasemapInstrumentedTest {

    private lateinit var context: Context
    private lateinit var packsDir: File
    private val created = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        packsDir = File(context.filesDir, "offline_packs").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        created.forEach { it.delete() }
    }

    private fun writeMbtiles(name: String, minZoom: Int, maxZoom: Int): File {
        val file = File(packsDir, name)
        if (file.exists()) file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            db.execSQL(
                "CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER," +
                    " tile_row INTEGER, tile_data BLOB)"
            )
            db.execSQL("INSERT INTO metadata VALUES ('format','png')")
            db.execSQL("INSERT INTO metadata VALUES ('minzoom','$minZoom')")
            db.execSQL("INSERT INTO metadata VALUES ('maxzoom','$maxZoom')")
        }
        // Pad past the minimum valid pack size.
        RandomAccessFile(file, "rw").use {
            it.setLength(CountryMapPack.MIN_VALID_MBTILES_BYTES + 4096L)
        }
        created += file
        return file
    }

    @Test
    fun mbtilesPacks_listsMbtilesWithZoomRange_excludesMapsforge() {
        val mbtiles = writeMbtiles("test-region.mbtiles", minZoom = 8, maxZoom = 15)
        val mapsforge = File(packsDir, "test-country.map")
        RandomAccessFile(mapsforge, "rw").use {
            it.setLength(CountryMapPack.MIN_VALID_MAP_BYTES + 4096L)
        }
        created += mapsforge

        val manager = PeaksApplication.from(context).container.offlineMapManager
        val packs = manager.mbtilesPacks

        val mine = packs.firstOrNull { it.file.name == mbtiles.name }
        assertTrue("downloaded mbtiles pack must be listed", mine != null)
        assertEquals(8, mine!!.minZoom)
        assertEquals(15, mine.maxZoom)
        assertEquals("mbtiles://${mbtiles.absolutePath}", mine.uri)
        assertTrue(
            "mapsforge .map must not be offered to MapLibre",
            packs.none { it.file.name == mapsforge.name }
        )
    }
}
