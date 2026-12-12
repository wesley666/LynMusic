package top.iwesley.lyn.music

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import top.iwesley.lyn.music.core.model.ArtworkCacheResult
import top.iwesley.lyn.music.core.model.ArtworkCacheStore
import top.iwesley.lyn.music.core.model.ArtworkWritePolicy
import top.iwesley.lyn.music.core.model.compositeOverOpaque
import top.iwesley.lyn.music.core.model.argbRelativeLuminance
import top.iwesley.lyn.music.core.model.wcagContrastRatio
import top.iwesley.lyn.music.platform.JvmFloatBlurredBackground
import top.iwesley.lyn.music.platform.PlaybackBackgroundCacheKey
import top.iwesley.lyn.music.platform.PlaybackBackgroundLruCache
import top.iwesley.lyn.music.platform.createSkslDitherShaderOrNull
import top.iwesley.lyn.music.platform.drawPreparedPlaybackBackgroundWithFallback
import top.iwesley.lyn.music.platform.drawSkiaSinglePassComposite
import top.iwesley.lyn.music.platform.loadJvmArtworkBytes
import top.iwesley.lyn.music.platform.loadJvmArtworkBytesOrNull
import top.iwesley.lyn.music.platform.orientSkiaImageByEncodedOrigin
import top.iwesley.lyn.music.platform.prepareJvmBackgroundEntryFromBytes

class PlaybackBackgroundCacheTest {

    @Test
    fun `byte-budget LRU evicts least recently used entries and promotes hits`() {
        runBlocking {
            val cache = PlaybackBackgroundLruCache<PlaybackBackgroundCacheKey, ByteArray>(
                maxBytes = 300L,
                sizeOf = { it.size.toLong() },
            )
            val keyA = PlaybackBackgroundCacheKey("/music/a.jpg", "100:1", 0L)
            val keyB = PlaybackBackgroundCacheKey("/music/b.jpg", "100:2", 0L)
            val keyC = PlaybackBackgroundCacheKey("/music/c.jpg", "100:3", 0L)

            cache.put(keyA, ByteArray(150))
            cache.put(keyB, ByteArray(150))
            assertEquals(300L, cache.totalBytes())

            // Touch A so B becomes least recently used.
            assertNotNull(cache.get(keyA))
            cache.put(keyC, ByteArray(150))

            assertNotNull(cache.peek(keyA))
            assertNull(cache.peek(keyB))
            assertNotNull(cache.peek(keyC))
            assertEquals(300L, cache.totalBytes())
            assertEquals(2, cache.size())
        }
    }

    @Test
    fun `in-app cover replacement increments ArtworkCacheStore version and invalidates previous cache key`() {
        runBlocking {
            val versionStore = TestVersionedArtworkCacheStore()
            val cache = PlaybackBackgroundLruCache<PlaybackBackgroundCacheKey, String>(
                maxBytes = 1024L,
                sizeOf = { it.length.toLong() },
            )
            val keyBefore = PlaybackBackgroundCacheKey(
                target = "/cache/cover.jpg",
                targetVersion = "4096:1700000000",
                cacheVersion = versionStore.observeVersion("track:1").first(),
            )
            cache.put(keyBefore, "old-cover")
            assertEquals("old-cover", cache.peek(keyBefore))

            // Simulate replacing the cover inside the app at the same path.
            versionStore.cache(
                locator = "/cache/cover.jpg",
                cacheKey = "track:1",
                policy = ArtworkWritePolicy.Replace,
            )
            val keyAfter = PlaybackBackgroundCacheKey(
                target = "/cache/cover.jpg",
                targetVersion = "4096:1700000000",
                cacheVersion = versionStore.observeVersion("track:1").first(),
            )
            assertNotEquals(keyBefore, keyAfter)
            assertNull(cache.peek(keyAfter))
        }
    }

    @Test
    fun `loadJvmArtworkBytesOrNull returns null on missing artwork without falling back to default cover`() {
        runBlocking {
            val missingPath = "/non-existent-lyn-music-artwork-path-123456.jpg"
            assertNull(loadJvmArtworkBytesOrNull(missingPath, cacheRemote = false))
            assertNotNull(loadJvmArtworkBytes(missingPath, cacheRemote = false))
        }
    }

