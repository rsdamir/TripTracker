package com.peaks.tracker.data.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OfflineBasemapTest {

    @Test
    fun mbtilesUri_prefixesAbsolutePath() {
        assertEquals(
            "mbtiles:///data/user/0/app/files/offline_packs/iran.mbtiles",
            mbtilesUri("/data/user/0/app/files/offline_packs/iran.mbtiles")
        )
    }

    @Test
    fun selectOfflinePacks_onlyMbtilesAboveMinSize_largestFirst() {
        val big = File("iran.mbtiles") to 50_000_000L
        val small = File("tehran-OpenTopoMap.mbtiles") to 5_000_000L
        val mapsforge = File("iran.map") to 90_000_000L
        val tiny = File("broken.mbtiles") to 10_000L
        val zip = File("iran.zip") to 80_000_000L

        val selected = selectOfflinePacks(listOf(small, mapsforge, tiny, big, zip))

        assertEquals(listOf(big.first, small.first), selected)
    }

    @Test
    fun offlinePack_idSuffixSanitized() {
        val pack = OfflinePack(File("/tmp/Tehran Region_1.mbtiles"))
        assertEquals("tehran-region-1", pack.idSuffix)
        assertEquals("mbtiles:///tmp/Tehran Region_1.mbtiles", pack.uri)
    }

    @Test
    fun preferOfflineInitially_requiresPreferenceAndPack() {
        assertTrue(preferOfflineInitially(preferOffline = true, packCount = 1))
        assertFalse(preferOfflineInitially(preferOffline = true, packCount = 0))
        assertFalse(preferOfflineInitially(preferOffline = false, packCount = 2))
    }
}
