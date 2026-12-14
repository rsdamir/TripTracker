package com.peaks.tracker.data.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class NumberParsingTest {

    @Test
    fun parsesPersianDigits() {
        assertEquals(35.7219, NumberParsing.parseDoubleOrNull("۳۵٫۷۲۱۹")!!, 1e-9)
        assertEquals(51.3347, NumberParsing.parseDoubleOrNull("۵۱٫۳۳۴۷")!!, 1e-9)
    }

    @Test
    fun parsesArabicIndicDigits() {
        assertEquals(35.5, NumberParsing.parseDoubleOrNull("٣٥٫٥")!!, 1e-9)
    }

    @Test
    fun parsesFaLocaleFormattedOutput() {
        // What String.format produces under a Persian locale and what used
        // to break the distance tool when fed back into toDoubleOrNull().
        val formatted = String.format(Locale.forLanguageTag("fa"), "%.6f", 35.7219)
        assertEquals(35.7219, NumberParsing.parseDoubleOrNull(formatted)!!, 1e-9)
    }

    @Test
    fun parsesPlainAndNegativeAndDecimalComma() {
        assertEquals(-33.86, NumberParsing.parseDoubleOrNull("-33.86")!!, 1e-9)
        assertEquals(35.72, NumberParsing.parseDoubleOrNull("35,72")!!, 1e-9)
        assertEquals(1200.5, NumberParsing.parseDoubleOrNull("۱٬۲۰۰٫۵")!!, 1e-9)
    }

    @Test
    fun rejectsBlankAndGarbage() {
        assertNull(NumberParsing.parseDoubleOrNull(null))
        assertNull(NumberParsing.parseDoubleOrNull(""))
        assertNull(NumberParsing.parseDoubleOrNull("abc"))
    }
}
