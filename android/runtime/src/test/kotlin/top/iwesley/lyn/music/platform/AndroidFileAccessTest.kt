package top.iwesley.lyn.music.platform

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.StorageVolumeBuilder
import top.iwesley.lyn.music.core.model.ImportScanFailure
import top.iwesley.lyn.music.core.model.UiTextException

class AndroidFileAccessTest {
    private val primary = File("/storage/emulated/0")
    private val uuid = "7942-87DF"
    private val vendor = File("/mnt/usb1")

    @Test
    fun `unknown states and missing UUIDs are allowed but explicitly detached paths cannot be scanned`() {
        for (state in listOf(null, "", Environment.MEDIA_UNKNOWN, Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)) {
            assertTrue(AndroidVolume(vendor, null, state).available)
        }
        for (state in listOf(Environment.MEDIA_UNMOUNTED, Environment.MEDIA_REMOVED, Environment.MEDIA_EJECTING)) {
            val volumes = listOf(AndroidVolume(vendor, uuid, state))
            assertTrue(isDetachedStoragePath(File(vendor, "Music"), volumes))
            assertTrue(isDetachedStoragePath(File("/storage/" + uuid), volumes))
            assertFalse(isDetachedStoragePath(File("/mnt/usb10"), volumes))
        }
    }

    @Test
    fun `picker retains the current drive across other changes and leaves a removed or replaced drive`() {
        val builtIn = AndroidStorageRoot("internal", primary, false)
        val first = AndroidStorageRoot("A", vendor, true, volumeId = uuid)
        val second = AndroidStorageRoot("B", File("/mnt/usb2"), true, volumeId = "ABCD-EF01")
        assertEquals(builtIn, listOf(builtIn, first, second).findPickerRoot(builtIn))
        assertEquals(first, listOf(builtIn, first).findPickerRoot(first))
        assertNull(listOf(builtIn, second).findPickerRoot(first))
        assertNull(listOf(second.copy(root = vendor)).findPickerRoot(first))
    }

