package top.iwesley.lyn.music.platform

import android.content.Intent
import android.os.Environment
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidFileAccessTest {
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
    fun `readable storage volume state accepts mounted read write volumes`() {
        assertTrue(isReadableStorageVolumeState(Environment.MEDIA_MOUNTED))
    }

    @Test
    fun `readable storage volume state accepts mounted read only volumes`() {
        assertTrue(isReadableStorageVolumeState(Environment.MEDIA_MOUNTED_READ_ONLY))
    }

    @Test
    fun `readable storage volume state rejects unavailable volumes`() {
        assertFalse(isReadableStorageVolumeState(Environment.MEDIA_UNMOUNTED))
        assertFalse(isReadableStorageVolumeState(null))
    }

    @Test
    fun `reflection resolves storage volume directory via getPathFile and getPath`() {
        val pathFileVolume = object {
            @Suppress("unused")
            fun getPathFile(): File = File("/storage/E81A-2B3C")
        }
        val pathStringVolume = object {
            @Suppress("unused")
            fun getPath(): String = "/mnt/usb_storage/USB_DISK0/udisk0"
        }
        val emptyVolume = Any()

        assertEquals(File("/storage/E81A-2B3C"), resolveStorageVolumeDirectoryByReflection(pathFileVolume))
        assertEquals(File("/mnt/usb_storage/USB_DISK0/udisk0"), resolveStorageVolumeDirectoryByReflection(pathStringVolume))
        assertNull(resolveStorageVolumeDirectoryByReflection(emptyVolume))
    }

    @Test
    fun `uuid fallback resolves storage path first and falls back to media_rw`() {
        val tempRoot = Files.createTempDirectory("lyn-usb-uuid-test").toFile()
        try {
            val storageRoot = File(tempRoot, "storage").apply { mkdirs() }
            val mediaRwRoot = File(tempRoot, "mnt/media_rw").apply { mkdirs() }

            val storageUuid = File(storageRoot, "1234-5678").apply { mkdirs() }
            File(mediaRwRoot, "1234-5678").mkdirs()
            val mediaRwOnly = File(mediaRwRoot, "ABCD-EF01").apply { mkdirs() }

            assertEquals(
                storageUuid,
                resolveStorageVolumeDirectoryByUuid("1234-5678", storageRoot, mediaRwRoot),
            )
            assertEquals(
                mediaRwOnly,
                resolveStorageVolumeDirectoryByUuid("ABCD-EF01", storageRoot, mediaRwRoot),
            )
            assertNull(resolveStorageVolumeDirectoryByUuid("MISSING", storageRoot, mediaRwRoot))
            assertNull(resolveStorageVolumeDirectoryByUuid("   ", storageRoot, mediaRwRoot))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `extract storage volume root handles nested Android 8_1 vendor paths`() {
        assertEquals(
            File("/storage/E81A-2B3C"),
            extractStorageVolumeRootFromExternalFilesDir(
                File("/storage/E81A-2B3C/Android/data/top.iwesley.lyn.music/files"),
            ),
        )
        assertEquals(
            File("/mnt/usb_storage/USB_DISK0/udisk0"),
            extractStorageVolumeRootFromExternalFilesDir(
                File("/mnt/usb_storage/USB_DISK0/udisk0/Android/data/top.iwesley.lyn.music/files"),
            ),
        )
        assertEquals(
            File("/storage/external_storage/sda1"),
            extractStorageVolumeRootFromExternalFilesDir(
                File("/storage/external_storage/sda1/Android/data/top.iwesley.lyn.music/files"),
            ),
        )
        assertEquals(
            File("/mnt/usb/sda1"),
            extractStorageVolumeRootFromExternalFilesDir(File("/mnt/usb/sda1/Music")),
        )
    }

    @Test
    fun `proc mounts parser finds Android 8_1 USB drives and filters internal or scoped sub-mounts`() {
        val procMounts = """
            /dev/block/bootdevice/by-name/system /system ext4 ro,relatime 0 0
            /dev/block/bootdevice/by-name/userdata /data ext4 rw,nosuid,nodev 0 0
            tmpfs /storage/self tmpfs rw,nosuid,nodev 0 0
            /data/media /storage/emulated sdcardfs rw,nosuid,nodev 0 0
            /data/media /mnt/runtime/default/emulated sdcardfs rw,nosuid,nodev 0 0
            /dev/block/vold/public:8,1 /mnt/media_rw/E81A-2B3C vfat rw,dirsync 0 0
            /mnt/media_rw/E81A-2B3C /storage/E81A-2B3C sdcardfs rw,nosuid,nodev 0 0
            /mnt/media_rw/E81A-2B3C/Android/data /storage/E81A-2B3C/Android/data fuse rw 0 0
            /mnt/media_rw/E81A-2B3C/Android/obb /storage/E81A-2B3C/Android/obb fuse rw 0 0
            /dev/block/vold/public:8,2 /mnt/media_rw/ONLY-MEDIA exfat rw 0 0
            /dev/block/sda1 /storage/external_storage/sda1 vfat rw 0 0
            /dev/block/sda1 /mnt/usb_storage/USB_DISK0/udisk0 vfat rw 0 0
            /dev/block/sdb1 /mnt/usbhost/Storage01 fuseblk rw 0 0
            /dev/block/sdc1 /mnt/usb/USB\040DRIVE ntfs rw 0 0
            /dev/block/sdd1 /mnt/udisk0 texfat ro 0 0
            /dev/block/sde1 /mnt/sda1 vfat rw 0 0
            /dev/block/sdf1 /udisk vfat rw 0 0
            /dev/block/mmcblk0p1 /mnt/vendor/persist ext4 rw 0 0
            /data/media /mnt/sdcard sdcardfs rw 0 0
            tmpfs /mnt/usb/empty-tmp tmpfs rw 0 0
        """.trimIndent()

        val roots = parseUsbMountPointsFromProcMounts(
            procMountsContent = procMounts,
            primaryRootPath = "/storage/emulated/0",
        )

        assertEquals(
            listOf(
                "/storage/E81A-2B3C",
                "/storage/external_storage/sda1",
                "/mnt/usb_storage/USB_DISK0/udisk0",
                "/mnt/usbhost/Storage01",
                "/mnt/usb/USB DRIVE",
                "/mnt/udisk0",
                "/mnt/sda1",
                "/udisk",
                "/mnt/media_rw/E81A-2B3C",
                "/mnt/media_rw/ONLY-MEDIA",
            ),
            roots,
        )
    }

    @Test
    fun `unescapeProcMountPath decodes ASCII, UTF-8 octal, and emoji surrogate pairs`() {
        assertEquals("/mnt/usb/My USB Drive", unescapeProcMountPath("/mnt/usb/My\\040USB\\040Drive"))
        assertEquals("/mnt/usb/音乐", unescapeProcMountPath("/mnt/usb/\\351\\237\\263\\344\\271\\220"))
        assertEquals("/mnt/usb/🎵 Drive", unescapeProcMountPath("/mnt/usb/🎵\\040Drive"))
    }

    @Test
    fun `deduplicateBrowsableProcMountRoots deduplicates shared block devices and media_rw only when higher-priority mount is browsable`() {
        val candidates = parseUsbMountEntriesFromProcMounts(
            procMountsContent = """
                /dev/block/sda1 /storage/external_storage/sda1 vfat rw 0 0
                /dev/block/sda1 /mnt/usb_storage/USB_DISK0/udisk0 vfat rw 0 0
                /dev/block/sdb1 /mnt/usbhost/Storage01 exfat rw 0 0
                /dev/block/vold/public:8,1 /mnt/media_rw/E81A-2B3C vfat rw 0 0
                /mnt/media_rw/E81A-2B3C /storage/E81A-2B3C sdcardfs rw 0 0
            """.trimIndent(),
            primaryRootPath = "/storage/emulated/0",
        )

        val allBrowsable = deduplicateBrowsableProcMountRoots(candidates) { true }
        assertEquals(
            listOf(
                File("/storage/external_storage/sda1"),
                File("/storage/E81A-2B3C"),
                File("/mnt/usbhost/Storage01"),
            ),
            allBrowsable,
        )

        val storageBlocked = deduplicateBrowsableProcMountRoots(candidates) { file ->
            !file.path.startsWith("/storage/")
        }
        assertEquals(
            listOf(
                File("/mnt/usb_storage/USB_DISK0/udisk0"),
                File("/mnt/usbhost/Storage01"),
                File("/mnt/media_rw/E81A-2B3C"),
            ),
            storageBlocked,
        )
    }

    @Test
    fun `storage directory fallback lists non-empty external volumes and ignores empty OEM stubs`() {
        val tempRoot = Files.createTempDirectory("lyn-storage-fallback-test").toFile()
        try {
            val storageRoot = File(tempRoot, "storage").apply { mkdirs() }
            val primary = File(storageRoot, "emulated/0").apply { mkdirs() }
            File(storageRoot, "self").mkdirs()
            File(storageRoot, "knox-emulated").mkdirs()
            File(storageRoot, "usbotg").mkdirs() // empty OEM stub should be ignored
            val usbUuid = File(storageRoot, "E81A-2B3C").apply {
                mkdirs()
                File(this, "song.flac").writeText("audio")
            }
            val amlogicDrive = File(storageRoot, "external_storage/sda1").apply {
                mkdirs()
                File(this, "track.mp3").writeText("audio")
            }
            File(storageRoot, "external_storage/empty").mkdirs()

            val roots = collectStorageDirectoryFallbackRoots(
                storageRoot = storageRoot,
                normalizedPrimary = primary.canonicalFile,
            )

            assertEquals(
                setOf(usbUuid.canonicalFile, amlogicDrive.canonicalFile),
                roots.toSet(),
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `mounted usb fallback detects common mnt layouts and ignores empty OEM stubs`() {
        val tempRoot = Files.createTempDirectory("lyn-mnt-fallback-test").toFile()
        try {
            val mntRoot = File(tempRoot, "mnt").apply { mkdirs() }
            val mntUsbDrive = File(mntRoot, "usb/sda1").apply { mkdirs() }
            val rockchipUdisk = File(mntRoot, "usb_storage/USB_DISK0/udisk0").apply {
                mkdirs()
                File(this, "song.flac").writeText("audio")
            }
            val flatUsbDisk = File(mntRoot, "usb_storage/USB_DISK2").apply {
                mkdirs()
                File(this, "root.mp3").writeText("audio")
                File(this, "Music").apply {
                    mkdirs()
                    File(this, "a.flac").writeText("audio")
                }
                File(this, "Podcasts").apply {
                    mkdirs()
                    File(this, "b.mp3").writeText("audio")
                }
                File(this, "udisk-backup").mkdirs()
            }
            val usbHostDrive = File(mntRoot, "usbhost/Storage01").apply {
                mkdirs()
                File(this, "track.mp3").writeText("audio")
            }
            val udiskMounted = File(mntRoot, "udisk1").apply {
                mkdirs()
                File(this, "music.wav").writeText("audio")
            }
            // Empty OEM stubs (including empty USB_DISK*/udisk* containers) and unrelated directories should be ignored
            File(mntRoot, "usb_storage/USB_DISK1/udisk0").mkdirs()
            File(mntRoot, "udisk2").mkdirs()
            File(mntRoot, "usbhost/empty").mkdirs()
            File(mntRoot, "vendor/data").mkdirs()
            File(mntRoot, "sdcard/Music").mkdirs()

            val roots = collectMountedUsbFallbackRoots(mntRoot)

            assertEquals(
                setOf(
                    mntUsbDrive.canonicalFile,
                    rockchipUdisk.canonicalFile,
                    flatUsbDisk.canonicalFile,
                    usbHostDrive.canonicalFile,
                    udiskMounted.canonicalFile,
                ),
                roots.toSet(),
            )
        } finally {
            tempRoot.deleteRecursively()
        }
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

    @Test
    fun `legacy storage manager reflection inspects Android 6 volumes and falls back to getVolumeState`() {
        val primaryVolume = object {
            @Suppress("unused") fun getUuid(): String? = null
            @Suppress("unused") fun getPathFile(): File = File("/storage/emulated/0")
            @Suppress("unused") fun getState(): String = Environment.MEDIA_MOUNTED
            @Suppress("unused") fun isPrimary(): Boolean = true
            @Suppress("unused") fun isRemovable(): Boolean = false
            @Suppress("unused") fun isEmulated(): Boolean = true
        }
        val usbVolume = object {
            @Suppress("unused") fun getUuid(): String = "60A1-2B3C"
            @Suppress("unused") fun getPathFile(): File = File("/storage/60A1-2B3C")
            @Suppress("unused") fun getState(): String = Environment.MEDIA_MOUNTED_READ_ONLY
            @Suppress("unused") fun isPrimary(): Boolean = false
            @Suppress("unused") fun isRemovable(): Boolean = true
            @Suppress("unused") fun isEmulated(): Boolean = false
        }
        val customVendorVolume = object {
            @Suppress("unused") fun getPath(): String = "/mnt/custom_car_usb"
            @Suppress("unused") fun isPrimary(): Boolean = false
            @Suppress("unused") fun isRemovable(): Boolean = false
            @Suppress("unused") fun isEmulated(): Boolean = false
        }
        val fakeStorageManager = object {
            @Suppress("unused")
            fun getVolumeList(): Array<Any> = arrayOf(primaryVolume, usbVolume, customVendorVolume)

            @Suppress("unused")
            fun getVolumeState(path: String): String =
                if (path == "/mnt/custom_car_usb") Environment.MEDIA_MOUNTED else Environment.MEDIA_UNMOUNTED
        }

        val inspected = inspectLegacyStorageVolumesByReflection(fakeStorageManager, context = null)

        assertEquals(3, inspected.size)
        assertFalse(inspected[0].isExternal)

        assertEquals("60A1-2B3C", inspected[1].uuid)
        assertEquals(File("/storage/60A1-2B3C"), inspected[1].directory)
        assertEquals(Environment.MEDIA_MOUNTED_READ_ONLY, inspected[1].state)
        assertTrue(inspected[1].isExternal)

        assertEquals(File("/mnt/custom_car_usb"), inspected[2].directory)
        assertEquals(Environment.MEDIA_MOUNTED, inspected[2].state)
        assertTrue(inspected[2].isExternal)

        assertEquals(emptyList(), inspectLegacyStorageVolumesByReflection(Any(), context = null))
    }
}
