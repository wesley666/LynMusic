package top.iwesley.lyn.music.tv

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.platform.PlaybackBackgroundCacheKey
import top.iwesley.lyn.music.platform.PreparedPlaybackBackgroundState

class TvPlaybackBackgroundLogicTest {
    @Test
    fun tvReadyBackgroundAppliesLivingRoomScrimFloorMonotonically() {
        val bitmap = FakeTvImageBitmap()
        val key = PlaybackBackgroundCacheKey("/cache/tv-cover.jpg", "4096:1", 2L)
        val rawSpec = PlayerArtworkBackgroundSpec(
            baseColorArgb = 0xFF161A24.toInt(),
            fallbackPrimaryArgb = 0xFF202838.toInt(),
            fallbackSecondaryArgb = 0xFF1A2230.toInt(),
            uniformScrimAlpha = 0.16f,
            topScrimAlpha = 0.06f,
            middleScrimAlpha = 0.12f,
            bottomScrimAlpha = 0.44f,
        )
        val displayed = resolveTvDisplayedPlaybackBackground(
            previous = TvDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(key, bitmap, rawSpec),
        )

        val frame = assertNotNull(displayed.artworkFrame)
        assertEquals(key, frame.identity)
        assertSame(bitmap, frame.blurredBitmap)
        assertTrue(displayed.spec.uniformScrimAlpha >= 0.24f)
        assertTrue(displayed.spec.topScrimAlpha >= 0.14f)
        assertTrue(displayed.spec.middleScrimAlpha >= 0.22f)
        assertTrue(displayed.spec.bottomScrimAlpha >= 0.56f)
        assertTrue(displayed.spec.topScrimAlpha <= displayed.spec.middleScrimAlpha)
        assertTrue(displayed.spec.middleScrimAlpha <= displayed.spec.bottomScrimAlpha)
    }

    @Test
    fun tvScrimFloorPreservesHigherWcagScrimForBrightCovers() {
        val brightSpec = PlayerArtworkBackgroundSpec(
            baseColorArgb = 0xFF202020.toInt(),
            fallbackPrimaryArgb = 0xFF262626.toInt(),
            fallbackSecondaryArgb = 0xFF222222.toInt(),
            uniformScrimAlpha = 0.32f,
            topScrimAlpha = 0.52f,
            middleScrimAlpha = 0.58f,
            bottomScrimAlpha = 0.68f,
        )
        val tuned = applyTvPlaybackScrimFloor(brightSpec)

        assertEquals(0.32f, tuned.uniformScrimAlpha)
        assertEquals(0.52f, tuned.topScrimAlpha)
        assertEquals(0.58f, tuned.middleScrimAlpha)
        assertEquals(0.68f, tuned.bottomScrimAlpha)
    }

    @Test
    fun tvBackgroundRetainsPreviousFrameDuringLoadingAndTransitionsToFallback() {
        val firstBitmap = FakeTvImageBitmap()
        val firstKey = PlaybackBackgroundCacheKey("https://example.com/a.jpg", null, 0L)
        val first = resolveTvDisplayedPlaybackBackground(
            previous = TvDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(firstKey, firstBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )

        val duringLoading = resolveTvDisplayedPlaybackBackground(
            previous = first,
            incoming = PreparedPlaybackBackgroundState.Loading,
        )
        assertSame(first, duringLoading)

        val fallbackBitmap = FakeTvImageBitmap()
        val fallback = resolveTvDisplayedPlaybackBackground(
            previous = duringLoading,
            incoming = PreparedPlaybackBackgroundState.Fallback(fallbackBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )
        val fallbackFrame = assertNotNull(fallback.artworkFrame)
        assertNotEquals(first.artworkFrame?.identity, fallbackFrame.identity)
        assertSame(fallbackBitmap, fallbackFrame.blurredBitmap)
    }

    @Test
    fun tvTargetPendingOnlyWaitsWhenArtworkLocatorExists() {
        val emptyToken = TvPlayerArtworkRequestToken(cacheKey = null, artworkLocator = null, cacheVersion = 0L)
        val validToken = TvPlayerArtworkRequestToken(cacheKey = "track-1", artworkLocator = "/music/a.jpg", cacheVersion = 1L)
        val matchingResolution = TvPlayerArtworkResolution(
            requestToken = validToken,
            target = "/cache/a.jpg",
            targetVersion = "2048:10",
        )

        assertFalse((null as TvPlayerArtworkResolution?).isPendingFor(emptyToken))
        assertTrue((null as TvPlayerArtworkResolution?).isPendingFor(validToken))
        assertFalse(matchingResolution.isPendingFor(validToken))
        assertEquals("2048:10", matchingResolution.targetVersionFor(validToken))
    }

    private class FakeTvImageBitmap : ImageBitmap {
        override val width: Int = 16
        override val height: Int = 16
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = true

        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int,
        ) = Unit

        override fun prepareToDraw() = Unit
    }
}
