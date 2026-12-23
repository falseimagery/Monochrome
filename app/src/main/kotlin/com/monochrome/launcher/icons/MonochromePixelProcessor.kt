package com.monochrome.launcher.icons

import kotlin.math.roundToInt

/**
 * Pure pixel-level monochrome processor guaranteeing strictly achromatic (R == G == B)
 * output for every app icon — flat cutouts become crisp pure white glyphs while multi-tone
 * and legacy icons preserve recognizable detail via contrast-stretched monochrome luminance.
 */
object MonochromePixelProcessor {

    enum class Strategy {
        EMPTY,
        FLAT_WHITE_GLYPH,
        CONTRAST_CUTOUT,
        FULL_BLEED_MONOCHROME
    }

    data class Analysis(
        val strategy: Strategy,
        val p5: Int,
        val p95: Int,
        val meanLum: Int
    )

    fun processPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        preferCutout: Boolean
    ): Strategy {
        val analysis = analyze(pixels, width, height, preferCutout)
        when (analysis.strategy) {
            Strategy.EMPTY -> return Strategy.EMPTY
            Strategy.FLAT_WHITE_GLYPH -> applyFlatWhite(pixels)
            Strategy.CONTRAST_CUTOUT -> applyContrastMonochrome(
                pixels = pixels,
                p5 = analysis.p5,
                p95 = analysis.p95,
                outMin = 56,
                outMax = 255,
                minMean = 135
            )
            Strategy.FULL_BLEED_MONOCHROME -> applyContrastMonochrome(
                pixels = pixels,
                p5 = analysis.p5,
                p95 = analysis.p95,
                outMin = 30,
                outMax = 248,
                minMean = 104
            )
        }
        return analysis.strategy
    }

    internal fun analyze(
        pixels: IntArray,
        width: Int,
        height: Int,
        preferCutout: Boolean
    ): Analysis {
        val histogram = IntArray(256)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radiusSq = (minOf(width, height) * 0.48f).let { it * it }

        var viewportCount = 0
        var opaqueCount = 0
        var lumSum = 0L

        for (y in 0 until height) {
            val dy = y + 0.5f - cy
            val dySq = dy * dy
            val rowOffset = y * width
            for (x in 0 until width) {
                val dx = x + 0.5f - cx
                if (dx * dx + dySq > radiusSq) continue

                viewportCount++
                val argb = pixels[rowOffset + x]
                val alpha = (argb ushr 24) and 0xFF
                if (alpha >= 24) {
                    val lum = luminance(argb)
                    histogram[lum]++
                    opaqueCount++
                    lumSum += lum
                }
            }
        }

        if (viewportCount == 0 || opaqueCount < viewportCount * 0.015f) {
            return Analysis(Strategy.EMPTY, 0, 255, 0)
        }

        val transparentRatio = 1f - (opaqueCount.toFloat() / viewportCount.toFloat())
        val p5 = percentile(histogram, opaqueCount, 0.05f)
        val p95 = percentile(histogram, opaqueCount, 0.95f)
        val meanLum = (lumSum / opaqueCount).toInt()
        val spread = p95 - p5

        val cutoutThreshold = if (preferCutout) 0.14f else 0.22f
        val strategy = when {
            transparentRatio >= cutoutThreshold && spread < 54 -> Strategy.FLAT_WHITE_GLYPH
            transparentRatio >= cutoutThreshold -> Strategy.CONTRAST_CUTOUT
            else -> Strategy.FULL_BLEED_MONOCHROME
        }
        return Analysis(strategy, p5, p95, meanLum)
    }

    private fun applyFlatWhite(pixels: IntArray) {
        for (i in pixels.indices) {
            val alpha = (pixels[i] ushr 24) and 0xFF
            pixels[i] = if (alpha == 0) 0 else (alpha shl 24) or 0x00FFFFFF
        }
    }

    private fun applyContrastMonochrome(
        pixels: IntArray,
        p5: Int,
        p95: Int,
        outMin: Int,
        outMax: Int,
        minMean: Int
    ) {
        val range = (p95 - p5).coerceAtLeast(18).toFloat()
        val span = (outMax - outMin).toFloat()

        // First pass: estimate stretched mean to lift overly dark icons so they pop on #141414.
        var sum = 0L
        var count = 0
        for (i in pixels.indices) {
            val alpha = (pixels[i] ushr 24) and 0xFF
            if (alpha < 24) continue
            val lum = luminance(pixels[i])
            val norm = ((lum - p5) / range).coerceIn(0f, 1f)
            sum += (outMin + norm * span).roundToInt()
            count++
        }
        val mappedMean = if (count > 0) (sum / count).toInt() else minMean
        val lift = (minMean - mappedMean).coerceIn(0, 64)

        for (i in pixels.indices) {
            val argb = pixels[i]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha == 0) {
                pixels[i] = 0
                continue
            }
            val lum = luminance(argb)
            val norm = ((lum - p5) / range).coerceIn(0f, 1f)
            // Gentle contrast S-curve for crisp monochrome separation
            val curved = norm * norm * (3f - 2f * norm)
            val blended = norm * 0.65f + curved * 0.35f
            val gray = (outMin + blended * span + lift).roundToInt().coerceIn(0, 255)
            pixels[i] = (alpha shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }

    internal fun luminance(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (77 * r + 150 * g + 29 * b) shr 8
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
        val target = (total * fraction).toInt().coerceIn(1, total)
        var acc = 0
        for (i in 0..255) {
            acc += histogram[i]
            if (acc >= target) return i
        }
        return 255
    }
}
