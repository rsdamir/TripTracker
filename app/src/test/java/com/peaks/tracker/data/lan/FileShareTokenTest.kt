package com.peaks.tracker.data.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileShareTokenTest {
    @Test
    fun tokenIs16CharsFromAlphabet() {
        repeat(50) {
            val token = FileShareServer.generateToken()
            assertEquals(FileShareServer.TOKEN_LENGTH, token.length)
            assertTrue(token.all { it in "0123456789ABCDEFGHJKMNPQRSTVWXYZ" })
        }
    }

    @Test
    fun formatAndNormalizeRoundTrip() {
        val token = FileShareServer.generateToken()
        val formatted = FileShareServer.formatToken(token)
        assertEquals(19, formatted.length)
        assertEquals(token, FileShareServer.normalizeToken(formatted.lowercase()))
    }
}