    @Test
    fun `prepareJvmBackgroundEntryFromBytes produces blurred bitmap and WCAG compliant spec for white PNG`() {
        val pngBytes = createSolidPngBytes(width = 256, height = 256, rgb = 0xFFFFFF)
        val entry = assertNotNull(prepareJvmBackgroundEntryFromBytes(pngBytes, maxSizePx = ArtworkDecodeSize.BackgroundBlur))

        assertEquals(ArtworkDecodeSize.BackgroundBlur, entry.blurredBitmap.width)
        assertEquals(ArtworkDecodeSize.BackgroundBlur, entry.blurredBitmap.height)
        assertEquals(ArtworkDecodeSize.BackgroundBlur.toLong() * ArtworkDecodeSize.BackgroundBlur.toLong() * 12L, entry.sizeBytes)
        assertTrue(entry.nativeHandle is JvmFloatBlurredBackground)
        assertTrue(argbRelativeLuminance(entry.spec.baseColorArgb) <= 0.105f)

        val bgTop = compositeOverOpaque(
            0xFF000000.toInt(),
            entry.spec.topScrimAlpha,
            compositeOverOpaque(
                0xFF000000.toInt(),
                entry.spec.uniformScrimAlpha,
                compositeOverOpaque(0xFFFFFFFF.toInt(), entry.spec.coverAlpha, entry.spec.baseColorArgb),
            ),
        )
        assertTrue(wcagContrastRatio(compositeOverOpaque(0xFFFFFFFF.toInt(), 0.88f, bgTop), bgTop) >= 4.5f)
    }

    @Test
    fun `prepareJvmBackgroundEntryFromBytes returns null on valid header PNG with corrupt IDAT pixel data`() {
        val validPng = createSolidPngBytes(width = 128, height = 128, rgb = 0x3399CC)
        val idatMarker = "IDAT".encodeToByteArray()
        val idatIndex = (0..(validPng.size - idatMarker.size)).first { offset ->
            idatMarker.indices.all { j -> validPng[offset + j] == idatMarker[j] }
        }
        val corruptPng = validPng.copyOf()
        for (i in idatIndex + 4 until minOf(corruptPng.size - 16, idatIndex + 48)) {
            corruptPng[i] = (corruptPng[i].toInt() xor 0xFF).toByte()
        }

        assertNull(prepareJvmBackgroundEntryFromBytes(corruptPng, maxSizePx = ArtworkDecodeSize.BackgroundBlur))
    }

    @Test
    fun `orientSkiaImageByEncodedOrigin rotates and swaps dimensions without re-decoding`() {
        // 4x2 source: top-left pixel (0,0) = Red, rest = Blue.
        val sourceImage = Bitmap().use { bmp ->
            assertTrue(bmp.allocN32Pixels(4, 2))
            Canvas(bmp).use { canvas ->
                canvas.clear(0xFF0000FF.toInt())
                Paint().apply { color = 0xFFFF0000.toInt() }.use { red ->
                    canvas.drawRect(Rect.makeXYWH(0f, 0f, 1f, 1f), red)
                }
            }
            bmp.setImmutable()
            Image.makeFromBitmap(bmp)
        }
        sourceImage.use { raw ->
            // RIGHT_TOP (90 CW): 4x2 -> 2x4, (0,0) moves to top-right (1,0).
            orientSkiaImageByEncodedOrigin(raw, EncodedOrigin.RIGHT_TOP).use { rotated ->
                assertEquals(2, rotated.width)
                assertEquals(4, rotated.height)
                val map = rotated.toComposeImageBitmap().toPixelMap()
                assertTrue(map[1, 0].red > 0.9f && map[1, 0].blue < 0.1f)
                assertTrue(map[0, 0].blue > 0.9f)
            }
            // LEFT_BOTTOM (270 CW / 90 CCW): 4x2 -> 2x4, (0,0) moves to bottom-left (0,3).
            orientSkiaImageByEncodedOrigin(raw, EncodedOrigin.LEFT_BOTTOM).use { rotated ->
                assertEquals(2, rotated.width)
                assertEquals(4, rotated.height)
                val map = rotated.toComposeImageBitmap().toPixelMap()
                assertTrue(map[0, 3].red > 0.9f && map[0, 3].blue < 0.1f)
                assertTrue(map[0, 0].blue > 0.9f)
            }
        }
    }

