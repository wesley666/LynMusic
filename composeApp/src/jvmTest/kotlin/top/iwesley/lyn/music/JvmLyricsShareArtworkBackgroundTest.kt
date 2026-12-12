package top.iwesley.lyn.music

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.writeBytes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import top.iwesley.lyn.music.core.model.LyricsShareArtworkTintSpec
import top.iwesley.lyn.music.core.model.LyricsShareCardModel
import top.iwesley.lyn.music.core.model.LyricsShareTemplate
import top.iwesley.lyn.music.core.model.PlaybackArtworkBackgroundPalette
import top.iwesley.lyn.music.platform.JvmLyricsSharePlatformService

class JvmLyricsShareArtworkBackgroundTest {

    private val service = JvmLyricsSharePlatformService()

    @Test
    fun `short card with pure white cover meets WCAG 4_5 for 0xD9 footer text`() {
        val whiteCoverUri = writeSolidCoverPng(Color.WHITE, size = 256)
        val pngBytes = renderArtworkTint(
            artworkLocator = whiteCoverUri,
            lyricsLines = listOf("短句"),
        )
        val rendered = ImageIO.read(ByteArrayInputStream(pngBytes))
        assertEquals(LyricsShareArtworkTintSpec.IMAGE_WIDTH_PX, rendered.width)

        // Sample clean background strip along right margin (free of text & foreground cover) across full card height.
        val sampleX = rendered.width - 36
        var minContrast = Double.POSITIVE_INFINITY
        for (y in 40 until rendered.height - 40 step 16) {
            val bgRgb = rendered.getRGB(sampleX, y)
            val contrast = contrastRatioForFooterWhite(bgRgb)
            minContrast = min(minContrast, contrast)
        }
        assertTrue(
            minContrast >= 4.5,
            "Expected >= 4.5:1 contrast for 0xD9 footer white across pure-white cover card, got $minContrast",
        )
    }

    @Test
    fun `explicit light override palette still meets WCAG 4_5 for 0xD9 footer text`() {
        val whiteCoverUri = writeSolidCoverPng(Color.WHITE, size = 256)
        val pngBytes = renderArtworkTint(
            artworkLocator = whiteCoverUri,
            lyricsLines = listOf("短句"),
            palette = PlaybackArtworkBackgroundPalette(
                baseColorArgb = 0xFFFFFFFF.toInt(),
                primaryColorArgb = 0xFFFFFFFF.toInt(),
                secondaryColorArgb = 0xFFF5F5F5.toInt(),
                tertiaryColorArgb = 0xFFEEEEEE.toInt(),
            ),
        )
        val rendered = ImageIO.read(ByteArrayInputStream(pngBytes))
        val sampleX = rendered.width - 36
        var minContrast = Double.POSITIVE_INFINITY
        for (y in 40 until rendered.height - 40 step 16) {
            val contrast = contrastRatioForFooterWhite(rendered.getRGB(sampleX, y))
            minContrast = min(minContrast, contrast)
        }
        assertTrue(
            minContrast >= 4.5,
            "Expected >= 4.5:1 contrast even with pure-white override palette, got $minContrast",
        )
    }

    @Test
    fun `dark cover with white spot shows 1 to 1 physical pixel dithering without 2x2 blocks`() {
        val coverPath = Files.createTempFile("lynmusic-dither-cover-", ".png")
        coverPath.toFile().deleteOnExit()
        val img = BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 256) {
            for (x in 0 until 256) {
                val dx = x - 128
                val dy = y - 128
                val isSpot = dx * dx + dy * dy <= 36 * 36
                img.setRGB(x, y, if (isSpot) 0xFFFFFFFF.toInt() else 0xFF10131A.toInt())
            }
        }
        ImageIO.write(img, "png", coverPath.toFile())

        val pngBytes = renderArtworkTint(
            artworkLocator = coverPath.toUri().toString(),
            lyricsLines = listOf("一", "二"),
        )
        val rendered = ImageIO.read(ByteArrayInputStream(pngBytes))

