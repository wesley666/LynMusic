package top.iwesley.lyn.music.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.ImportSourceType
import top.iwesley.lyn.music.core.model.LyricsHttpClient
import top.iwesley.lyn.music.core.model.NavidromeScanStats
import top.iwesley.lyn.music.core.model.NavidromeSongStat
import top.iwesley.lyn.music.core.model.SecureCredentialStore
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import top.iwesley.lyn.music.data.db.AlbumPlaybackStatsEntity
import top.iwesley.lyn.music.data.db.ImportSourceEntity
import top.iwesley.lyn.music.data.db.LynMusicDatabase
import top.iwesley.lyn.music.data.db.TrackPlaybackStatsEntity
import top.iwesley.lyn.music.domain.NavidromeAlbumStat
import top.iwesley.lyn.music.domain.RemoteSourceAddressSelector
import top.iwesley.lyn.music.domain.fetchNavidromePlaybackStats
import top.iwesley.lyn.music.domain.fetchNavidromeRecentAlbumStats

private const val TAG = "NavidromeStats"

class NavidromePlaybackStatsSynchronizer(
    private val database: LynMusicDatabase,
    private val secureCredentialStore: SecureCredentialStore,
    private val httpClient: LyricsHttpClient,
    private val logger: DiagnosticLogger,
    private val addressSelector: RemoteSourceAddressSelector,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    internal enum class Trigger { STARTUP, FIRST_VISIT, REFRESH }

    private class SourceSync {
        val lock = Mutex()
        var startupFailed = false
    }

    private val sources = mutableMapOf<String, SourceSync>()
    private val sourcesMutex = Mutex()
    private val startup = scope.launch(start = CoroutineStart.LAZY) {
        try {
            database.importSourceDao().getAll().forEach { schedule(it, trigger = Trigger.STARTUP) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger.warn(TAG) { "startup failed cause=${error::class.simpleName}" }
        }
    }

    fun start() {
        startup.start()
    }

    internal fun schedule(
        source: ImportSourceEntity,
        scan: NavidromeScanStats? = null,
        scannedAt: Long? = null,
        trigger: Trigger = Trigger.REFRESH,
    ) {
        if (!source.canSync()) return
        scope.launch {
            try {
                refresh(source, scan, scannedAt, trigger)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logger.warn(TAG) { "sync failed source=${source.id} cause=${error::class.simpleName}" }
            }
        }
    }

    private fun ImportSourceEntity.canSync() = type == ImportSourceType.NAVIDROME.name && isLocalIndexedEnabled()

    internal suspend fun refresh(
        source: ImportSourceEntity,
        scan: NavidromeScanStats? = null,
        scannedAt: Long? = null,
        trigger: Trigger = Trigger.REFRESH,
    ) {
        if (!source.canSync()) return
        if (scan == NavidromeScanStats.Invalid) {
            logger.warn(TAG) { "invalid scan statistics source=${source.id}" }
            return
        }
        val sync = sourcesMutex.withLock { sources.getOrPut(source.id) { SourceSync() } }
        val lock = sync.lock
        // A completed scan may supersede the index being refreshed. Never discard its snapshot.
        if (scannedAt != null) lock.lock() else if (!lock.tryLock()) return
        try {
            if (trigger == Trigger.FIRST_VISIT && !sync.startupFailed) return
            // Consume the one retry even if it fails. A later refresh also supersedes startup.
            sync.startupFailed = false
            if (database.importSourceDao().getById(source.id) != source) return
            val startedAt = scannedAt ?: now()
            val resolved = checkNotNull(source.toSubsonicCompatibleResolvedSource(secureCredentialStore, addressSelector))
            val songs = (scan as? NavidromeScanStats.Complete)?.songs ?: fetchNavidromePlaybackStats(httpClient, resolved)
            val albums = runCatching { fetchNavidromeRecentAlbumStats(httpClient, resolved) }
                .onFailure { if (it is CancellationException) throw it }
            database.immediateWriteTransaction {
                if (database.importSourceDao().getById(source.id) != source) return@immediateWriteTransaction
                applyStats(source.id, songs, albums.getOrNull(), startedAt)
            }
            // Album failures leave the last good album list intact, without discarding valid song stats.
            albums.exceptionOrNull()?.let { throw it }
        } catch (error: Exception) {
            if (trigger == Trigger.STARTUP && error !is CancellationException) sync.startupFailed = true
            throw error
        } finally {
            lock.unlock()
        }
    }

    private suspend fun applyStats(
        sourceId: String,
        songs: List<NavidromeSongStat>,
        albums: List<NavidromeAlbumStat>?,
        startedAt: Long,
    ) {
        val tracks = database.trackDao().getAlbumMapping(sourceId).associateBy { it.id }
        val trackDao = database.trackPlaybackStatsDao()
        val previous = trackDao.getBySourceId(sourceId).associateBy { it.trackId }
        val writes = mutableListOf<TrackPlaybackStatsEntity>()
        val removed = mutableListOf<String>()
        val recentIds = albums.orEmpty().mapTo(mutableSetOf()) { it.albumId }
        var skipped = 0
        val localAlbumIds = mutableMapOf<String, MutableSet<String>>()
        val latestPlay = mutableMapOf<String, Long>()
        for (song in songs) {
            val id = navidromeTrackIdFor(sourceId, song.songId)
            val track = tracks[id] ?: continue
            val remote = song.albumId
            if (remote != null && remote in recentIds && track.albumId != null) {
                localAlbumIds.getOrPut(remote) { mutableSetOf() }.add(track.albumId)
                latestPlay[remote] = maxOf(latestPlay[remote] ?: 0L, song.lastPlayedAt)
            }
            val old = previous[id]
            if (old != null && old.lastPlayedAt >= startedAt) {
                skipped++
                continue
            }
            if (song.playCount == 0 && song.lastPlayedAt == 0L) {
                if (old != null) removed += id
            } else {
                val row = TrackPlaybackStatsEntity(id, sourceId, song.playCount, song.lastPlayedAt)
                if (row != old) writes += row
            }
        }
        if (writes.isNotEmpty()) trackDao.upsertAll(writes)
        removed.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).forEach { trackDao.deleteBySourceAndIds(sourceId, it) }
        if (albums != null) {
            val recent = mutableMapOf<String, AlbumPlaybackStatsEntity>()
            for (album in albums) {
                val time = album.lastPlayedAt.takeIf { it > 0 } ?: latestPlay[album.albumId] ?: continue
                if (time <= 0L) continue
                for (id in localAlbumIds[album.albumId].orEmpty()) {
                    if (time > (recent[id]?.lastPlayedAt ?: 0L)) {
                        recent[id] = AlbumPlaybackStatsEntity(sourceId, id, album.playCount, time)
                    }
                }
            }
            val albumDao = database.albumPlaybackStatsDao()
            val expired = mutableListOf<String>()
            for (old in albumDao.getBySourceId(sourceId)) {
                if (old.lastPlayedAt >= startedAt || recent[old.albumId] == old) {
                    recent.remove(old.albumId)
                } else if (old.albumId !in recent) {
                    expired += old.albumId
                }
            }
            if (recent.isNotEmpty()) albumDao.upsertAll(recent.values.toList())
            expired.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).forEach { albumDao.deleteBySourceAndIds(sourceId, it) }
        }
        logger.info(TAG) {
            "source=$sourceId songs=${songs.size} writes=${writes.size} cleared=${removed.size} " +
                "skipped=$skipped albums=${albums?.size} elapsedMs=${now() - startedAt}"
        }
    }
}