    @Test
    fun `jvm native SkSL 1-to-1 screen-space dither shader actually flips plus and minus 1 LSB on 8-bit midtone surface`() {
        val shader = assertNotNull(createSkslDitherShaderOrNull())
        try {
            val size = 64
            Bitmap().use { bitmap ->
                assertTrue(bitmap.allocN32Pixels(size, size))
                Canvas(bitmap).use { canvas ->
                    // Flat midtone gray (RGB 90, 90, 90)
                    canvas.clear(0xFF5A5A5A.toInt())
                    Paint().use { paint ->
                        paint.shader = shader
                        canvas.drawRect(Rect.makeWH(size.toFloat(), size.toFloat()), paint)
                    }
                }
                val pixelMap = Image.makeFromBitmap(bitmap).use { it.toComposeImageBitmap() }.toPixelMap()
                var below = 0
                var equal = 0
                var above = 0
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        val r = (pixelMap[x, y].red * 255f).roundToInt()
                        when {
                            r < 90 -> below++
                            r > 90 -> above++
                            else -> equal++
                        }
                    }
                }
                assertTrue(below > 200, "Expected meaningful -1 LSB dither pixels, got below=$below equal=$equal above=$above")
                assertTrue(above > 200, "Expected meaningful +1 LSB dither pixels, got below=$below equal=$equal above=$above")
            }
        } finally {
            shader.close()
        }
    }

    @Test
    fun `prepareJvmBackgroundEntryFromBytes defaults to 384px RGBA_F16 Skia Gaussian blur`() {
        val pngBytes = createSolidPngBytes(width = 512, height = 512, rgb = 0x8A5B32)
        val entry = assertNotNull(prepareJvmBackgroundEntryFromBytes(pngBytes))

        assertEquals(384, entry.blurredBitmap.width)
        assertEquals(384, entry.blurredBitmap.height)
        assertEquals(384L * 384L * 12L, entry.sizeBytes)
        assertTrue(entry.nativeHandle is JvmFloatBlurredBackground)
    }

    @Test
    fun `single-pass F16 SkSL composite aligns crop accurately and dithers dark white-halo smoothly`() {
        // 1. Verify crop alignment with red-left / blue-right cover
        val splitBytes = createSplitPngBytes(width = 256, height = 256, leftRgb = 0xE03030, rightRgb = 0x3050E0)
        val splitEntry = assertNotNull(prepareJvmBackgroundEntryFromBytes(splitBytes))
        val splitF16 = assertNotNull(splitEntry.nativeHandle as? JvmFloatBlurredBackground)

        Bitmap().use { canvasBitmap ->
            assertTrue(canvasBitmap.allocN32Pixels(240, 150))
            Canvas(canvasBitmap).use { canvas ->
                assertTrue(
                    drawSkiaSinglePassComposite(
                        canvas = canvas,
                        width = 240f,
                        height = 150f,
                        f16Image = splitF16.f16Image,
                        imgWidth = splitF16.width.toFloat(),
                        imgHeight = splitF16.height.toFloat(),
                        baseColor = Color(splitEntry.spec.baseColorArgb),
                        coverAlpha = splitEntry.spec.coverAlpha,
                        artworkScale = 1.04f,
                        uniformScrimAlpha = splitEntry.spec.uniformScrimAlpha,
                        topScrimAlpha = splitEntry.spec.topScrimAlpha,
                        middleScrimAlpha = splitEntry.spec.middleScrimAlpha,
                        bottomScrimAlpha = splitEntry.spec.bottomScrimAlpha,
                    ),
                )
            }
            val pm = Image.makeFromBitmap(canvasBitmap).use { it.toComposeImageBitmap() }.toPixelMap()
            val leftColor = pm[24, 75]
            val rightColor = pm[216, 75]
            assertTrue(leftColor.red > leftColor.blue, "Expected red-dominant left side, got $leftColor")
            assertTrue(rightColor.blue > rightColor.red, "Expected blue-dominant right side, got $rightColor")
        }

        // 2. Verify dark cover with bright white center spot produces smooth pre-quantization dithered halo
        val haloBytes = createCenterSpotPngBytes(width = 256, height = 256)
        val haloEntry = assertNotNull(prepareJvmBackgroundEntryFromBytes(haloBytes))
        val haloF16 = assertNotNull(haloEntry.nativeHandle as? JvmFloatBlurredBackground)

        Bitmap().use { canvasBitmap ->
            assertTrue(canvasBitmap.allocN32Pixels(320, 200))
            Canvas(canvasBitmap).use { canvas ->
                assertTrue(
                    drawSkiaSinglePassComposite(
                        canvas = canvas,
                        width = 320f,
                        height = 200f,
                        f16Image = haloF16.f16Image,
                        imgWidth = haloF16.width.toFloat(),
                        imgHeight = haloF16.height.toFloat(),
                        baseColor = Color(haloEntry.spec.baseColorArgb),
                        coverAlpha = haloEntry.spec.coverAlpha,
                        artworkScale = 1.04f,
                        uniformScrimAlpha = haloEntry.spec.uniformScrimAlpha,
                        topScrimAlpha = haloEntry.spec.topScrimAlpha,
                        middleScrimAlpha = haloEntry.spec.middleScrimAlpha,
                        bottomScrimAlpha = haloEntry.spec.bottomScrimAlpha,
                    ),
                )
            }
            val pm = Image.makeFromBitmap(canvasBitmap).use { it.toComposeImageBitmap() }.toPixelMap()
            val centerLum = pm[160, 100].red
            val edgeLum = pm[16, 100].red
            assertTrue(centerLum > edgeLum + 0.1f, "Expected bright halo center ($centerLum) > dark edge ($edgeLum)")

            // In the mid-halo slope, adjacent pixels should show subtle +/-1 LSB pre-quantization dithering
            var nonZeroDiffs = 0
            for (y in 85..115) {
                for (x in 110..150) {
                    val a = (pm[x, y].red * 255f).roundToInt()
                    val b = (pm[x + 1, y].red * 255f).roundToInt()
                    if (a != b) nonZeroDiffs++
                }
            }
            assertTrue(nonZeroDiffs > 300, "Expected smooth pre-quantization dithering across halo slope, got $nonZeroDiffs")
        }
    }

    @Test
    fun `drawPreparedPlaybackBackgroundWithFallback renders cover and scrim when single-pass shader returns false`() {
        val redCoverBytes = createSolidPngBytes(width = 128, height = 128, rgb = 0xE83030)
        val entry = assertNotNull(prepareJvmBackgroundEntryFromBytes(redCoverBytes, maxSizePx = 128))
        val targetBitmap = ImageBitmap(120, 120)
        val composeCanvas = ComposeCanvas(targetBitmap)

        // Pass nativeHandle = null so single-pass returns false and fallback must draw the red cover + scrim.
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = composeCanvas,
            size = Size(120f, 120f),
        ) {
            drawPreparedPlaybackBackgroundWithFallback(
                blurredBitmap = entry.blurredBitmap,
                nativeHandle = null,
                baseColor = Color(0xFF101018),
                coverAlpha = 0.78f,
                artworkScale = 1.04f,
                uniformScrimAlpha = 0.18f,
                topScrimAlpha = 0.08f,
                middleScrimAlpha = 0.18f,
                bottomScrimAlpha = 0.52f,
            )
        }

        val pm = targetBitmap.toPixelMap()
        val topCenter = pm[60, 12]
        val bottomCenter = pm[60, 108]
        // Red cover was actually drawn (strongly red-dominant, not blank dark blue baseColor).
        assertTrue(topCenter.red > topCenter.blue + 0.25f, "Expected fallback to render red cover, got $topCenter")
        // Vertical scrim was actually drawn (bottom darker than top).
        assertTrue(bottomCenter.red < topCenter.red * 0.75f, "Expected vertical scrim darker at bottom: top=$topCenter bottom=$bottomCenter")
    }

    private fun createSplitPngBytes(width: Int, height: Int, leftRgb: Int, rightRgb: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val left = (0xFF shl 24) or (leftRgb and 0x00FFFFFF)
        val right = (0xFF shl 24) or (rightRgb and 0x00FFFFFF)
        for (y in 0 until height) {
            for (x in 0 until width) {
                image.setRGB(x, y, if (x < width / 2) left else right)
            }
        }
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "png", out)
            out.toByteArray()
        }
    }

    private fun createCenterSpotPngBytes(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val cx = width / 2
        val cy = height / 2
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = x - cx
                val dy = y - cy
                val argb = if (dx * dx + dy * dy < 32 * 32) 0xFFFFFFFF.toInt() else 0xFF0A0A0C.toInt()
                image.setRGB(x, y, argb)
            }
        }
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "png", out)
            out.toByteArray()
        }
    }

    private fun createSolidPngBytes(width: Int, height: Int, rgb: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val argb = (0xFF shl 24) or (rgb and 0x00FFFFFF)
        for (y in 0 until height) {
            for (x in 0 until width) {
                image.setRGB(x, y, argb)
            }
        }
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "png", out)
            out.toByteArray()
        }
    }

    private class TestVersionedArtworkCacheStore : ArtworkCacheStore {
        private val versions = mutableMapOf<String, MutableStateFlow<Long>>()

        override suspend fun cache(
            locator: String,
            cacheKey: String,
            policy: ArtworkWritePolicy,
        ): ArtworkCacheResult {
            val flow = versions.getOrPut(cacheKey) { MutableStateFlow(0L) }
            val replaced = policy == ArtworkWritePolicy.Replace
            if (replaced) {
                flow.value += 1L
            }
            return ArtworkCacheResult(locator = locator, changed = replaced)
        }

        override fun observeVersion(cacheKey: String): Flow<Long> =
            versions.getOrPut(cacheKey) { MutableStateFlow(0L) }
    }
}
