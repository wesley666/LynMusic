package top.iwesley.lyn.music.data.repository

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import top.iwesley.lyn.music.core.model.*
import top.iwesley.lyn.music.data.db.*

class MediaStoreIndexTest {
    private val id = MEDIA_STORE_SOURCE_ID
    private val usbPath = "7942-b7df/Music/Album/song.mp3"

    private class Gateway : MediaStoreGateway {
        var permitted = true
        var filter = MediaStoreFilter()
        var onReadFilter: () -> Unit = {}
        var songs = emptyList<MediaStoreSong>()
        var onQuery: suspend () -> Unit = {}
        var queries = 0
        override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
        override fun hasPermission() = permitted
        override fun readFilter(): MediaStoreFilter {
            onReadFilter()
            return filter
        }
        override fun saveFilter(filter: MediaStoreFilter?) { this.filter = filter ?: MediaStoreFilter() }
        override suspend fun query(progress: ImportScanProgressSink): List<MediaStoreSong> {
            queries++
            onQuery()
            return songs
        }
    }

    private fun song(mediaId: Long, path: String = usbPath, modified: Long = 5L): MediaStoreSong {
        val uri = "content://media/external/audio/media/$mediaId"
        return MediaStoreSong(mediaId, ImportedTrackCandidate("Song", artistName = "Artist", albumTitle = "Album",
            relativePath = path, mediaLocator = uri, sizeBytes = 2_000_000L, modifiedAt = modified, artworkLocator = uri))
    }

    private fun fixture(block: suspend CoroutineScope.(LynMusicDatabase, Gateway, MediaStoreIndex) -> Unit) = runBlocking {
        val db = createImportTestDatabase()
        val gateway = Gateway()
        try {
            coroutineScope { block(db, gateway, MediaStoreIndex(db, gateway)) }
        } finally {
            db.close()
        }
    }

    @Test
    fun unplugExclusionReinsertAndDeletionPreserveOnlyTheRightData() = fixture { db, gateway, index ->
        val repository = RoomImportSourceRepository(db, RecordingImportSourceGateway(), ImportTestSecureCredentialStore(),
            mediaStore = index)
        gateway.songs = listOf(song(12))
        index.add(ImportScanProgressSink.NoOp)
        assertNull(index.add(ImportScanProgressSink.NoOp))
        assertEquals(1, gateway.queries)
        assertEquals(1, db.importSourceDao().getAll().size)
        val track = db.trackDao().getAll().single()
        val key = track.id
        db.favoriteTrackDao().upsert(FavoriteTrackEntity(key, id, null, 1))
        db.playlistDao().upsert(PlaylistEntity("p", "Mix", "mix", true, 1, 1))
        db.playlistTrackDao().upsert(PlaylistTrackEntity("p", key, id, 1, 0, null))
        db.lyricsCacheDao().upsert(LyricsCacheEntity(key, "manual", "lyrics", 1))
        db.lyricsOffsetDao().upsert(LyricsOffsetEntity(key, "v1", 200))
        db.trackPlaybackStatsDao().incrementPlay(key, id, 1)
        val filter = MediaStoreFilter(excludedFolders = setOf("7942-b7df/Music"))
        index.save(filter, ImportScanProgressSink.NoOp)
        assertEquals(0, db.trackDao().count())
        assertTrue("7942-b7df/Music/Album" in index.editor().folders)
        gateway.songs = emptyList()
        assertTrue("7942-b7df/Music" in index.editor().folders)
        index.save(MediaStoreFilter(), ImportScanProgressSink.NoOp)
        gateway.songs = listOf(song(21))
        index.sync()
        assertEquals(key, db.trackDao().getAll().single().id)
        gateway.songs = emptyList()
        index.sync()
        assertEquals(0, db.trackDao().count())
        assertNotNull(db.favoriteTrackDao().getByTrackId(key))
        assertEquals(key, db.playlistTrackDao().getAll().single().trackId)
        assertEquals(200L, db.lyricsOffsetDao().get(key)?.offsetMs)
        assertNotNull(db.lyricsCacheDao().getByTrackIdAndSourceId(key, "manual"))
        assertEquals(1, db.trackPlaybackStatsDao().getByTrackId(key)?.playCount)
        gateway.songs = listOf(song(32))
        index.sync()
        assertEquals(key, db.trackDao().getAll().single().id)
        assertEquals(song(32).candidate.mediaLocator, db.trackDao().getAll().single().mediaLocator)
        index.save(filter, ImportScanProgressSink.NoOp)
        repository.deleteSource(id).getOrThrow()
        assertEquals(MediaStoreFilter(), gateway.filter)
        assertNull(db.importSourceDao().getById(id))
        assertNull(db.favoriteTrackDao().getByTrackId(key))
        assertNull(db.trackPlaybackStatsDao().getByTrackId(key))
        assertTrue(db.playlistTrackDao().getAll().isEmpty())
        assertNull(db.lyricsOffsetDao().get(key))
        assertNull(db.lyricsCacheDao().getByTrackIdAndSourceId(key, "manual"))
    }

