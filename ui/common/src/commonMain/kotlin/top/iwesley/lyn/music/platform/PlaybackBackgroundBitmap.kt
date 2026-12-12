package top.iwesley.lyn.music.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec

sealed interface PreparedPlaybackBackgroundState {
    data object Loading : PreparedPlaybackBackgroundState

    data class Ready(
        val key: PlaybackBackgroundCacheKey,
        val blurredBitmap: ImageBitmap,
        val spec: PlayerArtworkBackgroundSpec,
        val nativeHandle: Any? = null,
        val lyricsShareSpec: PlayerArtworkBackgroundSpec = spec,
    ) : PreparedPlaybackBackgroundState

    data class Fallback(
        val blurredBitmap: ImageBitmap?,
        val spec: PlayerArtworkBackgroundSpec,
        val nativeHandle: Any? = null,
        val lyricsShareSpec: PlayerArtworkBackgroundSpec = spec,
    ) : PreparedPlaybackBackgroundState
}

@Composable
expect fun rememberPreparedPlaybackBackground(
    locator: String?,
    artworkCacheKey: String? = null,
    cacheRemote: Boolean = true,
    enabled: Boolean = true,
): PreparedPlaybackBackgroundState

@Composable
expect fun rememberPreparedPlaybackBackgroundForResolvedTarget(
    target: String?,
    targetVersion: String? = null,
    cacheVersion: Long = 0L,
    targetPending: Boolean = false,
    cacheRemote: Boolean = true,
    enabled: Boolean = true,
): PreparedPlaybackBackgroundState
