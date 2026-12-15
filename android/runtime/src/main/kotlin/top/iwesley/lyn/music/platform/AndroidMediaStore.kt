package top.iwesley.lyn.music.platform

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.iwesley.lyn.music.core.model.*
import top.iwesley.lyn.music.data.db.LynMusicDatabase
import top.iwesley.lyn.music.data.repository.MediaStoreIndex

internal fun mediaStoreReadPermission(api: Int): String =
    if (api >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

internal fun Context.hasMediaStoreAccess(): Boolean =
    checkSelfPermission(mediaStoreReadPermission(Build.VERSION.SDK_INT)) == PackageManager.PERMISSION_GRANTED

/** The process database and this observer outlive individual Activity graphs. */
internal object AndroidMediaStoreRuntime {
    private val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var index: MediaStoreIndex? = null

    fun onResume() {
        resumed.tryEmit(Unit)
    }

    @Synchronized
    fun get(context: Context, database: LynMusicDatabase): MediaStoreIndex {
        return index ?: MediaStoreIndex(database, AndroidMediaStore(context.applicationContext, resumed)).also { created ->
            index = created
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                while (isActive) {
                    try {
                        created.monitor()
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A failed subscription needs a fresh collector. Wait for foreground to avoid a retry loop.
                        GlobalDiagnosticLogger.error("MediaStore", e) { "Automatic sync observer stopped" }
                        resumed.first()
                    }
                }
            }
        }
    }
}

internal fun mediaStoreRelativePath(
    volume: String?,
    directory: String?,
    name: String,
    data: String?,
    fallback: String,
): String {
    fun path(root: String, relative: String): String {
        val key = when (val value = root.lowercase()) {
            "external_primary", "emulated", "sdcard0" -> "primary"
            else -> value
        }
        return "$key/${relative.trim('/')}"
    }
    if (!volume.isNullOrBlank() && !volume.equals("external", ignoreCase = true) && directory != null && name.isNotBlank()) {
        return path(volume, "${directory.trim('/')}/$name")
    }
    if (data.isNullOrBlank()) return fallback
    val parts = data.trim('/').split('/')
    val rootIndex = when {
        data.startsWith("/storage/emulated/") && parts.size > 3 -> 2
        data.startsWith("/storage/") -> 1
        data.startsWith("/mnt/media_rw/") -> 2
        data.startsWith("/sdcard/") -> 0
        else -> return fallback
    }
    if (parts.size <= rootIndex + 1) return fallback
    val root = if (data.startsWith("/storage/emulated/") || rootIndex == 0) "primary" else parts[rootIndex]
    return path(root, parts.drop(rootIndex + 1).joinToString("/"))
}

