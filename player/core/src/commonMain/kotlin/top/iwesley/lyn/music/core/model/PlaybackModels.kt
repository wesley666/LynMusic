package top.iwesley.lyn.music.core.model

import top.iwesley.lyn.music.resources.*

import kotlinx.coroutines.flow.StateFlow

val PLAYBACK_SPEED_PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

fun formatPlaybackSpeed(speed: Float): String = speed.toString().removeSuffix(".0") + "×"

enum class PlaybackMode {
    ORDER,
    SHUFFLE,
    REPEAT_ONE,
}

data class PlaybackSnapshot(
    val queue: List<Track> = emptyList(),
    val orderedQueue: List<Track> = queue,
    val currentIndex: Int = -1,
    val mode: PlaybackMode = PlaybackMode.ORDER,
    val isHydratingPlayback: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = false,
    val volume: Float = 1f,
    val metadataTitle: String? = null,
    val metadataArtistName: String? = null,
    val metadataAlbumTitle: String? = null,
    val metadataArtworkLocator: String? = null,
    val currentNavidromeAudioQuality: NavidromeAudioQuality? = null,
    val currentPlaybackAudioFormat: PlaybackAudioFormat? = null,
    val errorMessage: String? = null,
    val errorText: UiText? = null,
    val playbackSpeed: Float = 1f,
) {
    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    val currentDisplayTitle: String
        get() = metadataTitle
            ?.takeIf(::isUsablePlaybackMetadataTitle)
            ?: currentTrack?.title.orEmpty()

    val currentDisplayArtistName: String?
        get() = metadataArtistName?.takeIf { it.isNotBlank() } ?: currentTrack?.artistName

    val currentDisplayAlbumTitle: String?
        get() = metadataAlbumTitle?.takeIf { it.isNotBlank() } ?: currentTrack?.albumTitle

    val currentDisplayArtworkLocator: String?
        get() = metadataArtworkLocator?.takeIf { it.isNotBlank() } ?: currentTrack?.artworkLocator
}

private fun isUsablePlaybackMetadataTitle(title: String): Boolean {
    val normalized = title.trim()
    if (normalized.isBlank()) return false
    val lowercase = normalized.lowercase()
    if (INTERNAL_PLAYBACK_TITLE_PREFIXES.any { prefix -> lowercase.startsWith(prefix) }) {
        return false
    }
    return when {
        lowercase.startsWith("stream?") -> false
        lowercase.startsWith("/rest/stream?") -> false
        lowercase.startsWith("http://") || lowercase.startsWith("https://") -> "/rest/stream?" !in lowercase
        else -> true
    }
}

private val INTERNAL_PLAYBACK_TITLE_PREFIXES = listOf(
    "imem://",
    "fd://",
)

data class PlaybackAudioFormat(
    val bitRateBps: Int? = null,
    val samplingRateHz: Int? = null,
    val channelCount: Int? = null,
)

data class PlaybackGatewayState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = false,
    val volume: Float = 1f,
    val metadataTitle: String? = null,
    val metadataArtistName: String? = null,
    val metadataAlbumTitle: String? = null,
    val currentNavidromeAudioQuality: NavidromeAudioQuality? = null,
    val currentPlaybackAudioFormat: PlaybackAudioFormat? = null,
    val completionCount: Long = 0L,
    val errorMessage: String? = null,
    val errorRevision: Long = 0L,
    val errorText: UiText? = null,
    val playbackSpeed: Float = 1f,
)

fun PlaybackSnapshot.playbackErrorText(): UiText? = errorText
    ?: errorMessage?.takeIf { it.isNotBlank() }?.let { uiText(Res.string.ui_error_with_details, UiText.Raw(it)) }

fun PlaybackGatewayState.playbackErrorText(): UiText? = errorText
    ?: errorMessage?.takeIf { it.isNotBlank() }?.let { uiText(Res.string.ui_error_with_details, UiText.Raw(it)) }

fun playbackLoadFailureText(throwable: Throwable): UiText = uiText(Res.string.playback_access_failed,
    throwable.uiFailureTextOrNull()
        ?: throwable.message?.takeIf { it.isNotBlank() }?.let { UiText.Raw(it) }
        ?: throwable::class.simpleName?.let { UiText.Raw(it) }
        ?: uiText(Res.string.playback_unknown_error),
)

class PlaybackLoadToken(
    val requestId: Long = 0L,
    private val isCurrentRequest: () -> Boolean = { true },
) {
    fun isCurrent(): Boolean = isCurrentRequest()
}

interface PlaybackGateway {
    val state: StateFlow<PlaybackGatewayState>

    suspend fun load(
        track: Track,
        playWhenReady: Boolean,
        startPositionMs: Long = 0L,
        loadToken: PlaybackLoadToken = PlaybackLoadToken(),
    )
    suspend fun play()
    suspend fun pause()
    suspend fun seekTo(positionMs: Long)
    suspend fun setVolume(volume: Float)
    suspend fun setPlaybackSpeed(speed: Float) = Unit
    suspend fun release()
}
