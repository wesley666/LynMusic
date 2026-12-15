package top.iwesley.lyn.music.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.iwesley.lyn.music.core.model.*
import top.iwesley.lyn.music.data.db.ImportIndexStateEntity
import top.iwesley.lyn.music.data.db.LynMusicDatabase
import top.iwesley.lyn.music.resources.*

/** One index per Android process. Never retains the Activity that granted access. */
class MediaStoreIndex(
    private val db: LynMusicDatabase,
    private val gateway: MediaStoreGateway,
) {
    private val scans = Mutex()
    private val id = MEDIA_STORE_SOURCE_ID

    @OptIn(FlowPreview::class)
    suspend fun monitor() {
        var first = true
        db.importSourceDao().observeAll()
            .map { sources -> sources.firstOrNull { it.id == id }?.enabled }
            .distinctUntilChanged()
            .collectLatest { enabled ->
                val startup = first
                first = false
                if (enabled != true) return@collectLatest
                gateway.changes
                    .onStart { if (startup) emit(Unit) }
                    .debounce(800L)
                    .conflate()
                    .collect { syncAutomatically() }
            }
    }

    private suspend fun syncAutomatically() {
        try {
            sync(ImportScanProgressSink.NoOp, automatic = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: UiTextException) {
            // The error is already visible on the source. Keep observing for recovery.
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            GlobalDiagnosticLogger.error("MediaStore", e) { "Automatic sync failed" }
        }
    }

    suspend fun add(progress: ImportScanProgressSink): ImportScanSummary? = withContext(Dispatchers.IO) {
        checkPermission()
        val label = resolveUiTextForStorage(uiText(Res.string.media_store_title), id)
        val created = db.immediateWriteTransaction {
            if (db.importSourceDao().getById(id) != null) return@immediateWriteTransaction false
            gateway.saveFilter(null)
            db.importSourceDao().upsert(
                ImportSource(id, ImportSourceType.MEDIA_STORE, label, id, createdAt = now()).toEntity(),
            )
            true
        }
        if (created) sync(progress) else null
    }

    suspend fun editor(): MediaStoreEditor = withContext(Dispatchers.IO) {
        scans.withLock {
            checkPermission()
            val filter = gateway.readFilter()
            val folders = filter.excludedFolders.toMutableSet()
            for (song in gateway.query(ImportScanProgressSink.NoOp)) {
                val path = song.candidate.relativePath
                if (path.startsWith("content://")) continue
                var slash = path.indexOf('/')
                while (slash >= 0) {
                    folders.add(path.substring(0, slash))
                    slash = path.indexOf('/', slash + 1)
                }
            }
            // Saved names come first so a case-only rename keeps the checkbox selected.
            MediaStoreEditor(filter, folders.distinctBy { it.lowercase() }.sorted())
        }
    }

    suspend fun save(filter: MediaStoreFilter, progress: ImportScanProgressSink): ImportScanSummary? =
        withContext(Dispatchers.IO) {
            require(filter.minimumKb in mediaStoreSizeOptionsKb)
            val enabled = db.immediateWriteTransaction {
                val source = db.importSourceDao().getById(id) ?: return@immediateWriteTransaction false
                gateway.saveFilter(filter)
                source.enabled
            }
            if (enabled) sync(progress) else null
        }

    internal suspend fun setEnabled(enabled: Boolean) {
        db.immediateWriteTransaction {
            val source = db.importSourceDao().getById(id) ?: return@immediateWriteTransaction
            db.importSourceDao().upsert(source.copy(enabled = enabled))
            db.rebuildIndexedSummaries()
        }
        if (enabled) syncAutomatically()
    }

    internal suspend fun delete(removeRecords: suspend () -> Unit) {
        db.immediateWriteTransaction {
            removeRecords()
            gateway.saveFilter(null)
        }
    }

    private fun checkPermission() {
        if (!gateway.hasPermission()) throw UiTextException(uiText(Res.string.media_store_permission))
    }

    suspend fun sync(progress: ImportScanProgressSink = ImportScanProgressSink.NoOp): ImportScanSummary? =
        sync(progress, automatic = false)

    private suspend fun sync(progress: ImportScanProgressSink, automatic: Boolean): ImportScanSummary? =
        withContext(Dispatchers.IO) {
            scans.withLock {
                val source = db.importSourceDao().getById(id)?.takeIf { it.enabled } ?: return@withLock null
                val filter = gateway.readFilter()
                // Readers run outside the writer transaction. A disable, edit or delete wins over stale results.
                suspend fun stillCurrent() = db.importSourceDao().getById(id) == source && gateway.readFilter() == filter
                try {
                    checkPermission()
                    progress.onProgress(ImportScanProgress(id, ImportScanPhase.Scanning, 0))
                    val songs = gateway.query(progress)
                    checkPermission()
                    val existing = db.trackDao().getBySourceId(id).associateBy { it.id }
                    val added = existing.mapValues { it.value.addedAt }
                    val at = now()
                    val unique = mutableMapOf<String, MediaStoreSong>()
                    for (song in songs) {
                        val candidate = song.candidate
                        val key = candidate.relativePath.lowercase()
                        val previous = unique[key]
                        if (previous == null || candidate.modifiedAt > previous.candidate.modifiedAt ||
                            (candidate.modifiedAt == previous.candidate.modifiedAt && song.mediaId > previous.mediaId)
                        ) unique[key] = song
                    }
                    val removed = existing.keys.toMutableSet()
                    var count = 0
                    val changed = unique.values.mapNotNull { song ->
                        val candidate = song.candidate
                        if (!filter.accepts(candidate.relativePath, candidate.sizeBytes)) return@mapNotNull null
                        count++
                        val entity = candidate.toTrackEntity(id, at, added)
                        removed.remove(entity.id)
                        entity.takeUnless { existing[it.id] == it }
                    }
                    progress.onProgress(ImportScanProgress(id, ImportScanPhase.Persisting, count, count))
                    db.immediateWriteTransaction {
                        currentCoroutineContext().ensureActive()
                        if (!stillCurrent()) return@immediateWriteTransaction null
                        checkPermission()
                        val tracksChanged = removed.isNotEmpty() || changed.isNotEmpty()
                        if (automatic && !tracksChanged && source.lastScannedAt != null) {
                            // Timestamp-only writes invalidate the library even when no songs changed.
                            val last = db.importIndexStateDao().getBySourceId(id)
                            if (last != null && last.lastError == null && last.trackCount == count &&
                                last.lastScannedAt == source.lastScannedAt
                            ) return@immediateWriteTransaction ImportScanSummary(id, count, count)
                        }
                        // Only remove index rows. An ejected drive can come back with different media URIs.
                        removed.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).forEach { db.trackDao().deleteBySourceAndIds(id, it) }
                        if (changed.isNotEmpty()) db.trackDao().upsertAll(changed)
                        if (tracksChanged) db.rebuildIndexedSummaries()
                        db.importSourceDao().upsert(source.copy(lastScannedAt = at))
                        db.importIndexStateDao().upsert(ImportIndexStateEntity(id, count, lastScannedAt = at, lastError = null))
                        ImportScanSummary(id, count, count)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    val text = if (e is SecurityException || !gateway.hasPermission()) {
                        uiText(Res.string.media_store_permission)
                    } else {
                        uiText(Res.string.media_store_query_failed)
                    }
                    val message = resolveUiTextForStorage(text, e.message.orEmpty())
                    db.immediateWriteTransaction {
                        if (stillCurrent()) {
                            val last = db.importIndexStateDao().getBySourceId(id)
                            db.importIndexStateDao().upsert(
                                ImportIndexStateEntity(id, last?.trackCount ?: 0, lastScannedAt = source.lastScannedAt, lastError = message),
                            )
                        }
                    }
                    throw UiTextException(text, e)
                }
            }
        }
}
