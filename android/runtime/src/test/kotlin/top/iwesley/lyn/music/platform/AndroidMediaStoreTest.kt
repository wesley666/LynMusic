package top.iwesley.lyn.music.platform

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import kotlin.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.iwesley.lyn.music.core.model.ImportScanProgressSink
import top.iwesley.lyn.music.core.model.MediaStoreFilter

class AndroidMediaStoreTest {
    @Test
    fun permissionBoundaryIsIndependentOfTheFilePicker() {
        for (sdk in 24..32) assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, mediaStoreReadPermission(sdk))
        for (sdk in 33..36) assertEquals(Manifest.permission.READ_MEDIA_AUDIO, mediaStoreReadPermission(sdk))
    }

    @Test
    fun sameVolumeAndPathAcrossAndroidVersions() {
        val fallback = "content://media/external/audio/media/2"
        fun legacy(data: String) = mediaStoreRelativePath(null, null, "A.mp3", data, fallback)
        val modern = mediaStoreRelativePath("7942-b7df", "/Music/", "A.mp3", null, fallback)
        assertEquals("7942-b7df/Music/A.mp3", modern)
        assertEquals(modern, legacy("/storage/7942-B7DF/Music/A.mp3"))
        assertEquals(modern, legacy("/mnt/media_rw/7942-B7DF/Music/A.mp3"))
        assertEquals("primary/Music/A.mp3", legacy("/storage/emulated/0/Music/A.mp3"))
        assertEquals("primary/A.mp3", mediaStoreRelativePath("external_primary", "/", "A.mp3", null, fallback))
        assertEquals(fallback, legacy("/unknown/A.mp3"))
    }

    @Test
    fun modernPathsPreferVolumeMetadataThenDataThenUri() {
        val uri = "content://media/external/audio/media/2"
        val data = "/storage/7942-B7DF/Music/A.mp3"
        fun path(volume: String?, directory: String?, raw: String? = data) =
            mediaStoreRelativePath(volume, directory, "A.mp3", raw, uri)
        assertEquals("primary/Albums/A.mp3", path("external_primary", "Albums/"))
        assertEquals("7942-b7df/Music/A.mp3", path("EXTERNAL", "Albums/"))
        assertEquals("7942-b7df/Music/A.mp3", path(null, "Albums/"))
        assertEquals("7942-b7df/Music/A.mp3", path("7942-b7df", null))
        assertEquals(uri, path("external", null, null))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 27, 30, 35], application = Application::class)
class AndroidMediaStoreProviderTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun listensForAudioAndResumeEventsButIgnoresPhotos() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val gateway = AndroidMediaStore(context, resumed)
        var events = 0
        val collector = backgroundScope.launch { gateway.changes.collect { events++ } }
        runCurrent()
        fun notify(path: String) {
            context.contentResolver.notifyChange(Uri.parse("content://media/$path"), null, false)
        }
        notify("external/images/media/2")
        runCurrent()
        assertEquals(0, events)
        notify("external/audio/media/2")
        runCurrent()
        assertEquals(1, events)
        if (Build.VERSION.SDK_INT >= 29) {
            notify("7942-b7df/audio/media/3")
            runCurrent()
            assertEquals(2, events)
        }
        val beforeResume = events
        resumed.emit(Unit)
        runCurrent()
        assertEquals(beforeResume + 1, events)
        collector.cancelAndJoin()
        assertEquals(0, resumed.subscriptionCount.value)
    }

    @Test
    fun indexesAudioWithoutFileAccessOrMusicFlagAndHandlesNullCursor() = runBlocking {
        val provider = Robolectric.setupContentProvider(AudioProvider::class.java, "media")
        val context = RuntimeEnvironment.getApplication()
        val gateway = AndroidMediaStore(context, MutableSharedFlow())
        val song = gateway.query(ImportScanProgressSink.NoOp).single().candidate
        assertEquals("7942-b7df/Music/Test.mp3", song.relativePath)
        assertEquals("Test", song.title)
        assertEquals(210_000L, song.durationMs)
        assertEquals(123_000L, song.modifiedAt)
        if (Build.VERSION.SDK_INT >= 29) {
            assertEquals("content://media/7942-b7df/audio/media/88", song.mediaLocator)
            assertEquals(song.mediaLocator, song.artworkLocator)
        } else {
            assertEquals("content://media/external/audio/media/88", song.mediaLocator)
            assertEquals("content://media/external/audio/albumart/14", song.artworkLocator)
        }
        val filter = MediaStoreFilter(500, setOf("primary/Voice"))
        gateway.saveFilter(filter)
        assertEquals(filter, AndroidMediaStore(context, MutableSharedFlow()).readFilter())
        gateway.saveFilter(null)
        assertEquals(MediaStoreFilter(), gateway.readFilter())
        provider.failed = true
        assertFailsWith<IllegalStateException> { gateway.query(ImportScanProgressSink.NoOp) }
        Unit
    }

    @Test
    @Config(sdk = [29, 35])
    fun modernProviderCanSupplyOrRejectOptionalDataColumn() = runBlocking {
        val provider = Robolectric.setupContentProvider(AudioProvider::class.java, "media")
        val gateway = AndroidMediaStore(RuntimeEnvironment.getApplication(), MutableSharedFlow())
        suspend fun read() = gateway.query(ImportScanProgressSink.NoOp).single().candidate
        provider.volume = "EXTERNAL"
        provider.directory = null
        val fallback = read()
        assertEquals("7942-b7df/Music/Test.mp3", fallback.relativePath)
        assertEquals("content://media/external/audio/media/88", fallback.mediaLocator)

        provider.volume = "external_primary"
        provider.directory = "Albums/"
        provider.rejectData = true
        val modern = read()
        assertEquals("primary/Albums/Test.mp3", modern.relativePath)
        assertEquals("content://media/external_primary/audio/media/88", modern.mediaLocator)
    }

    class AudioProvider : ContentProvider() {
        var failed = false
        var volume = "7942-b7df"
        var directory: String? = "Music/"
        var rejectData = false
        override fun onCreate() = true
        override fun getType(uri: Uri) = "audio/mpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected write")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Unexpected write")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
            error("Unexpected write")

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): MatrixCursor? {
            if (failed) return null
            assertNull(selection)
            assertEquals("content://media/external/audio/media", uri.toString())
            val columns = requireNotNull(projection)
            require(!rejectData || "_data" !in columns) { "Unsupported _data" }
            val cursor = MatrixCursor(columns)
            for (name in listOf("Test.mp3", "other.txt")) {
                val row = cursor.newRow()
                for (column in columns) row.add(when (column) {
                    "_id" -> 88L
                    "_display_name" -> name
                    "_data" -> "/mnt/media_rw/7942-B7DF/Music/$name"
                    "volume_name" -> volume
                    "relative_path" -> directory
                    "date_modified" -> 123L
                    "_size" -> 4_000_000L
                    "duration" -> 210_000L
                    "album_id" -> 14L
                    else -> null
                })
            }
            return cursor
        }
    }
}