internal class AndroidMediaStore(
    private val context: Context,
    resumed: MutableSharedFlow<Unit>,
) : MediaStoreGateway {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("media_store_source", Context.MODE_PRIVATE)
    private val collection = if (Build.VERSION.SDK_INT >= 29) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    }

    override val changes = merge(resumed, callbackFlow {
        // A named USB volume and the merged "external" collection have different URI prefixes.
        val watchUri = if (Build.VERSION.SDK_INT >= 29) Uri.parse("content://media") else collection
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val segments = uri?.pathSegments
                if (segments == null || segments.size < 2 || segments[1] == "audio") trySend(Unit)
            }
        }
        val registered = runCatching {
            resolver.registerContentObserver(watchUri, true, observer)
        }.onFailure { GlobalDiagnosticLogger.warn("MediaStore") { "Audio observer unavailable: ${it.message}" } }.isSuccess
        val stop = runCatching {
            // The shared index debounces storage, foreground and media events together.
            context.observeStorageChanges(debounceMs = 0L) { trySend(Unit) }
        }.onFailure { GlobalDiagnosticLogger.warn("MediaStore") { "Volume observer unavailable: ${it.message}" } }.getOrNull()
        awaitClose {
            if (registered) runCatching { resolver.unregisterContentObserver(observer) }
            runCatching { stop?.invoke() }
        }
    })

    override fun hasPermission() = context.hasMediaStoreAccess()

    override fun readFilter() = MediaStoreFilter(
        minimumKb = prefs.getInt("minimumKb", 1024).takeIf { it in mediaStoreSizeOptionsKb } ?: 1024,
        excludedFolders = prefs.getStringSet("excludedFolders", emptySet()).orEmpty().toSet(),
    )

    override fun saveFilter(filter: MediaStoreFilter?) {
        val editor = prefs.edit().clear()
        if (filter != null) {
            editor.putInt("minimumKb", filter.minimumKb)
            editor.putStringSet("excludedFolders", filter.excludedFolders)
        }
        editor.apply()
    }

    @Suppress("DEPRECATION")
    override suspend fun query(progress: ImportScanProgressSink): List<MediaStoreSong> {
        val columns = buildList {
            addAll(listOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED))
            if (Build.VERSION.SDK_INT >= 29) {
                add(MediaStore.MediaColumns.VOLUME_NAME)
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
            add(MediaStore.Audio.Media.DATA)
        }.toTypedArray()
        val coroutine = currentCoroutineContext()
        val cursor = checkNotNull(try {
            resolver.query(collection, columns, null, null, null)
        } catch (e: RuntimeException) {
            // Some providers reject the optional path column. Keep the original Android 10+ query available.
            if (Build.VERSION.SDK_INT < 29 || (e !is IllegalArgumentException && e !is SecurityException)) throw e
            coroutine.ensureActive()
            val withoutData = columns.filterNot { it == MediaStore.Audio.Media.DATA }.toTypedArray()
            resolver.query(collection, withoutData, null, null, null)
        })
        return cursor.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val titleColumn = it.getColumnIndex(MediaStore.Audio.Media.TITLE)
            val artistColumn = it.getColumnIndex(MediaStore.Audio.Media.ARTIST)
            val albumColumn = it.getColumnIndex(MediaStore.Audio.Media.ALBUM)
            val albumIdColumn = it.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
            val trackColumn = it.getColumnIndex(MediaStore.Audio.Media.TRACK)
            val durationColumn = it.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val sizeColumn = it.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val modifiedColumn = it.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
            val volumeColumn = it.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
            val directoryColumn = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val dataColumn = it.getColumnIndex(MediaStore.Audio.Media.DATA)
            fun value(column: Int) = if (column < 0 || cursor.isNull(column)) null else cursor.getString(column)
            fun number(column: Int) = if (column < 0 || cursor.isNull(column)) 0L else cursor.getLong(column)
            fun tag(column: Int) = value(column)?.trim()?.takeUnless { tag -> tag.isEmpty() || tag == "<unknown>" }
            val rowCount = cursor.count
            val result = ArrayList<MediaStoreSong>()
            var visited = 0
            while (cursor.moveToNext()) {
                coroutine.ensureActive()
                visited++
                val data = value(dataColumn)
                val name = value(nameColumn)?.takeIf(String::isNotBlank) ?: data?.substringAfterLast('/') ?: continue
                if (classifyAndroidScannedAudioFile(name) != NonNavidromeAudioScanResult.IMPORT_SUPPORTED) continue
                val id = cursor.getLong(idColumn)
                val volume = value(volumeColumn)
                val base = if (Build.VERSION.SDK_INT >= 29 && !volume.isNullOrBlank() &&
                    !volume.equals(MediaStore.VOLUME_EXTERNAL, ignoreCase = true)
                ) {
                    MediaStore.Audio.Media.getContentUri(volume)
                } else collection
                val uri = ContentUris.withAppendedId(base, id).toString()
                val artwork = if (Build.VERSION.SDK_INT >= 29) uri else {
                    number(albumIdColumn).takeIf { albumId -> albumId > 0 }?.let { albumId ->
                        ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId).toString()
                    }
                }
                val track = number(trackColumn).toInt()
                val candidate = ImportedTrackCandidate(
                    title = tag(titleColumn) ?: name.substringBeforeLast('.'),
                    artistName = tag(artistColumn),
                    albumTitle = tag(albumColumn),
                    durationMs = number(durationColumn),
                    trackNumber = (track % 1000).takeIf { n -> n > 0 },
                    discNumber = (track / 1000).takeIf { n -> n > 0 },
                    mediaLocator = uri,
                    relativePath = mediaStoreRelativePath(volume, value(directoryColumn), name, data, uri),
                    artworkLocator = artwork,
                    sizeBytes = number(sizeColumn),
                    modifiedAt = number(modifiedColumn) * 1000L,
                )
                result.add(MediaStoreSong(id, candidate))
                if (result.size % 128 == 0) {
                    progress.onProgress(ImportScanProgress(MEDIA_STORE_SOURCE_ID, ImportScanPhase.Scanning, result.size))
                }
            }
            // A cursor that stops mid-window must not make the remaining songs look deleted.
            check(visited == rowCount)
            result
        }
    }
}
