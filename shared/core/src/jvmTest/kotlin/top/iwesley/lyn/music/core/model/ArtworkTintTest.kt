package top.iwesley.lyn.music.core.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArtworkTintTest {

    @Test
    fun `playback background palette extracts distinct colored accents`() {
        val palette = assertNotNull(
            derivePlaybackArtworkBackgroundPalette(
                buildList {
                    repeat(32) { add(opaqueColor(red = 16, green = 154, blue = 216)) }
                    repeat(28) { add(opaqueColor(red = 220, green = 104, blue = 42)) }
                    repeat(24) { add(opaqueColor(red = 68, green = 174, blue = 104)) }
                    repeat(12) { add(opaqueColor(red = 238, green = 238, blue = 238)) }
                },
            ),
        )

        assertNotEquals(palette.primaryColorArgb, palette.secondaryColorArgb)
        assertNotEquals(palette.primaryColorArgb, palette.tertiaryColorArgb)
        assertTrue(hueDistance(colorHue(palette.primaryColorArgb), colorHue(palette.secondaryColorArgb)) >= 20f)
        assertTrue(colorLightness(palette.baseColorArgb) < colorLightness(palette.primaryColorArgb))
    }

    @Test
    fun `playback background palette derives neutral accents for grayscale artwork`() {
        val palette = assertNotNull(
            derivePlaybackArtworkBackgroundPalette(
                listOf(
                    opaqueColor(red = 34, green = 34, blue = 34),
                    opaqueColor(red = 86, green = 86, blue = 86),
                    opaqueColor(red = 126, green = 126, blue = 126),
                    opaqueColor(red = 200, green = 200, blue = 200),
                ),
            ),
        )

        assertTrue(colorLightness(palette.baseColorArgb) >= 0.15f)
        assertTrue(colorLightness(palette.primaryColorArgb) > colorLightness(palette.baseColorArgb))
        assertNotEquals(palette.primaryColorArgb, palette.secondaryColorArgb)
    }

    @Test
    fun `playback background palette ignores only extreme grayscale artwork`() {
        assertNull(
            derivePlaybackArtworkBackgroundPalette(
                listOf(
                    opaqueColor(red = 255, green = 255, blue = 255),
                    opaqueColor(red = 2, green = 2, blue = 2),
                ),
            ),
        )
    }

    @Test
    fun `playback background palette derives companion colors for single hue artwork`() {
        val palette = assertNotNull(
            derivePlaybackArtworkBackgroundPalette(
                List(80) { opaqueColor(red = 218, green = 44, blue = 66) },
            ),
        )

        assertNotEquals(palette.primaryColorArgb, palette.secondaryColorArgb)
        assertNotEquals(palette.secondaryColorArgb, palette.tertiaryColorArgb)
        assertTrue(colorLightness(palette.baseColorArgb) <= 0.22f)
    }

    @Test
    fun `player background spec guarantees WCAG AA contrast for 0_88 white text across full height on pure white cover`() {
        val size = 64
        val whitePixels = IntArray(size * size) { opaqueColor(255, 255, 255) }
        val blurred = blurArgbPixelsClampToEdge(whitePixels, size, size, radius = 6)

        val spec = derivePlayerArtworkBackgroundSpec(
            sourcePixels = whitePixels,
            sourceWidth = size,
            sourceHeight = size,
            blurredPixels = blurred,
            blurredWidth = size,
            blurredHeight = size,
        )

        assertTrue(argbRelativeLuminance(spec.baseColorArgb) <= 0.105f)
        assertTrue(spec.topScrimAlpha <= spec.middleScrimAlpha)
        assertTrue(spec.middleScrimAlpha <= spec.bottomScrimAlpha)

        val verticalPositions = listOf(0.0f, 0.05f, 0.10f, 0.25f, 0.52f, 0.75f, 1.0f)
        for (y in verticalPositions) {
            val scrimAlpha = interpolateVerticalScrim(spec, y)
            val afterCover = compositeOverOpaque(opaqueColor(255, 255, 255), spec.coverAlpha, spec.baseColorArgb)
            val afterUniform = compositeOverOpaque(0xFF000000.toInt(), spec.uniformScrimAlpha, afterCover)
            val finalBackground = compositeOverOpaque(0xFF000000.toInt(), scrimAlpha, afterUniform)
            val primaryTextForeground = compositeOverOpaque(0xFFFFFFFF.toInt(), 0.88f, finalBackground)
            val contrast = wcagContrastRatio(primaryTextForeground, finalBackground)
            assertTrue(contrast >= 4.5f, "Expected >= 4.5:1 at y=$y on pure white cover, got $contrast")
        }
    }

    @Test
    fun `player background spec preserves 4_5 contrast at intermediate y=10 percent on top-white bottom-black cover`() {
        val width = 64
        val height = 64
        val splitPixels = IntArray(width * height) { index ->
            val y = index / width
            if (y < height / 2) opaqueColor(255, 255, 255) else opaqueColor(12, 12, 14)
        }
        val blurred = blurArgbPixelsClampToEdge(splitPixels, width, height, radius = 6)

        val spec = derivePlayerArtworkBackgroundSpec(
            sourcePixels = splitPixels,
            sourceWidth = width,
            sourceHeight = height,
            blurredPixels = blurred,
            blurredWidth = width,
            blurredHeight = height,
        )

        assertTrue(spec.topScrimAlpha <= spec.middleScrimAlpha)
        assertTrue(spec.middleScrimAlpha <= spec.bottomScrimAlpha)

        for (yRow in 0 until height) {
            val yFraction = yRow.toFloat() / (height - 1).toFloat()
            val scrimAlpha = interpolateVerticalScrim(spec, yFraction)
            val rowPixel = blurred[yRow * width + width / 2]
            val afterCover = compositeOverOpaque(rowPixel, spec.coverAlpha, spec.baseColorArgb)
            val afterUniform = compositeOverOpaque(0xFF000000.toInt(), spec.uniformScrimAlpha, afterCover)
            val finalBackground = compositeOverOpaque(0xFF000000.toInt(), scrimAlpha, afterUniform)
            val primaryTextForeground = compositeOverOpaque(0xFFFFFFFF.toInt(), 0.88f, finalBackground)
            val contrast = wcagContrastRatio(primaryTextForeground, finalBackground)
            assertTrue(contrast >= 4.5f, "Expected >= 4.5:1 at row=$yRow (y=$yFraction), got $contrast")
        }
    }

    @Test
    fun `player background spec handles bright yellow cover and keeps dark cover with bright logo deep`() {
        val size = 32
        val yellowPixels = IntArray(size * size) { opaqueColor(255, 236, 48) }
        val yellowSpec = derivePlayerArtworkBackgroundSpec(yellowPixels, size, size)
        assertTrue(argbRelativeLuminance(yellowSpec.baseColorArgb) <= 0.105f)

        val yellowBgAtTop = compositeOverOpaque(
            0xFF000000.toInt(),
            yellowSpec.topScrimAlpha,
            compositeOverOpaque(
                0xFF000000.toInt(),
                yellowSpec.uniformScrimAlpha,
                compositeOverOpaque(opaqueColor(255, 236, 48), yellowSpec.coverAlpha, yellowSpec.baseColorArgb),
            ),
        )
        assertTrue(
            wcagContrastRatio(compositeOverOpaque(0xFFFFFFFF.toInt(), 0.88f, yellowBgAtTop), yellowBgAtTop) >= 4.5f,
        )

        val darkCoverPixels = IntArray(size * size) { index ->
            val x = index % size
            val y = index / size
            if (x in 24..28 && y in 24..28) opaqueColor(210, 40, 40) else opaqueColor(16, 18, 22)
        }
        val darkBlurred = blurArgbPixelsClampToEdge(darkCoverPixels, size, size, radius = 4)
        val darkSpec = derivePlayerArtworkBackgroundSpec(darkCoverPixels, size, size, darkBlurred, size, size)
        assertTrue(argbRelativeLuminance(darkSpec.baseColorArgb) <= 0.04f)
        assertTrue(darkSpec.topScrimAlpha <= 0.09f)
        assertTrue(darkSpec.middleScrimAlpha <= 0.19f)
    }

    @Test
    fun `player background spec keeps grayscale cover neutral without blue tint`() {
        val size = 32
        val grayscalePixels = IntArray(size * size) { index ->
            val tone = 30 + ((index % size) * 5).coerceAtMost(160)
            opaqueColor(tone, tone, tone)
        }
        val spec = derivePlayerArtworkBackgroundSpec(grayscalePixels, size, size)

        val red = (spec.baseColorArgb ushr 16) and 0xFF
        val green = (spec.baseColorArgb ushr 8) and 0xFF
        val blue = spec.baseColorArgb and 0xFF
        assertTrue(abs(blue - red) <= 4 && abs(blue - green) <= 4, "Expected neutral base color, got rgb=($red,$green,$blue)")
    }

    @Test
    fun `lyrics share background spec guarantees WCAG AA for 0xD9 footer even with pure-white cover and light override base`() {
        val size = 64
        val whitePixels = IntArray(size * size) { opaqueColor(255, 255, 255) }
        val blurred = blurArgbPixelsClampToEdge(whitePixels, size, size, radius = 6)

        val spec = deriveLyricsShareArtworkBackgroundSpec(
            sourcePixels = whitePixels,
            sourceWidth = size,
            sourceHeight = size,
            blurredPixels = blurred,
            blurredWidth = size,
            blurredHeight = size,
            overrideBaseColorArgb = 0xFFFFFFFF.toInt(),
        )

        assertTrue(spec.uniformScrimAlpha >= 0.20f)
        assertTrue(spec.topScrimAlpha <= spec.middleScrimAlpha)
        assertTrue(spec.middleScrimAlpha <= spec.bottomScrimAlpha)

        val footerAlpha = 0xD9 / 255f
        for (y in listOf(0.0f, 0.15f, 0.35f, 0.52f, 0.75f, 1.0f)) {
            val scrimAlpha = interpolateVerticalScrim(spec, y)
            val afterCover = compositeOverOpaque(opaqueColor(255, 255, 255), spec.coverAlpha, spec.baseColorArgb)
            val afterUniform = compositeOverOpaque(0xFF000000.toInt(), spec.uniformScrimAlpha, afterCover)
            val finalBackground = compositeOverOpaque(0xFF000000.toInt(), scrimAlpha, afterUniform)
            val footerForeground = compositeOverOpaque(0xFFFFFFFF.toInt(), footerAlpha, finalBackground)
            val contrast = wcagContrastRatio(footerForeground, finalBackground)
            assertTrue(contrast >= 4.5f, "Expected >= 4.5:1 for 0xD9 footer at y=$y, got $contrast")
        }
    }
}

