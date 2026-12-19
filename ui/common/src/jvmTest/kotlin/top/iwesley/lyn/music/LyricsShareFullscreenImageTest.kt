package top.iwesley.lyn.music

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap

@OptIn(ExperimentalComposeUiApi::class)
class LyricsShareFullscreenImageTest {
    @Test
    fun `preview is replaced by decoded PNG and stays visible during the next decode`() {
        val original = png(2048)
        val updated = png(1536)
        PreviewScene(original, updated).use { scene ->
            scene.cacheImage(original, 1024)
            scene.show(original)
            assertEquals(1024f, scene.widths.first())
            scene.awaitWidth(2048f)

            scene.show(updated)
            assertEquals(2048f, scene.widths.first())
            scene.awaitWidth(1536f)
            assertTrue(scene.widths.none { it == null })
        }
    }

    @Test
    fun `fullscreen prefers cached HD and forgets it when dismissed`() {
        val original = png(2048)
        val updated = png(1536)
        PreviewScene(original, updated).use { scene ->
            scene.cacheImage(original, 1024)
            scene.cacheImage(original, 2048)
            scene.show(original)
            assertEquals(2048f, scene.widths.first())
            assertEquals(2048f, scene.widths.last())

            // Dismiss while the cached image is still displayed, before changing the bytes.
            scene.show(null)
            scene.show(updated)
            assertNull(scene.widths.first())
            scene.awaitWidth(1536f)
        }
    }

    private fun png(width: Int): ByteArray = ByteArrayOutputStream().use { out ->
        check(ImageIO.write(BufferedImage(width, 32, BufferedImage.TYPE_INT_RGB), "png", out))
        out.toByteArray()
    }

    private class PreviewScene(vararg images: ByteArray) : AutoCloseable {
        private val cache = checkNotNull(SingletonImageLoader.get(PlatformContext.INSTANCE).memoryCache)
        private val keys = images.flatMap { listOf(key(it, 1024), key(it, 2048)) }
        private var bytes by mutableStateOf<ByteArray?>(null)
        private var displayedBytes: ByteArray? = null
        private lateinit var scene: ImageComposeScene
        private var frame = 0L
        val widths = mutableListOf<Float?>()

        init {
            keys.forEach { cache.remove(it) }
            SwingUtilities.invokeAndWait {
                scene = ImageComposeScene(1, 1) {
                    val current = bytes
                    val painter = current?.let { rememberLyricsShareFullscreenPainter(it, 2048) }
                    SideEffect {
                        if (displayedBytes !== current) widths.clear()
                        displayedBytes = current
                        if (current != null) widths += painter?.intrinsicSize?.width
                    }
                }
            }
        }

        private fun key(bytes: ByteArray, size: Int) =
            MemoryCache.Key("${bytes.artworkBytesCacheKeyPrefix()}:$size")

        fun cacheImage(bytes: ByteArray, size: Int) {
            val bitmap = Bitmap()
            check(bitmap.allocN32Pixels(size, 16))
            bitmap.setImmutable()
            cache[key(bytes, size)] = MemoryCache.Value(bitmap.asImage())
        }

        fun show(image: ByteArray?) {
            SwingUtilities.invokeAndWait { bytes = image }
            renderUntil { displayedBytes === image }
        }

        private fun render() {
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 16_666_667L).close()
        }

        fun awaitWidth(expected: Float) = renderUntil { widths.lastOrNull() == expected }

        private fun renderUntil(ready: () -> Boolean) = runBlocking {
            withTimeout(5_000) {
                while (!ready()) {
                    SwingUtilities.invokeAndWait { render() }
                    if (!ready()) delay(10)
                }
            }
        }

        override fun close() {
            SwingUtilities.invokeAndWait { scene.close() }
            keys.forEach { cache.remove(it) }
        }
    }
}
