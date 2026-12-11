package top.iwesley.lyn.music.automotive.ui

import top.iwesley.lyn.music.*

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.PlatformCapabilities
import top.iwesley.lyn.music.core.model.PlatformDescriptor
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.platform.PlaybackBackgroundCacheKey
import top.iwesley.lyn.music.platform.PreparedPlaybackBackgroundState

class PlayerBackgroundArtworkLogicTest {
    @kotlin.test.BeforeTest
    fun selectFixtureLanguage() {
        top.iwesley.lyn.music.core.model.AppLanguageRuntime.update(top.iwesley.lyn.music.core.model.AppLanguage.SimplifiedChinese)
    }

    @Test
    fun `background artwork is hidden when platform does not support blur`() {
        assertFalse(
            shouldRenderPlaybackBackgroundArtwork(
                platform = testPlatform(supportsPlaybackBackgroundArtworkBlur = false),
                artworkLocator = "https://img.example.com/cover.jpg",
            ),
        )
    }

    @Test
    fun `background artwork is shown when platform supports blur and artwork exists`() {
        assertTrue(
            shouldRenderPlaybackBackgroundArtwork(
                platform = testPlatform(supportsPlaybackBackgroundArtworkBlur = true),
                artworkLocator = "https://img.example.com/cover.jpg",
            ),
        )
    }

    @Test
    fun `background artwork is hidden when artwork is missing`() {
        val platform = testPlatform(supportsPlaybackBackgroundArtworkBlur = true)

        assertFalse(shouldRenderPlaybackBackgroundArtwork(platform, null))
        assertFalse(shouldRenderPlaybackBackgroundArtwork(platform, ""))
        assertFalse(shouldRenderPlaybackBackgroundArtwork(platform, "   "))
    }

    @Test
    fun `platform capabilities support playback background blur by default`() {
        assertTrue(emptyCapabilities().supportsPlaybackBackgroundArtworkBlur)
    }

    @Test
    fun `automotive offline blurred background renders Ready even on legacy Android without live blur`() {
        val legacyCarHeadUnit = testPlatform(supportsPlaybackBackgroundArtworkBlur = false)
        assertFalse(shouldRenderPlaybackBackgroundArtwork(legacyCarHeadUnit, "/mnt/usb_storage/cover.jpg"))

        val bitmap = ImageBitmap(16, 16)
        val key = PlaybackBackgroundCacheKey("/mnt/usb_storage/cover.jpg", "4096:9", 0L)
        val rawSpec = PlayerArtworkBackgroundSpec(
            baseColorArgb = 0xFF1A1412.toInt(),
            fallbackPrimaryArgb = 0xFF281E1A.toInt(),
            fallbackSecondaryArgb = 0xFF201815.toInt(),
            uniformScrimAlpha = 0.16f,
            topScrimAlpha = 0.06f,
            middleScrimAlpha = 0.14f,
            bottomScrimAlpha = 0.42f,
        )
        val displayed = resolveAutomotiveDisplayedPlaybackBackground(
            previous = AutomotiveDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(key, bitmap, rawSpec),
        )

        val frame = assertNotNull(displayed.artworkFrame)
        assertEquals(key, frame.identity)
        assertSame(bitmap, frame.blurredBitmap)
        assertTrue(displayed.spec.uniformScrimAlpha >= 0.22f)
        assertTrue(displayed.spec.topScrimAlpha >= 0.10f)
        assertTrue(displayed.spec.middleScrimAlpha >= displayed.spec.topScrimAlpha)
        assertTrue(displayed.spec.bottomScrimAlpha >= displayed.spec.middleScrimAlpha)
    }

    @Test
    fun `automotive scrim floor preserves higher WCAG scrim values monotonically`() {
        val brightCoverSpec = PlayerArtworkBackgroundSpec(
            baseColorArgb = 0xFF202020.toInt(),
            fallbackPrimaryArgb = 0xFF262626.toInt(),
            fallbackSecondaryArgb = 0xFF222222.toInt(),
            uniformScrimAlpha = 0.30f,
            topScrimAlpha = 0.50f,
            middleScrimAlpha = 0.55f,
            bottomScrimAlpha = 0.65f,
        )
        val tuned = applyAutomotivePlaybackScrimFloor(brightCoverSpec)

        assertEquals(0.30f, tuned.uniformScrimAlpha)
        assertEquals(0.50f, tuned.topScrimAlpha)
        assertEquals(0.55f, tuned.middleScrimAlpha)
        assertEquals(0.65f, tuned.bottomScrimAlpha)
        assertTrue(tuned.topScrimAlpha <= tuned.middleScrimAlpha)
        assertTrue(tuned.middleScrimAlpha <= tuned.bottomScrimAlpha)
    }

    @Test
    fun `automotive background retains previous Ready frame during Loading and renders Fallback when missing`() {
        val firstBitmap = ImageBitmap(16, 16)
        val firstKey = PlaybackBackgroundCacheKey("/cache/cover.jpg", "1024:1", 0L)
        val first = resolveAutomotiveDisplayedPlaybackBackground(
            previous = AutomotiveDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(firstKey, firstBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )

        val duringLoading = resolveAutomotiveDisplayedPlaybackBackground(
            previous = first,
            incoming = PreparedPlaybackBackgroundState.Loading,
        )
        assertSame(first, duringLoading)

        val fallbackBitmap = ImageBitmap(16, 16)
        val fallback = resolveAutomotiveDisplayedPlaybackBackground(
            previous = duringLoading,
            incoming = PreparedPlaybackBackgroundState.Fallback(fallbackBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )
        val fallbackFrame = assertNotNull(fallback.artworkFrame)
        assertNotEquals(first.artworkFrame?.identity, fallbackFrame.identity)
        assertSame(fallbackBitmap, fallbackFrame.blurredBitmap)
    }

    private fun testPlatform(
        supportsPlaybackBackgroundArtworkBlur: Boolean,
    ): PlatformDescriptor = PlatformDescriptor(
        name = ANDROID_PLATFORM_NAME,
        capabilities = emptyCapabilities().copy(
            supportsPlaybackBackgroundArtworkBlur = supportsPlaybackBackgroundArtworkBlur,
        ),
    )

    private fun emptyCapabilities(): PlatformCapabilities = PlatformCapabilities(
        supportsLocalFolderImport = false,
        supportsSambaImport = false,
        supportsWebDavImport = false,
        supportsNavidromeImport = false,
        supportsSystemMediaControls = false,
    )
}