private fun interpolateVerticalScrim(spec: PlayerArtworkBackgroundSpec, yFraction: Float): Float {
    val y = yFraction.coerceIn(0f, 1f)
    return if (y <= 0.52f) {
        val t = y / 0.52f
        spec.topScrimAlpha + (spec.middleScrimAlpha - spec.topScrimAlpha) * t
    } else {
        val t = (y - 0.52f) / (1f - 0.52f)
        spec.middleScrimAlpha + (spec.bottomScrimAlpha - spec.middleScrimAlpha) * t
    }
}

private fun opaqueColor(red: Int, green: Int, blue: Int): Int {
    return (0xFF shl 24) or
        (red.coerceIn(0, 255) shl 16) or
        (green.coerceIn(0, 255) shl 8) or
        blue.coerceIn(0, 255)
}

private fun colorHue(argb: Int): Float {
    val red = ((argb ushr 16) and 0xFF) / 255f
    val green = ((argb ushr 8) and 0xFF) / 255f
    val blue = (argb and 0xFF) / 255f
    val maxChannel = max(red, max(green, blue))
    val minChannel = min(red, min(green, blue))
    val delta = maxChannel - minChannel
    if (delta == 0f) return 0f
    return when (maxChannel) {
        red -> 60f * (((green - blue) / delta).positiveModulo(6f))
        green -> 60f * (((blue - red) / delta) + 2f)
        else -> 60f * (((red - green) / delta) + 4f)
    }
}

private fun colorLightness(argb: Int): Float {
    val red = ((argb ushr 16) and 0xFF) / 255f
    val green = ((argb ushr 8) and 0xFF) / 255f
    val blue = (argb and 0xFF) / 255f
    return (max(red, max(green, blue)) + min(red, min(green, blue))) / 2f
}

private fun hueDistance(first: Float, second: Float): Float {
    val diff = abs(first - second) % 360f
    return min(diff, 360f - diff)
}

private fun Float.positiveModulo(divisor: Float): Float {
    val remainder = this % divisor
    return if (remainder < 0f) remainder + divisor else remainder
}