        // Inspect physical 2x2 pixel blocks in the smooth right-side gradient area (away from text/artwork).
        var blocksWithInternalDifference = 0
        var totalBlocks = 0
        val startX = rendered.width - 140
        val endX = rendered.width - 20
        val startY = rendered.height / 3
        val endY = (rendered.height * 2) / 3
        var y = startY
        while (y + 1 < endY) {
            var x = startX
            while (x + 1 < endX) {
                val p00 = rendered.getRGB(x, y) and 0xFFFFFF
                val p10 = rendered.getRGB(x + 1, y) and 0xFFFFFF
                val p01 = rendered.getRGB(x, y + 1) and 0xFFFFFF
                val p11 = rendered.getRGB(x + 1, y + 1) and 0xFFFFFF
                if (p00 != p10 || p00 != p01 || p00 != p11) {
                    blocksWithInternalDifference++
                }
                totalBlocks++
                x += 2
            }
            y += 2
        }
        assertTrue(totalBlocks > 100)
        assertTrue(
            blocksWithInternalDifference > totalBlocks / 5,
            "Expected 1:1 physical pixel dithering (differences inside 2x2 blocks), got $blocksWithInternalDifference / $totalBlocks",
        )
    }

    @Test
    fun `split red-left blue-right cover aligns horizontally across tall card`() {
        val coverPath = Files.createTempFile("lynmusic-split-cover-", ".png")
        coverPath.toFile().deleteOnExit()
        val img = BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 256) {
            for (x in 0 until 256) {
                img.setRGB(x, y, if (x < 128) 0xFFDD2222.toInt() else 0xFF2244DD.toInt())
            }
        }
        ImageIO.write(img, "png", coverPath.toFile())

        val pngBytes = renderArtworkTint(
            artworkLocator = coverPath.toUri().toString(),
            lyricsLines = List(6) { "第 ${it + 1} 行测试歌词内容" },
        )
        val rendered = ImageIO.read(ByteArrayInputStream(pngBytes))
        val sampleY = rendered.height / 2
        val leftRgb = rendered.getRGB(24, sampleY)
        val rightRgb = rendered.getRGB(rendered.width - 24, sampleY)
        val leftRed = (leftRgb ushr 16) and 0xFF
        val leftBlue = leftRgb and 0xFF
        val rightRed = (rightRgb ushr 16) and 0xFF
        val rightBlue = rightRgb and 0xFF

        assertTrue(leftRed > leftBlue + 10, "Expected left edge to be warmer/redder: R=$leftRed B=$leftBlue")
        assertTrue(rightBlue > rightRed + 10, "Expected right edge to be cooler/bluer: R=$rightRed B=$rightBlue")
    }

    @Test
    fun `corrupt header PNG falls back to bundled default cover on artwork tint template`() {
        val expectedDefault = renderArtworkTint(artworkLocator = null, lyricsLines = listOf("坏头图测试"))
        val badHeaderPath = Files.createTempFile("lynmusic-bad-header-", ".png")
        badHeaderPath.toFile().deleteOnExit()
        // Valid PNG signature + IEND trailer so isCompleteArtworkPayload passes, but corrupt IHDR body.
        val bytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
        badHeaderPath.writeBytes(bytes)

        val actual = renderArtworkTint(
            artworkLocator = badHeaderPath.toUri().toString(),
            lyricsLines = listOf("坏头图测试"),
        )
        assertContentEquals(expectedDefault, actual)
    }

    @Test
    fun `valid header PNG with corrupt IDAT pixel data falls back to bundled default cover on artwork tint template`() {
        val expectedDefault = renderArtworkTint(artworkLocator = null, lyricsLines = listOf("坏像素测试"))
        val validPath = writeSolidCoverPng(Color(0x33, 0x99, 0xCC), size = 128)
        val validBytes = Files.readAllBytes(Path.of(java.net.URI(validPath)))

        // Corrupt bytes inside the IDAT chunk payload while preserving PNG header and IEND trailer.
        val idatIndex = findAsciiSequence(validBytes, "IDAT")
        assertTrue(idatIndex > 8, "Expected IDAT chunk in encoded PNG")
        val corruptBytes = validBytes.copyOf()
        for (i in idatIndex + 4 until min(corruptBytes.size - 16, idatIndex + 48)) {
            corruptBytes[i] = (corruptBytes[i].toInt() xor 0xFF).toByte()
        }
        val corruptPath = Files.createTempFile("lynmusic-corrupt-idat-", ".png")
        corruptPath.toFile().deleteOnExit()
        corruptPath.writeBytes(corruptBytes)

        val actual = renderArtworkTint(
            artworkLocator = corruptPath.toUri().toString(),
            lyricsLines = listOf("坏像素测试"),
        )
        assertContentEquals(expectedDefault, actual)
    }

    private fun renderArtworkTint(
        artworkLocator: String?,
        lyricsLines: List<String>,
        palette: PlaybackArtworkBackgroundPalette? = null,
    ): ByteArray {
        return runBlocking {
            service.buildPreview(
                LyricsShareCardModel(
                    title = "测试歌曲",
                    artistName = "LynMusic",
                    artworkLocator = artworkLocator,
                    template = LyricsShareTemplate.ARTWORK_TINT,
                    artworkBackgroundPalette = palette,
                    lyricsLines = lyricsLines,
                ),
            ).getOrThrow()
        }
    }

    private fun writeSolidCoverPng(color: Color, size: Int): String {
        val path = Files.createTempFile("lynmusic-solid-cover-", ".png")
        path.toFile().deleteOnExit()
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = color
        g.fillRect(0, 0, size, size)
        g.dispose()
        ImageIO.write(img, "png", path.toFile())
        return path.toUri().toString()
    }

    private fun contrastRatioForFooterWhite(bgRgb: Int): Double {
        val bgR = ((bgRgb ushr 16) and 0xFF) / 255.0
        val bgG = ((bgRgb ushr 8) and 0xFF) / 255.0
        val bgB = (bgRgb and 0xFF) / 255.0
        val alpha = 0xD9 / 255.0
        val fgR = alpha * 1.0 + (1.0 - alpha) * bgR
        val fgG = alpha * 1.0 + (1.0 - alpha) * bgG
        val fgB = alpha * 1.0 + (1.0 - alpha) * bgB
        val lFg = relativeLuminance(fgR, fgG, fgB)
        val lBg = relativeLuminance(bgR, bgG, bgB)
        val lighter = max(lFg, lBg)
        val darker = min(lFg, lBg)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(r: Double, g: Double, b: Double): Double {
        fun linear(c: Double): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
    }

    private fun findAsciiSequence(bytes: ByteArray, needle: String): Int {
        val target = needle.encodeToByteArray()
        outer@ for (i in 0..(bytes.size - target.size)) {
            for (j in target.indices) {
                if (bytes[i + j] != target[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