    @Test
    fun stableIdUsesNewestMetadataAndRefreshesUrisEvenWithUnchangedSizeAndTime() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(10), song(22), song(30, modified = 2), song(41, "b60c-e9a9/Music/song.mp3"))
        assertEquals(2, index.add(ImportScanProgressSink.NoOp)?.importedTrackCount)
        val track = db.trackDao().getAll().single { it.relativePath == usbPath }
        assertEquals(song(22).candidate.mediaLocator, track.mediaLocator)
        gateway.songs = listOf(song(80, usbPath.uppercase()))
        index.sync()
        val refreshed = db.trackDao().getAll().single()
        assertEquals(track.id, refreshed.id)
        assertEquals(track.addedAt, refreshed.addedAt)
        assertEquals(song(80).candidate.mediaLocator, refreshed.mediaLocator)
        assertEquals(song(80).candidate.artworkLocator, refreshed.artworkLocator)
    }

    @Test
    fun caseOnlyRenamesKeepOneCheckedFolderAndAllowRemovingTheExclusion() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(1, "7942-b7df/MUSIC/A.mp3"), song(2, "7942-b7df/music/B.mp3"))
        index.add(ImportScanProgressSink.NoOp)
        val folder = "7942-b7df/Music"
        index.save(MediaStoreFilter().toggleFolder(folder), ImportScanProgressSink.NoOp)
        assertEquals(0, db.trackDao().count())
        val editor = index.editor()
        assertEquals(listOf("7942-b7df", folder), editor.folders)
        assertTrue(editor.folders.last() in editor.filter.excludedFolders)
        index.save(editor.filter.toggleFolder(editor.folders.last()), ImportScanProgressSink.NoOp)
        assertEquals(2, db.trackDao().count())
        assertEquals(2, index.editor().folders.size)
    }

    @Test
    fun largeIndexRemovesOnlyMissingMediaStoreRowsAcrossSqliteBatches() = fixture { db, gateway, index ->
        gateway.songs = List(3000) { n -> song(n.toLong(), "primary/Music/$n.flac") }
        assertEquals(3000, index.add(ImportScanProgressSink.NoOp)?.importedTrackCount)
        val before = db.trackDao().getBySourceId(id).associateBy { it.id }
        val localCopy = before.values.first().copy(id = "track:local:copy", sourceId = "local")
        db.trackDao().upsertAll(listOf(localCopy))
        index.sync()
        assertEquals(before, db.trackDao().getBySourceId(id).associateBy { it.id })
        gateway.songs = gateway.songs.take(15)
        index.sync()
        assertEquals(15, db.trackDao().getBySourceId(id).size)
        assertEquals(localCopy, db.trackDao().getBySourceId("local").single())
    }

    @Test
    fun newerDuplicateBelowThresholdHidesAnOlderLargeEntry() = fixture { db, gateway, index ->
        val latest = song(2, modified = 6)
        gateway.songs = listOf(song(1), latest.copy(candidate = latest.candidate.copy(sizeBytes = 100)))
        assertEquals(0, index.add(ImportScanProgressSink.NoOp)?.importedTrackCount)
        assertTrue("7942-b7df/Music/Album" in index.editor().folders)
        index.save(MediaStoreFilter(minimumKb = 0), ImportScanProgressSink.NoOp)
        assertEquals(100L, db.trackDao().getAll().single().sizeBytes)
    }

    @Test
    fun deletingDuringQueryCannotRecreateIndexOrFilter() = fixture { db, gateway, index ->
        val repository = RoomImportSourceRepository(db, RecordingImportSourceGateway(), ImportTestSecureCredentialStore(),
            mediaStore = index)
        index.add(ImportScanProgressSink.NoOp)
        gateway.songs = listOf(song(8))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gateway.onQuery = { entered.complete(Unit); release.await() }
        val job = async { index.sync() }
        entered.await()
        repository.deleteSource(id).getOrThrow()
        release.complete(Unit)
        assertNull(job.await())
        assertNull(db.importSourceDao().getById(id))
        assertNull(db.importIndexStateDao().getBySourceId(id))
        assertEquals(0, db.trackDao().count())
    }

    @Test
    fun permissionLossAndQueryFailureNeverClearTheLastGoodIndex() = fixture { db, gateway, index ->
        gateway.permitted = false
        assertFailsWith<UiTextException> { index.add(ImportScanProgressSink.NoOp) }
        assertTrue(db.importSourceDao().getAll().isEmpty())
        gateway.permitted = true
        gateway.songs = listOf(song(11))
        index.add(ImportScanProgressSink.NoOp)
        val original = db.trackDao().getAll()
        gateway.permitted = false
        assertFailsWith<UiTextException> { index.sync() }
        assertEquals(original, db.trackDao().getAll())
        gateway.permitted = true
        gateway.onQuery = { throw CancellationException("interrupted") }
        assertFailsWith<CancellationException> { index.sync() }
        assertEquals(original, db.trackDao().getAll())
        gateway.onQuery = { error("provider unavailable") }
        assertFailsWith<UiTextException> { index.sync() }
        assertNotNull(db.importIndexStateDao().getBySourceId(id)?.lastError)
        assertEquals(original, db.trackDao().getAll())
        gateway.onQuery = {}
        index.sync()
        assertNull(db.importIndexStateDao().getBySourceId(id)?.lastError)
        assertEquals(original, db.trackDao().getAll())
    }

    @Test
    fun unchangedAutomaticSyncKeepsTimestampsButManualRefreshUpdatesThem() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(1))
        index.add(ImportScanProgressSink.NoOp)
        // Use a fixed earlier timestamp so the test does not depend on clock resolution.
        val source = requireNotNull(db.importSourceDao().getById(id)).copy(lastScannedAt = 1L)
        val state = requireNotNull(db.importIndexStateDao().getBySourceId(id)).copy(lastScannedAt = 1L)
        db.importSourceDao().upsert(source)
        db.importIndexStateDao().upsert(state)

        index.setEnabled(false)
        index.setEnabled(true)
        assertEquals(2, gateway.queries)
        assertEquals(source, db.importSourceDao().getById(id))
        assertEquals(state, db.importIndexStateDao().getBySourceId(id))

        index.sync()
        val refreshed = db.importSourceDao().getById(id)?.lastScannedAt
        assertNotNull(refreshed)
        assertTrue(refreshed > 1L)
        assertEquals(refreshed, db.importIndexStateDao().getBySourceId(id)?.lastScannedAt)
    }

    @Test
    fun unchangedAutomaticSyncClearsPreviousErrorEvenForAnEmptyLibrary() = fixture { db, gateway, index ->
        index.add(ImportScanProgressSink.NoOp)
        assertNotNull(db.importIndexStateDao().getBySourceId(id)?.lastScannedAt)
        gateway.onQuery = { error("provider unavailable") }
        assertFailsWith<UiTextException> { index.sync() }
        assertNotNull(db.importIndexStateDao().getBySourceId(id)?.lastError)

        gateway.onQuery = {}
        index.setEnabled(false)
        index.setEnabled(true)
        val state = requireNotNull(db.importIndexStateDao().getBySourceId(id))
        assertNull(state.lastError)
        assertNotNull(state.lastScannedAt)
        assertEquals(0, state.trackCount)
        assertEquals(state.lastScannedAt, db.importSourceDao().getById(id)?.lastScannedAt)
    }

    @Test
    fun disablingDuringAQueryDiscardsStaleResultsAndReenableResyncs() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(1))
        index.add(ImportScanProgressSink.NoOp)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gateway.onQuery = { entered.complete(Unit); release.await() }
        gateway.songs = emptyList()
        val job = async { index.sync() }
        entered.await()
        index.setEnabled(false)
        release.complete(Unit)
        assertNull(job.await())
        assertEquals(1, db.trackDao().count())
        index.setEnabled(true)
        assertEquals(0, db.trackDao().count())
    }

    @Test
    fun failedFilterReadPreservesIndexAndNextEventStillSyncs() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(1))
        index.add(ImportScanProgressSink.NoOp)
        val original = db.trackDao().getAll()
        val failed = CompletableDeferred<Unit>()
        gateway.onReadFilter = {
            if (failed.complete(Unit)) error("filter unavailable")
        }
        gateway.songs = listOf(song(2), song(3, "primary/Music/B.mp3"))
        val job = launch { index.monitor() }
        try {
            withTimeout(10_000) {
                failed.await()
                assertEquals(original, db.trackDao().getAll())
                gateway.changes.emit(Unit)
                db.trackDao().observeAll().first { it.size == 2 }
                assertTrue(job.isActive)
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun automaticSyncHandlesErrorReportingFailureButPropagatesCancellation() = fixture { db, gateway, index ->
        gateway.songs = listOf(song(1))
        index.add(ImportScanProgressSink.NoOp)
        val original = db.trackDao().getAll()
        gateway.onQuery = {
            gateway.onReadFilter = { error("filter unavailable while recording error") }
            error("provider unavailable")
        }
        index.setEnabled(false)
        index.setEnabled(true)
        assertEquals(original, db.trackDao().getAll())
        gateway.onReadFilter = { throw CancellationException("cancelled") }
        index.setEnabled(false)
        assertFailsWith<CancellationException> { index.setEnabled(true) }
    }

    @Test
    fun eventsDuringAScanProduceOneFollowUpQuery() = fixture { db, gateway, index ->
        index.add(ImportScanProgressSink.NoOp)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        gateway.onQuery = {
            if (entered.complete(Unit)) release.await() else gateway.songs = listOf(song(2))
        }
        val job = launch { index.monitor() }
        try {
            withTimeout(10_000) {
                gateway.changes.subscriptionCount.first { it > 0 }
                entered.await()
                repeat(8) { gateway.changes.emit(Unit) }
                release.complete(Unit)
                db.trackDao().observeAll().first { it.isNotEmpty() }
                assertEquals(3, gateway.queries)
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun startupAndBurstsAreCoalescedAndListenersStopWhenDisabled() = fixture { db, gateway, index ->
        index.add(ImportScanProgressSink.NoOp)
        val job = launch { index.monitor() }
        try {
            withTimeout(10_000) {
                gateway.changes.subscriptionCount.first { it > 0 }
                gateway.songs = listOf(song(1))
                repeat(6) { gateway.changes.emit(Unit) }
                db.trackDao().observeAll().first { it.size == 1 }
                assertEquals(2, gateway.queries)
                index.setEnabled(false)
                gateway.changes.subscriptionCount.first { it == 0 }
            }
        } finally {
            job.cancelAndJoin()
        }
    }
}