    @Test
    fun `failed root aborts import and failed children are reported for retention`() {
        val root = Files.createTempDirectory("lyn-import").toFile()
        try {
            val failures = mutableListOf<ImportScanFailure>()
            val skipped = mutableListOf<String>()
            val missing = File(root, "missing")
            assertFailsWith<UiTextException> { missing.listDirectoryCompat().orReportReadFailure("", failures, skipped) }
            assertTrue(failures.isEmpty())
            assertTrue(missing.listDirectoryCompat().orReportReadFailure("missing", failures, skipped).isEmpty())
            assertEquals("missing", failures.single().relativePath)
            assertEquals(listOf("missing"), skipped)
            assertTrue(root.listDirectoryCompat().orReportReadFailure("", failures, skipped).isEmpty())
            val song = File(root, "song.mp3").apply { createNewFile() }
            assertEquals(listOf(song), root.listDirectoryCompat().orReportReadFailure("", failures, skipped))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `open document tree package rejects framework package stubs`() {
        assertFalse(isSupportedOpenDocumentTreePackage("com.android.tv.frameworkpackagestubs"))
    }

    @Test
    fun `open document tree package rejects package names containing framework package stubs marker`() {
        assertFalse(isSupportedOpenDocumentTreePackage("com.oem.frameworkpackagestubs.documents"))
    }

    @Test
    fun `open document tree package accepts regular documents ui package`() {
        assertTrue(isSupportedOpenDocumentTreePackage("com.google.android.documentsui"))
    }

    @Test
    fun `open document tree package rejects missing package names`() {
        assertFalse(isSupportedOpenDocumentTreePackage(null))
        assertFalse(isSupportedOpenDocumentTreePackage(""))
        assertFalse(isSupportedOpenDocumentTreePackage("   "))
    }

    @Test
    fun `reflection resolves storage volume directory via getPathFile and getPath`() {
        val pathFileVolume = object {
            @Suppress("unused")
            fun getPathFile(): File = File("/storage/E81A-2B3C")
        }
        val directoryVolume = object {
            @Suppress("unused")
            fun getDirectory(): File = File("/mnt/removable")
        }
        val pathStringVolume = object {
            @Suppress("unused")
            fun getPath(): String = "/mnt/usb_storage/USB_DISK0/udisk0"
        }
        val emptyVolume = Any()

        assertEquals(File("/storage/E81A-2B3C"), resolveStorageVolumeDirectoryByReflection(pathFileVolume))
        assertEquals(File("/mnt/usb_storage/USB_DISK0/udisk0"), resolveStorageVolumeDirectoryByReflection(pathStringVolume))
        assertEquals(File("/mnt/removable"), resolveStorageVolumeDirectoryByReflection(directoryVolume))
        assertNull(resolveStorageVolumeDirectoryByReflection(emptyVolume))
    }

    @Test
    fun `persistTreeUriPermissionWith falls back to read-only when read-write fails`() {
        val attemptedFlags = mutableListOf<Int>()
        val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        persistTreeUriPermissionWith("content://com.android.externalstorage.documents/tree/1234-5678%3A") { flags ->
            attemptedFlags += flags
            if (flags == readWriteFlags) {
                throw SecurityException("Read-only USB volume")
            }
        }

        assertEquals(
            listOf(readWriteFlags, Intent.FLAG_GRANT_READ_URI_PERMISSION),
            attemptedFlags,
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AndroidFileAccessCompatTest {
    private val id = "7942-87DF"
    private val authority = "com.android.externalstorage.documents"
    private val grant get() = DocumentsContract.buildTreeDocumentUri(authority, "$id:Music")

    @Test
    fun `legacy uses reflection before public API and Android 11 skips reflection`() {
        val volume = StorageVolumeBuilder(id, File("/mnt/disk"), "USB", Process.myUserHandle(), "mounted")
            .setFsUuid(id).setIsPrimary(false).setIsRemovable(true).build()
        val manager = object {
            var calls = 0
            @Suppress("unused")
            fun getVolumeList(): Array<StorageVolume> {
                calls++
                return arrayOf(volume)
            }
        }
        assertEquals(listOf(volume), readStorageVolumes(manager, 27) { error("Unexpected fallback") })
        assertEquals(listOf(volume), readStorageVolumes(Any(), 29) { listOf(volume) })
        assertEquals(emptyList(), readStorageVolumes(manager, 30) { emptyList() })
        assertEquals(1, manager.calls)
    }

    @Test
    fun `legacy unmounted status is checked against the same public volume only`() {
        fun volume(path: String, uuid: String?, state: String) =
            StorageVolumeBuilder(path, File(path), "USB", Process.myUserHandle(), state)
                .apply { if (uuid != null) setFsUuid(uuid) }
                .setIsPrimary(false).setIsRemovable(true).build()

        val manager = object {
            @Suppress("unused")
            fun getVolumeList() = arrayOf(
                volume("/mnt/disk", id, "unmounted"),
                volume("/mnt/second", null, "unmounted"),
                volume("/mnt/removed", "ABCD-1234", "unmounted"),
            )
        }
        val result = readStorageVolumes(manager, 27) {
            listOf(
                volume("/storage/$id", id, "mounted_ro"),
                volume("/mnt/second", null, "mounted"),
                volume("/mnt/removed", "OTHER", "mounted"),
            )
        }
        assertEquals(listOf("mounted_ro", "mounted", "unmounted"), result.map { it.state })
        assertEquals("unmounted", readStorageVolumes(manager, 27) { emptyList() }.first().state)
    }

    @Test
    @Config(sdk = [27, 35])
    fun `system reported read only drive appears once and can be imported without broad access`() {
        val app: Application = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(app.getSystemService(StorageManager::class.java))
        val disk = Files.createTempDirectory("usb-read-only").toFile()
        try {
            val volume = StorageVolumeBuilder(id, disk, "USB", Process.myUserHandle(), "mounted_ro")
                .setFsUuid(id).setIsPrimary(false).setIsRemovable(true).build()
            shadowOf(manager).addStorageVolume(volume)
            val match = listAndroidStorageRoots(app).single { it.root == disk.canonicalFile }
            assertEquals(id, match.volumeId)
            assertTrue(match.isRemovable)
            assertTrue(AndroidFolderReader(app).canScanLocalDirectory(disk))
        } finally {
            shadowOf(manager).resetStorageVolumeList()
            disk.deleteRecursively()
        }
    }

    @Test
    fun `old systems prefer the readable storage alias and list unreported disks only once`() {
        val temp = Files.createTempDirectory("volumes").toFile()
        try {
            val storage = File(temp, "storage").apply { mkdirs() }
            val primary = File(storage, "emulated/0").apply { mkdirs() }
            File(storage, "self").mkdir()
            val alias = File(storage, id).apply { mkdir() }
            val extra = File(storage, "SECOND").apply { mkdir() }
            val volumes = listOf(AndroidVolume(File("/mnt/media_rw/$id"), id, "mounted_ro", "My USB"))
            val roots = collectStorageRoots(primary, volumes, 27, storage)
            assertEquals(listOf(primary, alias, extra).map { it.canonicalFile }, roots.map { requireNotNull(it.root) })
            assertEquals("My USB", roots[1].label)
            val removed = listOf(volumes.single().copy(state = "removed"))
            assertEquals(listOf(primary, extra).map { it.canonicalFile }, collectStorageRoots(primary, removed, 27, storage).map { requireNotNull(it.root) })
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `unavailable alias does not hide the system reported mnt path`() {
        val temp = Files.createTempDirectory("missing-alias").toFile()
        try {
            val reported = object : File("/mnt/media_rw/$id") {
                override fun exists() = true
                override fun isDirectory() = true
                override fun list() = arrayOf("Music")
            }
            val roots = collectStorageRoots(
                File(temp, "primary"), listOf(AndroidVolume(reported, id, "mounted")), 27, File(temp, "storage"),
            )
            assertEquals(reported.canonicalFile, roots.single().root)
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `reported custom paths survive missing UUID and unknown state without probing neighboring mounts`() {
        val temp = Files.createTempDirectory("reported").toFile()
        try {
            val primary = File(temp, "primary").apply { mkdir() }
            val vendor = File(temp, "vendor").apply { mkdir() }
            File(vendor, "Album").mkdir()
            File(temp, "other").mkdir()
            val volumes = listOf(AndroidVolume(vendor, null, null), AndroidVolume(vendor, null, "unknown"))
            for (sdk in listOf(24, 27, 29, 30, 35)) {
                val roots = collectStorageRoots(primary, volumes, sdk, File(temp, "storage"))
                assertEquals(vendor.canonicalFile, roots.single { it.isRemovable }.root)
            }
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    @Config(sdk = [35])
    fun `Android 11 and later use only reported directories without scanning storage or synthesizing aliases`() {
        val temp = Files.createTempDirectory("modern").toFile()
        try {
            val primary = File(temp, "primary").apply { mkdir() }
            val storage = File(temp, "storage")
            File(storage, id).mkdirs()
            val directory = File(temp, "real").apply { mkdir() }
            val volumes = listOf(AndroidVolume(directory, id, "mounted"))
            assertEquals(directory.canonicalFile, collectStorageRoots(primary, volumes, 35, storage).single { it.isRemovable }.root)
            assertEquals(listOf(primary.canonicalFile), collectStorageRoots(primary, emptyList(), 30, storage).map { requireNotNull(it.root) })
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun `grants are limited to readable folders and not duplicated by direct access`() {
        val other = DocumentsContract.buildTreeDocumentUri(authority, "$id:Photos")
        val roots = collectAuthorizedRoots(listOf(grant, grant, other), emptyList(), emptyList()) { it == grant }
        assertEquals(grant, roots.single().treeUri)
        assertEquals("Music", roots.single().label)
        assertTrue(collectAuthorizedRoots(listOf(grant), emptyList(), listOf(AndroidVolume(null, id, "removed"))) { true }.isEmpty())
        val disk = Files.createTempDirectory("direct").toFile()
        try {
            val direct = listOf(AndroidStorageRoot("USB", disk, true, volumeId = id))
            assertEquals(1, collectAuthorizedRoots(listOf(grant), direct, emptyList()) { true }.size)
            File(disk, "Music").mkdir()
            assertTrue(collectAuthorizedRoots(listOf(grant), direct, emptyList()) { true }.isEmpty())
        } finally {
            disk.deleteRecursively()
        }
    }

    @Test
    @Config(sdk = [27, 35])
    fun `picker and import use the granted subfolder first and fall back per directory`() {
        val app: Application = RuntimeEnvironment.getApplication()
        val manager = requireNotNull(app.getSystemService(StorageManager::class.java))
        val provider = Robolectric.setupContentProvider(MusicProvider::class.java, authority)
        val disk = Files.createTempDirectory("usb-grant").toFile().canonicalFile
        val music = File(disk, "Music").apply { mkdir() }
        val album = File(music, "Album").apply { mkdir() }
        File(album, "song.mp3").createNewFile()
        File(music, "partial.mp3").createNewFile()
        val volume = StorageVolumeBuilder(id, disk, "USB", Process.myUserHandle(), "mounted")
            .setFsUuid(id).setIsPrimary(false).setIsRemovable(true).build()
        shadowOf(manager).addStorageVolume(volume)
        app.contentResolver.takePersistableUriPermission(grant, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            val reader = AndroidFolderReader(app)
            val entry = requireNotNull(reader.children(music.path, forPicker = true)).single()
            assertEquals("Album", entry.name)
            assertEquals("$id:Music/Album", selectedDocumentId(Uri.parse(entry.reference)))
            assertEquals(listOf(entry), reader.children(music.path))
            assertEquals(listOf(entry), reader.children(grant.toString()))
            val song = requireNotNull(reader.children(entry.reference)).single()
            assertEquals(Uri.fromFile(File(album, "song.mp3")), reader.trackUri(song.reference))
            val safOnly = DocumentsContract.buildDocumentUriUsingTree(grant, "$id:Music/only-in-saf.mp3")
            assertEquals(safOnly, reader.trackUri(safOnly.toString()))
            provider.online = false
            assertEquals(setOf("Album", "partial.mp3"), reader.children(grant.toString())?.map { it.name }?.toSet())
        } finally {
            app.contentResolver.releasePersistableUriPermission(grant, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            shadowOf(manager).resetStorageVolumeList()
            disk.deleteRecursively()
        }
    }

    @Test
    @Config(sdk = [27, 35])
    fun `authorized subfolder selection keeps its document ID and stays within the original grant`() {
        val app: Application = RuntimeEnvironment.getApplication()
        val provider = Robolectric.setupContentProvider(MusicProvider::class.java, authority)
        app.contentResolver.takePersistableUriPermission(grant, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals("Music", listAndroidStorageRoots(app).single { it.treeUri == grant }.label)
        val entry = requireNotNull(app.listTreeChildren(grant)).single()
        assertTrue(entry.isDirectory)
        val selected = Uri.parse(entry.reference)
        assertEquals("$id:Music", DocumentsContract.getTreeDocumentId(selected))
        assertEquals("$id:Music/Album", selectedDocumentId(selected))
        assertEquals(emptyList(), app.listTreeChildren(selected))
        app.contentResolver.releasePersistableUriPermission(grant, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertFalse(listAndroidStorageRoots(app).any { it.treeUri == grant })
        provider.online = false
        assertNull(app.listTreeChildren(selected))
        val skipped = mutableListOf<String>()
        val failures = mutableListOf<ImportScanFailure>()
        app.listTreeChildren(selected).orReportReadFailure("Album", failures, skipped)
        assertEquals(listOf("Album"), skipped)
        assertEquals("Album", failures.single().relativePath)
    }


    class MusicProvider : ContentProvider() {
        var online = true
        override fun onCreate() = true
        override fun getType(uri: Uri) = DocumentsContract.Document.MIME_TYPE_DIR
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected write")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Unexpected write")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
            error("Unexpected write")

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): MatrixCursor? {
            if (!online) return null
            val columns = requireNotNull(projection)
            val cursor = MatrixCursor(columns)
            val parent = DocumentsContract.getDocumentId(uri)
            if (uri.lastPathSegment == "children" && parent.endsWith("/Album")) return cursor
            val row = cursor.newRow()
            for (column in columns) {
                row.add(
                    when (column) {
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID -> "$parent/Album"
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME -> "Album"
                        DocumentsContract.Document.COLUMN_MIME_TYPE -> DocumentsContract.Document.MIME_TYPE_DIR
                        else -> 0L
                    },
                )
            }
            return cursor
        }
    }

    @Test
    fun `successful empty listFiles does not trigger a second read`() {
        val directory = object : File("/mnt/empty") {
            override fun listFiles(): Array<File> = emptyArray()
            override fun list(): Array<String> = throw AssertionError("Unexpected fallback")
        }
        assertEquals(emptyList(), directory.listDirectoryCompat())
    }

    @Test
    @Config(sdk = [24, 27])
    fun `legacy list recovers unavailable NIO and listFiles despite a false canRead`() {
        val directory = object : File("/mnt/lyn-test-missing") {
            override fun exists() = true
            override fun isDirectory() = true
            override fun canRead() = false
            override fun listFiles(): Array<File>? = throw SecurityException()
            override fun list(): Array<String> = arrayOf("Music")
        }
        assertEquals(DirectoryAccess.NonEmpty, directory.directoryAccess())
        assertEquals(listOf(File(directory, "Music")), directory.listDirectoryCompat())
    }

    @Test
    fun `NIO can list a directory when both legacy APIs return null`() {
        val root = Files.createTempDirectory("lyn-nio").toFile()
        try {
            val directory = object : File(root.path) {
                override fun listFiles(): Array<File>? = null
                override fun list(): Array<String>? = null
            }
            assertEquals(DirectoryAccess.Empty, directory.directoryAccess())
            assertEquals(emptyList(), directory.listDirectoryCompat())
            val song = File(root, "song.flac").apply { createNewFile() }
            assertEquals(listOf(song), directory.listDirectoryCompat())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `mount bursts coalesce and unregister cancels a pending refresh`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val main = shadowOf(app.mainLooper)
        val mount = Intent(Intent.ACTION_MEDIA_MOUNTED, Uri.parse("file:///storage/7942-87DF"))
        val unmount = Intent(Intent.ACTION_MEDIA_UNMOUNTED, mount.data)
        val before = shadowOf(app).registeredReceivers.toList()
        var refreshes = 0
        val unregister = app.observeStorageChanges { refreshes++ }
        try {
            app.sendBroadcast(unmount)
            main.idleFor(200, TimeUnit.MILLISECONDS)
            app.sendBroadcast(mount)
            main.idleFor(299, TimeUnit.MILLISECONDS)
            assertEquals(0, refreshes)
            main.idleFor(1, TimeUnit.MILLISECONDS)
            assertEquals(1, refreshes)
            app.sendBroadcast(unmount)
            main.idle()
        } finally {
            unregister()
        }
        assertEquals(before, shadowOf(app).registeredReceivers.toList())
        main.idleFor(300, TimeUnit.MILLISECONDS)
        assertEquals(1, refreshes)
        app.sendBroadcast(mount)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        assertEquals(1, refreshes)
    }
}
