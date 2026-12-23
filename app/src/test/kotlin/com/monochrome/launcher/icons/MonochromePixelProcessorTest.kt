package com.monochrome.launcher.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonochromePixelProcessorTest {

    @Test
    fun flatColoredCutoutBecomesPureWhiteGlyph() {
        val size = 64
        val pixels = IntArray(size * size) { 0 } // Transparent background
        // Solid green symbol centered inside circle (~25% opaque)
        val green = 0xFF1DB954.toInt()
        for (y in 20 until 44) {
            for (x in 20 until 44) {
                pixels[y * size + x] = green
            }
        }

        val strategy = MonochromePixelProcessor.processPixels(pixels, size, size, preferCutout = true)

        assertEquals(MonochromePixelProcessor.Strategy.FLAT_WHITE_GLYPH, strategy)
        assertEquals(0, pixels[0])
        assertEquals(0xFFFFFFFF.toInt(), pixels[32 * size + 32])
        assertAllPixelsStrictlyAchromatic(pixels)
    }

    @Test
    fun multiToneCutoutPreservesContrastInStrictMonochrome() {
        val size = 64
        val pixels = IntArray(size * size) { 0 }
        // Red rounded icon body with white inner play symbol (like YouTube)
        val red = 0xFFFF0000.toInt()
        val white = 0xFFFFFFFF.toInt()
        for (y in 16 until 48) {
            for (x in 16 until 48) {
                pixels[y * size + x] = red
            }
        }
        for (y in 26 until 38) {
            for (x in 26 until 38) {
                pixels[y * size + x] = white
            }
        }

        val strategy = MonochromePixelProcessor.processPixels(pixels, size, size, preferCutout = true)

        assertEquals(MonochromePixelProcessor.Strategy.CONTRAST_CUTOUT, strategy)
        assertAllPixelsStrictlyAchromatic(pixels)
        val outerGray = pixels[18 * size + 18] and 0xFF
        val innerGray = pixels[32 * size + 32] and 0xFF
        assertTrue("Inner glyph ($innerGray) must be brighter than outer body ($outerGray)", innerGray - outerGray >= 120)
    }

    @Test
    fun darkFullBleedLegacyIconGetsNormalizedAndLiftedInMonochrome() {
        val size = 64
        val darkNavy = 0xFF0A192F.toInt()
        val dimBlue = 0xFF1F3B66.toInt()
        val pixels = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            if (x in 20..44 && y in 20..44) dimBlue else darkNavy
        }

        val strategy = MonochromePixelProcessor.processPixels(pixels, size, size, preferCutout = false)

        assertEquals(MonochromePixelProcessor.Strategy.FULL_BLEED_MONOCHROME, strategy)
        assertAllPixelsStrictlyAchromatic(pixels)
        val bgGray = pixels[2 * size + 2] and 0xFF
        val fgGray = pixels[32 * size + 32] and 0xFF
        assertTrue("Foreground ($fgGray) should pop brightly above background ($bgGray)", fgGray > bgGray + 80)
    }

    @Test
    fun emptyTransparentLayerReturnsEmptyStrategy() {
        val size = 48
        val pixels = IntArray(size * size) { 0 }
        val strategy = MonochromePixelProcessor.processPixels(pixels, size, size, preferCutout = true)
        assertEquals(MonochromePixelProcessor.Strategy.EMPTY, strategy)
    }

    private fun assertAllPixelsStrictlyAchromatic(pixels: IntArray) {
        for (argb in pixels) {
            val a = (argb ushr 24) and 0xFF
            if (a == 0) continue
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            assertEquals("R and G must match", r, g)
            assertEquals("G and B must match", g, b)
        }
    }
}
