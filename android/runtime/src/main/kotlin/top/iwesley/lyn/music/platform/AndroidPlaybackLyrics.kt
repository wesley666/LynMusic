package top.iwesley.lyn.music.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.PlaybackSnapshot
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.error
import top.iwesley.lyn.music.data.repository.LyricsChange
import top.iwesley.lyn.music.data.repository.LyricsLoadResult
import top.iwesley.lyn.music.data.repository.LyricsRepository
import top.iwesley.lyn.music.data.repository.ResolvedLyricsResult
import top.iwesley.lyn.music.feature.player.findDesktopLyricsHighlightedLine
import top.iwesley.lyn.music.feature.player.isPlayerLyricsStructureTagLine

// Streams may change their display metadata without changing the queue entry.
internal data class LyricsRequestKey(val id: String, val title: String, val artist: String?, val album: String?)

internal fun PlaybackSnapshot.lyricsRequestKey(): LyricsRequestKey? = currentTrack?.let {
    LyricsRequestKey(it.id, currentDisplayTitle, currentDisplayArtistName, currentDisplayAlbumTitle)
}

internal data class PlaybackLyrics(
    val key: LyricsRequestKey? = null,
    val document: LyricsDocument? = null,
    val loading: Boolean = false,
) {
    fun notificationLine(snapshot: PlaybackSnapshot): String? {
        if (document == null || key != snapshot.lyricsRequestKey()) return null
        val index = findDesktopLyricsHighlightedLine(document, snapshot.positionMs)
        return document.lines.getOrNull(index)?.text?.trim()?.takeIf {
            it.isNotEmpty() && it != "..." && it != "…" && !isPlayerLyricsStructureTagLine(it)
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun sharePlaybackLyrics(
    scope: CoroutineScope,
    snapshots: StateFlow<PlaybackSnapshot>,
    logger: DiagnosticLogger,
    io: CoroutineDispatcher = Dispatchers.IO,
    createRepository: () -> LyricsRepository,
): StateFlow<PlaybackLyrics> {
    val repository by lazy(createRepository)

    suspend fun loadOriginal(track: Track): ResolvedLyricsResult? {
        // A synchronous read may outlive cancellation. Let the service own it so switching
        // tracks cancels the wait immediately, without joining the previous read.
        val request = scope.async(io) { repository.loadPlaybackLyrics(track) }
        return try {
            when (val result = request.await()) {
                is LyricsLoadResult.Found -> result.lyrics
                is LyricsLoadResult.Unavailable -> {
                    result.cause?.let { throw it }
                    null
                }
                LyricsLoadResult.Removed -> null
            }
        } finally {
            request.cancel()
        }
    }

    return snapshots.distinctUntilChangedBy { it.lyricsRequestKey() }.flatMapLatest { snapshot ->
        val key = snapshot.lyricsRequestKey() ?: return@flatMapLatest flowOf(PlaybackLyrics())
        val track = requireNotNull(snapshot.currentTrack).copy(
            title = key.title,
            artistName = key.artist,
            albumTitle = key.album,
        )
        var original: ResolvedLyricsResult? = null
        repository.changes
            .filter { it.trackId == null || it.trackId == track.id }
            .onStart { emit(LyricsChange(track.id, contentChanged = true)) }
            .transformLatest { change ->
                val reload = change.contentChanged || original == null
                if (reload) {
                    original = null
                    emit(PlaybackLyrics(key, loading = true))
                }
                val document = try {
                    if (reload) original = loadOriginal(track)
                    original?.let { lyrics ->
                        val offset = withContext(io) { repository.readOffset(track, lyrics.version) } ?: return@let null
                        lyrics.document.copy(offsetMs = lyrics.document.offsetMs + offset)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logger.error("PlaybackLyrics", error) { "读取播放歌词或校准失败。" }
                    null
                }
                emit(PlaybackLyrics(key, document))
            }
    }.stateIn(
        scope,
        SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
        PlaybackLyrics(),
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun StateFlow<PlaybackLyrics>.forNotifications(enabled: StateFlow<Boolean>): Flow<PlaybackLyrics> =
    enabled.flatMapLatest { show -> if (show) this else flowOf(PlaybackLyrics()) }
