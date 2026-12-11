package top.iwesley.lyn.music.mobile.ui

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
    fun `mobile offline blurred background renders Ready even when live blur capability is false`() {
        val legacyAndroidPlatform = testPlatform(supportsPlaybackBackgroundArtworkBlur = false)
        assertFalse(shouldRenderPlaybackBackgroundArtwork(legacyAndroidPlatform, "/storage/music/cover.jpg"))

        val bitmap = ImageBitmap(16, 16)
        val key = PlaybackBackgroundCacheKey("/storage/music/cover.jpg", "1024:1", 0L)
        val spec = PlayerArtworkBackgroundSpec(
            baseColorArgb = 0xFF1A1014.toInt(),
            fallbackPrimaryArgb = 0xFF281820.toInt(),
            fallbackSecondaryArgb = 0xFF20141A.toInt(),
        )
        val displayed = resolveMobileDisplayedPlaybackBackground(
            previous = MobileDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(key, bitmap, spec),
        )

        val frame = assertNotNull(displayed.artworkFrame)
        assertEquals(key, frame.identity)
        assertSame(bitmap, frame.blurredBitmap)
        assertEquals(spec, displayed.spec)
    }

    @Test
    fun `mobile background retains previous Ready frame during Loading and transitions on cover replacement`() {
        val firstBitmap = ImageBitmap(16, 16)
        val firstKey = PlaybackBackgroundCacheKey("/cache/cover.jpg", "1024:1", 0L)
        val first = resolveMobileDisplayedPlaybackBackground(
            previous = MobileDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Ready(firstKey, firstBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )

        val duringLoading = resolveMobileDisplayedPlaybackBackground(
            previous = first,
            incoming = PreparedPlaybackBackgroundState.Loading,
        )
        assertSame(first, duringLoading)

        val secondBitmap = ImageBitmap(16, 16)
        val replacedKey = PlaybackBackgroundCacheKey("/cache/cover.jpg", "1024:1", 1L)
        val afterReplace = resolveMobileDisplayedPlaybackBackground(
            previous = duringLoading,
            incoming = PreparedPlaybackBackgroundState.Ready(replacedKey, secondBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )
        assertNotEquals(first.artworkFrame?.identity, afterReplace.artworkFrame?.identity)
        assertSame(secondBitmap, afterReplace.artworkFrame?.blurredBitmap)
    }

    @Test
    fun `mobile background renders Fallback blurred cover when artwork is missing`() {
        val fallbackBitmap = ImageBitmap(16, 16)
        val displayed = resolveMobileDisplayedPlaybackBackground(
            previous = MobileDisplayedPlaybackBackground.Initial,
            incoming = PreparedPlaybackBackgroundState.Fallback(fallbackBitmap, DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )

        val frame = assertNotNull(displayed.artworkFrame)
        assertSame(fallbackBitmap, frame.blurredBitmap)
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
