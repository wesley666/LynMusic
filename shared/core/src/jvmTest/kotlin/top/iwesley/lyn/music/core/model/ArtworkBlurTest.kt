package top.iwesley.lyn.music.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArtworkBlurTest {

    @Test
    fun `resolveArtworkBlurRadius scales proportionally and clamps to safe range`() {
        assertEquals(10, resolveArtworkBlurRadius(192, 192))
        assertEquals(4, resolveArtworkBlurRadius(32, 32))
        assertEquals(28, resolveArtworkBlurRadius(1024, 1024))
        assertEquals(0, resolveArtworkBlurRadius(1, 1))
        assertEquals(0, resolveArtworkBlurRadius(192, 192, radiusFraction = 0f))
    }

    @Test
    fun `clamp-to-edge blur preserves solid white and solid color without dark borders`() {
        val width = 48
        val height = 48
        val whitePixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        val blurredWhite = blurArgbPixelsClampToEdge(whitePixels, width, height, radius = 8)

        assertEquals(whitePixels.size, blurredWhite.size)
        assertTrue(blurredWhite.all { it == 0xFFFFFFFF.toInt() })

        val warmRed = 0xFFE64A32.toInt()
        val redPixels = IntArray(width * height) { warmRed }
        val blurredRed = blurArgbPixelsClampToEdge(redPixels, width, height, radius = 8)
        assertTrue(blurredRed.all { it == warmRed })
    }

    @Test
    fun `blur smoothly blends a sharp white-black split across the seam`() {
        val width = 64
        val height = 32
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            if (x < width / 2) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }

        val blurred = blurArgbPixelsClampToEdge(pixels, width, height, radius = 6)

        val farLeftRed = (blurred[16 * width + 0] ushr 16) and 0xFF
        val seamLeftRed = (blurred[16 * width + (width / 2 - 1)] ushr 16) and 0xFF
        val seamRightRed = (blurred[16 * width + (width / 2)] ushr 16) and 0xFF
        val farRightRed = (blurred[16 * width + (width - 1)] ushr 16) and 0xFF

        assertEquals(255, farLeftRed)
        assertEquals(0, farRightRed)
        assertTrue(seamLeftRed in 100..220, "Expected smooth transition near seam left, got $seamLeftRed")
        assertTrue(seamRightRed in 35..155, "Expected smooth transition near seam right, got $seamRightRed")
        assertTrue(seamLeftRed > seamRightRed)
    }

    @Test
    fun `downsampleArgbPixels averages area blocks accurately`() {
        val width = 32
        val height = 32
        val pixels = IntArray(width * height) { index ->
            val y = index / width
            if (y < height / 2) 0xFFFF0000.toInt() else 0xFF0000FF.toInt()
        }

        val downsampled = downsampleArgbPixels(pixels, width, height, targetSize = 16)

        assertEquals(16 * 16, downsampled.size)
        for (row in 0 until 8) {
            for (col in 0 until 16) {
                assertEquals(0xFFFF0000.toInt(), downsampled[row * 16 + col])
            }
        }
        for (row in 8 until 16) {
            for (col in 0 until 16) {
                assertEquals(0xFF0000FF.toInt(), downsampled[row * 16 + col])
            }
        }
    }

    @Test
    fun `float blur preserves monotonic smooth dark gradients without noise injection`() {
        val width = 64
        val height = 32
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val tone = 24 + (x * 16) / width
            (0xFF shl 24) or (tone shl 16) or (tone shl 8) or tone
        }

        val blurred = blurArgbPixelsClampToEdge(pixels, width, height, radius = 6)

        val row = (0 until width).map { x -> (blurred[16 * width + x] ushr 16) and 0xFF }
        assertTrue(row.first() >= 24)
        assertTrue(row.last() <= 40)
        // Clean float blur produces monotonic gradient without baking spatial noise into the low-res texture.
        for (x in 1 until width) {
            assertTrue(row[x] >= row[x - 1], "Expected monotonic tone at x=$x: ${row[x - 1]} -> ${row[x]}")
        }
    }

    @Test
    fun `screen-space dither tile is deterministic with bounded 1-LSB alpha`() {
        val tile = generatePlaybackBackgroundDitherTilePixels(128)
        val tileAgain = generatePlaybackBackgroundDitherTilePixels(128)

        assertEquals(128 * 128, tile.size)
        assertTrue(tile.contentEquals(tileAgain))

        var whiteCount = 0
        var blackCount = 0
        for (argb in tile) {
            val alpha = (argb ushr 24) and 0xFF
            val rgb = argb and 0x00FFFFFF
            if (rgb == 0x00FFFFFF) {
                assertTrue(alpha in 0..1, "White dither alpha must stay <= 1, got $alpha")
                if (alpha > 0) whiteCount++
            } else {
                assertEquals(0, rgb)
                assertTrue(alpha in 0..3, "Black dither alpha must stay <= 3, got $alpha")
                if (alpha > 0) blackCount++
            }
        }
        assertTrue(whiteCount > 1000, "Expected non-trivial positive dither coverage, got $whiteCount")
        assertTrue(blackCount > 2000, "Expected non-trivial negative dither coverage, got $blackCount")
    }

    @Test
    fun `transparent artwork blur premultiplies alpha so edges do not double-darken`() {
        val width = 64
        val height = 32
        // Left half: opaque pure red; right half: fully transparent
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            if (x < width / 2) 0xFFFF0000.toInt() else 0x00000000
        }

        val floatRgba = blurArgbPixelsClampToEdgeFloat(pixels, width, height, radius = 6)
        val seamIdx = (16 * width + (width / 2 - 1)) * 4
        val seamRPre = floatRgba[seamIdx]
        val seamGPre = floatRgba[seamIdx + 1]
        val seamBPre = floatRgba[seamIdx + 2]
        val seamA = floatRgba[seamIdx + 3]

        // Premultiplied red intensity at the translucent edge must match alpha (~0.5), NOT alpha^2 (~0.25).
        assertTrue(seamA in 0.45f..0.60f, "Expected translucent seam alpha near 0.5, got $seamA")
        assertTrue(kotlin.math.abs(seamRPre - seamA) < 0.01f, "Expected premultiplied R ($seamRPre) == A ($seamA)")
        assertEquals(0f, seamGPre)
        assertEquals(0f, seamBPre)

        // Straight ARGB conversion un-premultiplies back to pure red (255) with translucent alpha.
        val straight = premultipliedFloatRgbaToStraightArgb(floatRgba, width * height)
        val seamArgb = straight[16 * width + (width / 2 - 1)]
        val straightR = (seamArgb ushr 16) and 0xFF
        val straightA = (seamArgb ushr 24) and 0xFF
        assertEquals(255, straightR)
        assertTrue(straightA in 115..155, "Expected straight seam alpha near 128, got $straightA")
    }
}
