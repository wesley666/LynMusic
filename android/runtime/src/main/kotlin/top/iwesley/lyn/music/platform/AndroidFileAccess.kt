package top.iwesley.lyn.music.platform

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.uiText
import android.Manifest
import androidx.annotation.RequiresApi
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.provider.Settings
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.GlobalDiagnosticLogger
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.file.Files

internal data class AndroidStorageRoot(
    val label: String,
    val root: File,
    val isRemovable: Boolean,
    val uiLabel: UiText? = null,
)

internal fun hasManageAllFilesAccess(context: Context): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
}

internal fun hasDirectLocalFileAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        hasManageAllFilesAccess(context)
    } else {
        hasLegacyExternalStorageReadWriteAccess(context)
    }
}

internal fun hasDirectLocalFileReadAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        hasManageAllFilesAccess(context)
    } else {
        hasLegacyExternalStorageReadAccess(context)
    }
}

internal fun shouldRequestLegacyDirectLocalFileAccess(context: Context): Boolean {
    return Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q && !hasLegacyExternalStorageReadWriteAccess(context)
}

internal fun legacyDirectLocalFileAccessPermissions(): Array<String> {
    return arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )
}

internal fun legacyDirectLocalFileAccessGrantSummary(grants: Map<String, Boolean>): String {
    return "read=${grants[Manifest.permission.READ_EXTERNAL_STORAGE] == true} " +
        "write=${grants[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true}"
}

internal fun directLocalFileAccessPermissionLabel(): String {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        "“管理所有文件”权限"
    } else {
        "存储读写权限"
    }
}

internal fun buildManageAllFilesAccessIntent(context: Context): Intent {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        return Intent(Settings.ACTION_SETTINGS)
    }
    val appSpecificIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
        data = Uri.parse("package:${context.packageName}")
    }
    return if (appSpecificIntent.resolveActivity(context.packageManager) != null) {
        appSpecificIntent
    } else {
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
    }
}

internal fun canResolveOpenDocumentTree(context: Context): Boolean {
    val packageName = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .resolveActivity(context.packageManager)
        ?.packageName
    return isSupportedOpenDocumentTreePackage(packageName)
}

internal fun isSupportedOpenDocumentTreePackage(packageName: String?): Boolean {
    val normalized = packageName
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: return false
    return !normalized.equals(FRAMEWORK_PACKAGE_STUBS_PACKAGE, ignoreCase = true) &&
        !normalized.contains(FRAMEWORK_PACKAGE_STUBS_MARKER, ignoreCase = true)
}

@Suppress("DEPRECATION")
internal fun listAndroidStorageRoots(
    context: Context,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
): List<AndroidStorageRoot> {
    val primaryRoot = Environment.getExternalStorageDirectory()
    val normalizedPrimary = primaryRoot.canonicalFileOrSelf()
    val roots = linkedMapOf<String, AndroidStorageRoot>()
    val storageRootNames = mutableSetOf<String>()
    val procMountEntries = readProcMountsUsbCandidates(normalizedPrimary)
    val blockDeviceByMountPath = buildMap {
        procMountEntries.forEach { entry ->
            if (isPhysicalBlockDevice(entry.device)) {
                val canonicalPath = File(entry.mountPoint).canonicalFileOrSelf().absolutePath
                if (canonicalPath !in this) {
                    put(canonicalPath, entry.device)
                }
            }
        }
    }
    val addedBlockDevices = mutableSetOf<String>()

    fun addRoot(root: File, label: String, isRemovable: Boolean, source: String, uiLabel: UiText? = null) {
        val browsable = root.isBrowsableDirectory()
        if (!browsable) {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-skip source=$source path=${root.absolutePath} exists=${root.exists()} " +
                    "directory=${root.isDirectory} readable=${root.canRead()} browsable=false"
            }
            return
        }
        val normalizedRoot = root.canonicalFileOrSelf()
        if (isRemovable && isSameOrAncestorOfPrimary(normalizedRoot, normalizedPrimary)) {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-skip-primary source=$source path=${normalizedRoot.absolutePath}"
            }
            return
        }
        if (isRemovable &&
            normalizedRoot.parentFile?.absolutePath == MNT_MEDIA_RW_ROOT_PATH &&
            normalizedRoot.name.lowercase() in storageRootNames
        ) {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-skip-media-rw-duplicate source=$source path=${normalizedRoot.absolutePath}"
            }
            return
        }
        val blockDevice = if (isRemovable) blockDeviceByMountPath[normalizedRoot.absolutePath] else null
        if (blockDevice != null && blockDevice in addedBlockDevices) {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-skip-device-duplicate source=$source device=$blockDevice path=${normalizedRoot.absolutePath}"
            }
            return
        }
        if (!roots.containsKey(normalizedRoot.absolutePath)) {
            roots[normalizedRoot.absolutePath] = AndroidStorageRoot(
                label = label,
                uiLabel = uiLabel,
                root = normalizedRoot,
                isRemovable = isRemovable,
            )
            if (isRemovable && normalizedRoot.parentFile?.absolutePath == STORAGE_ROOT_PATH) {
                storageRootNames += normalizedRoot.name.lowercase()
            }
            if (blockDevice != null) {
                addedBlockDevices += blockDevice
            }
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-add source=$source label=$label path=${normalizedRoot.absolutePath} removable=$isRemovable"
            }
        } else {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-root-duplicate source=$source path=${normalizedRoot.absolutePath}"
            }
        }
    }

    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "storage-root-enumerate-start sdk=${Build.VERSION.SDK_INT} " +
            "hasManageAllFilesAccess=${hasManageAllFilesAccess(context)} " +
            "hasDirectLocalFileAccess=${hasDirectLocalFileAccess(context)} " +
            "hasDirectLocalFileReadAccess=${hasDirectLocalFileReadAccess(context)}"
    }

    addRoot(primaryRoot, label = "内置存储", isRemovable = false, source = "primary", uiLabel = uiText(Res.string.folder_picker_internal_storage))

    val storageVolumeRoots = listStorageVolumeRoots(context, logger)
    storageVolumeRoots.forEach { root ->
        addRoot(
            root = root.root,
            label = root.label,
            uiLabel = root.uiLabel,
            isRemovable = root.isRemovable,
            source = "storage-volume",
        )
    }

    val externalFilesDirs = context.getExternalFilesDirs(null).filterNotNull()
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "external-files-dirs ${externalFilesDirs.joinToString(separator = ";") { it.absolutePath }}"
    }
    externalFilesDirs
        .asSequence()
        .mapNotNull(::extractStorageVolumeRootFromExternalFilesDir)
        .map(File::canonicalFileOrSelf)
        .filterNot { root -> isSameOrAncestorOfPrimary(root, normalizedPrimary) }
        .forEach { root ->
            addRoot(
                root = root,
                label = "U 盘 ${root.name}",
                uiLabel = uiText(Res.string.folder_picker_usb_drive_named, root.name),
                isRemovable = true,
                source = "external-files-dir",
            )
        }

    listProcMountsUsbRoots(
        normalizedPrimary = normalizedPrimary,
        logger = logger,
        prefetchedCandidates = procMountEntries,
    ).forEach { root ->
        addRoot(
            root = root,
            label = "U 盘 ${root.name}",
            uiLabel = uiText(Res.string.folder_picker_usb_drive_named, root.name),
            isRemovable = true,
            source = "proc-mounts",
        )
    }

    listStorageDirectoryFallbackRoots(normalizedPrimary, logger).forEach { root ->
        addRoot(
            root = root,
            label = "U 盘 ${root.name}",
            uiLabel = uiText(Res.string.folder_picker_usb_drive_named, root.name),
            isRemovable = true,
            source = "storage-dir-fallback",
        )
    }

    listMountedUsbFallbackRoots(logger).forEach { root ->
        addRoot(
            root = root,
            label = "U 盘 ${root.name}",
            uiLabel = uiText(Res.string.folder_picker_usb_drive_named, root.name),
            isRemovable = true,
            source = "mnt-usb-fallback",
        )
    }

    return roots.values.sortedWith(
        compareBy<AndroidStorageRoot> { it.isRemovable }
            .thenBy { it.label.lowercase() },
    ).also { sortedRoots ->
        logger.info(LOCAL_IMPORT_LOG_TAG) {
            "storage-root-enumerate-complete roots=${sortedRoots.joinToString(separator = ";") { root ->
                "${root.label}|${root.root.absolutePath}|removable=${root.isRemovable}"
            }}"
        }
    }
}

internal fun hasReadableAndroidUsbStorageRoot(
    context: Context,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
): Boolean {
    return listAndroidStorageRoots(context, logger).any { root ->
        root.isRemovable && root.root.isBrowsableDirectory()
    }
}

internal fun isWithinReadableAndroidUsbStorageRoot(
    context: Context,
    file: File,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
): Boolean {
    val normalizedFile = file.canonicalFileOrSelf()
    val listedRootMatches = listAndroidStorageRoots(context, logger)
        .asSequence()
        .filter { root -> root.isRemovable && root.root.isBrowsableDirectory() }
        .any { root -> normalizedFile.isWithinOrSame(root.root) }
    if (listedRootMatches) return true

    return listMountedUsbFallbackRoots(logger)
        .any { root -> normalizedFile.isWithinOrSame(root) }
}

internal fun persistTreeUriPermission(
    context: Context,
    uri: Uri,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
) {
    persistTreeUriPermissionWith(
        uriDescription = uri.toString(),
        logger = logger,
    ) { flags ->
        context.contentResolver.takePersistableUriPermission(uri, flags)
    }
}

internal fun persistTreeUriPermissionWith(
    uriDescription: String,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
    takePermission: (Int) -> Unit,
) {
    val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
        takePermission(readWriteFlags)
    }.onFailure { readWriteError ->
        logger.warn(LOCAL_IMPORT_LOG_TAG) {
            "persist-tree-uri-rw-failed uri=$uriDescription reason=${readWriteError.message.orEmpty()}"
        }
        runCatching {
            takePermission(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { readError ->
            logger.warn(LOCAL_IMPORT_LOG_TAG) {
                "persist-tree-uri-read-failed uri=$uriDescription reason=${readError.message.orEmpty()}"
            }
        }
    }
}

internal fun resolveAndroidLocalTrackFile(locator: String): File? {
    val value = locator.trim()
    if (value.isBlank()) return null
    return runCatching {
        when {
            value.startsWith("file://", ignoreCase = true) -> File(URI(value))
            value.startsWith("/") -> File(value)
            Regex("^[A-Za-z]:[/\\\\].*").matches(value) -> File(value)
            else -> null
        }
    }.getOrNull()?.takeIf { it.isAbsolute }
}

internal fun resolveAndroidLocalTrackUri(locator: String): Uri? {
    val value = locator.trim()
    if (value.isBlank()) return null
    resolveAndroidLocalTrackFile(value)?.let { file ->
        return Uri.fromFile(file)
    }
    val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return null
    return when (uri.scheme?.lowercase()) {
        "content", "file" -> uri
        else -> null
    }
}

internal fun resolveTreeUriToDirectory(context: Context, treeUri: Uri): File? {
    if (!hasDirectLocalFileReadAccess(context)) return null
    if (treeUri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY) return null
    val documentId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
    val volumeId = documentId.substringBefore(':').trim()
    if (volumeId.isBlank()) return null
    val relativePath = documentId.substringAfter(':', "").trim('/')
    val volumeRoot = resolveStorageVolumeRoot(context, volumeId) ?: return null
    return if (relativePath.isBlank()) volumeRoot else File(volumeRoot, relativePath)
}

@Suppress("DEPRECATION")
private fun resolveStorageVolumeRoot(context: Context, volumeId: String): File? {
    if (volumeId.equals(PRIMARY_VOLUME_ID, ignoreCase = true)) {
        return Environment.getExternalStorageDirectory()
    }
    resolveStorageVolumeRootFromStorageManager(context, volumeId)?.let { return it }
    context.getExternalFilesDirs(null)
        .asSequence()
        .filterNotNull()
        .mapNotNull(::extractStorageVolumeRootFromExternalFilesDir)
        .firstOrNull { root -> root.name.equals(volumeId, ignoreCase = true) }
        ?.let { return it }
    resolveStorageVolumeDirectoryByUuid(volumeId)?.let { return it }
    val primaryRoot = Environment.getExternalStorageDirectory().canonicalFileOrSelf()
    listProcMountsUsbRoots(primaryRoot, GlobalDiagnosticLogger)
        .firstOrNull { root -> root.name.equals(volumeId, ignoreCase = true) }
        ?.let { return it }
    return File(MNT_USB_ROOT_PATH, volumeId).takeIf { it.exists() && it.isDirectory }
}

private fun listStorageVolumeRoots(
    context: Context,
    logger: DiagnosticLogger,
): List<AndroidStorageRoot> {
    val storageManager = context.getSystemService(StorageManager::class.java) ?: return emptyList()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
        return inspectLegacyStorageVolumesByReflection(storageManager, context).mapNotNull { volume ->
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "legacy-storage-volume uuid=${volume.uuid.orEmpty()} state=${volume.state.orEmpty()} " +
                    "primary=${volume.isPrimary} removable=${volume.isRemovable} emulated=${volume.isEmulated} " +
                    "external=${volume.isExternal} directory=${volume.directory?.absolutePath ?: "null"} " +
                    "description=${volume.description}"
            }
            if (!isReadableStorageVolumeState(volume.state) || !volume.isExternal) return@mapNotNull null
            val root = volume.directory ?: return@mapNotNull null
            AndroidStorageRoot(
                label = volume.description.ifBlank { "U 盘 ${root.name}" },
                uiLabel = if (volume.description.isBlank()) uiText(Res.string.folder_picker_usb_drive_named, root.name) else null,
                root = root,
                isRemovable = true,
            )
        }
    }
    return storageManager.storageVolumes.mapNotNull { volume ->
        val directory = volume.directoryCompat()
        val description = volume.descriptionCompat(context)
        val externalVolume = volume.isExternalStorageVolume()
        logger.info(LOCAL_IMPORT_LOG_TAG) {
            "storage-volume uuid=${volume.uuid.orEmpty()} state=${volume.state.orEmpty()} " +
                "primary=${volume.isPrimary} removable=${volume.isRemovable} emulated=${volume.isEmulated} " +
                "external=$externalVolume directory=${directory?.absolutePath ?: "null"} description=$description"
        }
        if (!isReadableStorageVolumeState(volume.state) || !externalVolume) return@mapNotNull null
        val root = directory ?: return@mapNotNull null
        AndroidStorageRoot(
            label = description.ifBlank { "U 盘 ${root.name}" },
            uiLabel = if (description.isBlank()) uiText(Res.string.folder_picker_usb_drive_named, root.name) else null,
            root = root,
            isRemovable = true,
        )
    }
}

private fun resolveStorageVolumeRootFromStorageManager(context: Context, volumeId: String): File? {
    val storageManager = context.getSystemService(StorageManager::class.java) ?: return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
        return inspectLegacyStorageVolumesByReflection(storageManager, context = null).firstNotNullOfOrNull { volume ->
            val idMatches = volume.uuid?.equals(volumeId, ignoreCase = true) == true ||
                volume.directory?.name?.equals(volumeId, ignoreCase = true) == true
            if (idMatches && isReadableStorageVolumeState(volume.state)) {
                volume.directory
            } else {
                null
            }
        }
    }
    return storageManager.storageVolumes.firstNotNullOfOrNull { volume ->
        val uuidMatches = volume.uuid?.equals(volumeId, ignoreCase = true) == true
        if (uuidMatches && isReadableStorageVolumeState(volume.state)) {
            volume.directoryCompat()
        } else {
            null
        }
    }
}

internal data class LegacyStorageVolumeInfo(
    val uuid: String?,
    val state: String?,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val isEmulated: Boolean,
    val directory: File?,
    val description: String,
) {
    val isExternal: Boolean
        get() = isRemovable || (!isPrimary && !isEmulated)
}

internal fun inspectLegacyStorageVolumesByReflection(
    storageManager: Any,
    context: Context?,
): List<LegacyStorageVolumeInfo> {
    val volumes = runCatching {
        storageManager.javaClass.getMethod("getVolumeList").invoke(storageManager) as? Array<*>
    }.getOrNull().orEmpty().filterNotNull()

    return volumes.map { volume ->
        val uuid = runCatching {
            volume.javaClass.getMethod("getUuid").invoke(volume) as? String
        }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val directory = resolveStorageVolumeDirectoryByReflection(volume)
            ?: resolveStorageVolumeDirectoryByUuid(uuid)
        val volumeState = runCatching {
            volume.javaClass.getMethod("getState").invoke(volume) as? String
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val state = volumeState ?: directory?.absolutePath?.let { path ->
            runCatching {
                storageManager.javaClass.getMethod("getVolumeState", String::class.java)
                    .invoke(storageManager, path) as? String
            }.getOrNull()
        }
        val isPrimary = runCatching {
            volume.javaClass.getMethod("isPrimary").invoke(volume) as? Boolean
        }.getOrNull() == true
        val isRemovable = runCatching {
            volume.javaClass.getMethod("isRemovable").invoke(volume) as? Boolean
        }.getOrNull() == true
        val isEmulated = runCatching {
            volume.javaClass.getMethod("isEmulated").invoke(volume) as? Boolean
        }.getOrNull() == true
        val description = if (context != null) {
            runCatching {
                volume.javaClass.getMethod("getDescription", Context::class.java)
                    .invoke(volume, context) as? String
            }.getOrNull().orEmpty()
        } else {
            ""
        }
        LegacyStorageVolumeInfo(
            uuid = uuid,
            state = state,
            isPrimary = isPrimary,
            isRemovable = isRemovable,
            isEmulated = isEmulated,
            directory = directory,
            description = description,
        )
    }
}

internal fun isReadableStorageVolumeState(state: String?): Boolean {
    return state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
}

@RequiresApi(Build.VERSION_CODES.N)
private fun StorageVolume.isExternalStorageVolume(): Boolean {
    return isRemovable || (!isPrimary && !isEmulated)
}

@RequiresApi(Build.VERSION_CODES.N)
private fun StorageVolume.descriptionCompat(context: Context): String {
    return runCatching { getDescription(context).orEmpty() }.getOrDefault("")
}

@RequiresApi(Build.VERSION_CODES.N)
private fun StorageVolume.directoryCompat(): File? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return directory
    }
    resolveStorageVolumeDirectoryByReflection(this)?.let { return it }
    return resolveStorageVolumeDirectoryByUuid(uuid)
}

internal fun resolveStorageVolumeDirectoryByReflection(volume: Any): File? {
    val pathFile = runCatching {
        volume.javaClass.getMethod("getPathFile").invoke(volume) as? File
    }.getOrNull()
    if (pathFile != null) {
        return pathFile
    }
    val pathString = runCatching {
        volume.javaClass.getMethod("getPath").invoke(volume) as? String
    }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
    return pathString?.let(::File)
}

internal fun resolveStorageVolumeDirectoryByUuid(
    uuid: String?,
    storageRoot: File = File(STORAGE_ROOT_PATH),
    mediaRwRoot: File = File(MNT_MEDIA_RW_ROOT_PATH),
): File? {
    val normalizedUuid = uuid?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val candidates = listOf(
        File(storageRoot, normalizedUuid),
        File(mediaRwRoot, normalizedUuid),
    )
    return candidates.firstOrNull { it.isBrowsableDirectory() }
        ?: candidates.firstOrNull { it.exists() && it.isDirectory }
}

internal data class ProcMountUsbCandidate(
    val device: String,
    val mountPoint: String,
)

private fun readProcMountsUsbCandidates(normalizedPrimary: File): List<ProcMountUsbCandidate> {
    val content = readProcMountsContent() ?: return emptyList()
    return parseUsbMountEntriesFromProcMounts(
        procMountsContent = content,
        primaryRootPath = normalizedPrimary.absolutePath,
    )
}

private fun listProcMountsUsbRoots(
    normalizedPrimary: File,
    logger: DiagnosticLogger,
    prefetchedCandidates: List<ProcMountUsbCandidate>? = null,
): List<File> {
    val candidates = prefetchedCandidates ?: run {
        val content = readProcMountsContent()
        if (content == null) {
            logger.info(LOCAL_IMPORT_LOG_TAG) {
                "proc-mounts-unavailable"
            }
            return emptyList()
        }
        parseUsbMountEntriesFromProcMounts(
            procMountsContent = content,
            primaryRootPath = normalizedPrimary.absolutePath,
        )
    }
    val roots = deduplicateBrowsableProcMountRoots(candidates) { it.isBrowsableDirectory() }
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "proc-mounts-usb candidateCount=${candidates.size} " +
            "roots=${roots.joinToString(separator = ";") { it.absolutePath }}"
    }
    return roots
}

internal fun deduplicateBrowsableProcMountRoots(
    candidates: List<ProcMountUsbCandidate>,
    isBrowsable: (File) -> Boolean,
): List<File> {
    val browsableEntries = candidates.mapNotNull { candidate ->
        val file = File(candidate.mountPoint)
        if (!isBrowsable(file)) return@mapNotNull null
        candidate.copy(mountPoint = file.canonicalFileOrSelf().absolutePath)
    }
    val browsableStorageNames = browsableEntries
        .asSequence()
        .map { File(it.mountPoint) }
        .filter { it.parentFile?.absolutePath == STORAGE_ROOT_PATH }
        .map { it.name.lowercase() }
        .toSet()
    val seenPaths = mutableSetOf<String>()
    val seenBlockDevices = mutableSetOf<String>()
    val results = mutableListOf<File>()
    browsableEntries.forEach { entry ->
        val root = File(entry.mountPoint)
        if (root.parentFile?.absolutePath == MNT_MEDIA_RW_ROOT_PATH &&
            root.name.lowercase() in browsableStorageNames
        ) {
            return@forEach
        }
        if (isPhysicalBlockDevice(entry.device) && entry.device in seenBlockDevices) {
            return@forEach
        }
        if (seenPaths.add(root.absolutePath)) {
            if (isPhysicalBlockDevice(entry.device)) {
                seenBlockDevices += entry.device
            }
            results += root
        }
    }
    return results
}

private fun isPhysicalBlockDevice(device: String): Boolean {
    return device.startsWith("/dev/block/")
}

private fun readProcMountsContent(): String? {
    for (path in PROC_MOUNTS_PATHS) {
        val content = runCatching {
            val file = File(path)
            if (file.exists() && file.canRead()) file.readText() else null
        }.getOrNull()
        if (!content.isNullOrBlank()) {
            return content
        }
    }
    return null
}

internal fun parseUsbMountPointsFromProcMounts(
    procMountsContent: String,
    primaryRootPath: String? = null,
): List<String> {
    return parseUsbMountEntriesFromProcMounts(procMountsContent, primaryRootPath)
        .map(ProcMountUsbCandidate::mountPoint)
}

internal fun parseUsbMountEntriesFromProcMounts(
    procMountsContent: String,
    primaryRootPath: String? = null,
): List<ProcMountUsbCandidate> {
    val normalizedPrimary = primaryRootPath?.trimEnd('/')
    val storageMounts = linkedMapOf<String, ProcMountUsbCandidate>()
    val otherUsbMounts = linkedMapOf<String, ProcMountUsbCandidate>()
    val mediaRwMounts = linkedMapOf<String, ProcMountUsbCandidate>()

    procMountsContent.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isBlank() || line.startsWith("#")) return@forEach
        val fields = line.split(' ', '\t').filter { it.isNotEmpty() }
        if (fields.size < 3) return@forEach
        val device = unescapeProcMountPath(fields[0])
        val mountPoint = unescapeProcMountPath(fields[1]).trimEnd('/')
        val fsType = fields[2].lowercase()
        if (mountPoint.isBlank() || !isUsbCandidateFilesystemType(fsType)) return@forEach
        if (isAndroidScopedSubMount(mountPoint)) return@forEach
        if (normalizedPrimary != null &&
            (mountPoint == normalizedPrimary || normalizedPrimary.startsWith("$mountPoint/"))
        ) {
            return@forEach
        }
        val candidate = ProcMountUsbCandidate(device = device, mountPoint = mountPoint)
        when (classifyUsbMountPoint(mountPoint)) {
            UsbMountPointCategory.STORAGE -> if (mountPoint !in storageMounts) storageMounts[mountPoint] = candidate
            UsbMountPointCategory.OTHER_USB -> if (mountPoint !in otherUsbMounts) otherUsbMounts[mountPoint] = candidate
            UsbMountPointCategory.MEDIA_RW -> if (mountPoint !in mediaRwMounts) mediaRwMounts[mountPoint] = candidate
            UsbMountPointCategory.NONE -> Unit
        }
    }

    val result = linkedMapOf<String, ProcMountUsbCandidate>()
    storageMounts.forEach { (path, candidate) -> if (path !in result) result[path] = candidate }
    otherUsbMounts.forEach { (path, candidate) -> if (path !in result) result[path] = candidate }
    mediaRwMounts.forEach { (path, candidate) -> if (path !in result) result[path] = candidate }
    return result.values.toList()
}

internal fun unescapeProcMountPath(path: String): String {
    if (!path.contains('\\')) return path
    val bytes = ByteArrayOutputStream(path.length)
    var index = 0
    while (index < path.length) {
        if (path[index] == '\\' && index + 3 < path.length) {
            val octal = path.substring(index + 1, index + 4)
            if (octal.all { it in '0'..'7' }) {
                bytes.write(octal.toInt(8))
                index += 4
                continue
            }
        }
        val codePoint = path.codePointAt(index)
        val charCount = Character.charCount(codePoint)
        if (codePoint < 0x80) {
            bytes.write(codePoint)
        } else {
            val encoded = path.substring(index, index + charCount).toByteArray(Charsets.UTF_8)
            bytes.write(encoded, 0, encoded.size)
        }
        index += charCount
    }
    return bytes.toString(Charsets.UTF_8.name())
}

private enum class UsbMountPointCategory {
    STORAGE,
    OTHER_USB,
    MEDIA_RW,
    NONE,
}

private fun isAndroidScopedSubMount(mountPoint: String): Boolean {
    return mountPoint.endsWith("/Android/data") ||
        mountPoint.contains("/Android/data/") ||
        mountPoint.endsWith("/Android/obb") ||
        mountPoint.contains("/Android/obb/")
}

private fun classifyUsbMountPoint(mountPoint: String): UsbMountPointCategory {
    if (!mountPoint.startsWith("/")) return UsbMountPointCategory.NONE
    if (mountPoint.startsWith("$STORAGE_ROOT_PATH/")) {
        val relative = mountPoint.removePrefix("$STORAGE_ROOT_PATH/")
        val segments = relative.split('/').filter { it.isNotEmpty() }
        val firstSegment = segments.firstOrNull()?.lowercase().orEmpty()
        if (firstSegment.isBlank() || firstSegment in IGNORED_STORAGE_ENTRIES) {
            return UsbMountPointCategory.NONE
        }
        return when {
            segments.size == 1 && firstSegment != EXTERNAL_STORAGE_CONTAINER_NAME -> UsbMountPointCategory.STORAGE
            segments.size == 2 && firstSegment == EXTERNAL_STORAGE_CONTAINER_NAME -> UsbMountPointCategory.STORAGE
            else -> UsbMountPointCategory.NONE
        }
    }
    if (mountPoint.startsWith("$MNT_MEDIA_RW_ROOT_PATH/")) {
        val relative = mountPoint.removePrefix("$MNT_MEDIA_RW_ROOT_PATH/")
        return if (relative.isNotBlank() && !relative.contains('/')) {
            UsbMountPointCategory.MEDIA_RW
        } else {
            UsbMountPointCategory.NONE
        }
    }
    if (mountPoint.startsWith("$MNT_ROOT_PATH/")) {
        val relative = mountPoint.removePrefix("$MNT_ROOT_PATH/")
        val firstSegment = relative.substringBefore('/').lowercase()
        return if (isUsbMountSegmentName(firstSegment)) {
            UsbMountPointCategory.OTHER_USB
        } else {
            UsbMountPointCategory.NONE
        }
    }
    val topSegment = mountPoint.removePrefix("/").substringBefore('/').lowercase()
    return if (isTopLevelUsbMountSegmentName(topSegment)) {
        UsbMountPointCategory.OTHER_USB
    } else {
        UsbMountPointCategory.NONE
    }
}

private fun isUsbCandidateFilesystemType(fsType: String): Boolean {
    return fsType in USB_CANDIDATE_FILESYSTEM_TYPES
}

private fun isUsbMountSegmentName(segment: String): Boolean {
    if (segment.isBlank()) return false
    return segment == "usb" ||
        segment.startsWith("usb_") ||
        segment.startsWith("usbhost") ||
        segment.startsWith("usbdisk") ||
        segment.startsWith("usbdrive") ||
        segment.startsWith("usbotg") ||
        segment.startsWith("udisk") ||
        segment == "otg" ||
        segment.startsWith("otg_") ||
        segment == "external_sd" ||
        segment == "extsd" ||
        segment == "ext_sd" ||
        segment == "external_storage" ||
        USB_NUMBERED_SEGMENT_REGEX.matches(segment) ||
        OTG_NUMBERED_SEGMENT_REGEX.matches(segment) ||
        BLOCK_DEVICE_MOUNT_SEGMENT_REGEX.matches(segment)
}

private fun isTopLevelUsbMountSegmentName(segment: String): Boolean {
    if (segment.isBlank()) return false
    return segment.startsWith("udisk") ||
        segment.startsWith("usbdisk") ||
        segment.startsWith("usb_storage") ||
        segment.startsWith("usbhost") ||
        segment.startsWith("usbdrive") ||
        segment.startsWith("usbotg") ||
        USB_NUMBERED_SEGMENT_REGEX.matches(segment)
}

private fun listStorageDirectoryFallbackRoots(
    normalizedPrimary: File,
    logger: DiagnosticLogger,
    storageRoot: File = File(STORAGE_ROOT_PATH),
): List<File> {
    val roots = collectStorageDirectoryFallbackRoots(
        storageRoot = storageRoot,
        normalizedPrimary = normalizedPrimary,
    )
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "storage-dir-fallback parent=${storageRoot.absolutePath} exists=${storageRoot.exists()} " +
            "browsable=${storageRoot.isBrowsableDirectory()} roots=${roots.joinToString(separator = ";") { it.absolutePath }}"
    }
    return roots
}

internal fun collectStorageDirectoryFallbackRoots(
    storageRoot: File,
    normalizedPrimary: File,
): List<File> {
    val children = storageRoot.listFiles().orEmpty()
    val results = linkedSetOf<File>()
    children.forEach { child ->
        val name = child.name.lowercase()
        if (name in IGNORED_STORAGE_ENTRIES) return@forEach
        if (!child.isBrowsableDirectory()) return@forEach
        val normalizedChild = child.canonicalFileOrSelf()
        if (isSameOrAncestorOfPrimary(normalizedChild, normalizedPrimary)) return@forEach
        if (name == EXTERNAL_STORAGE_CONTAINER_NAME) {
            normalizedChild.listFiles()
                .orEmpty()
                .filter { it.hasReadableDirectoryEntries() && !isSameOrAncestorOfPrimary(it.canonicalFileOrSelf(), normalizedPrimary) }
                .mapTo(results, File::canonicalFileOrSelf)
        } else if (normalizedChild.hasReadableDirectoryEntries()) {
            results += normalizedChild
        }
    }
    return results.toList()
}

private fun listMountedUsbFallbackRoots(
    logger: DiagnosticLogger,
    mntRoot: File = File(MNT_ROOT_PATH),
): List<File> {
    val usbRoot = File(mntRoot, "usb")
    val roots = collectMountedUsbFallbackRoots(mntRoot)
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "mnt-usb-fallback parent=${usbRoot.absolutePath} exists=${usbRoot.exists()} directory=${usbRoot.isDirectory} " +
            "readable=${usbRoot.canRead()} roots=${roots.joinToString(separator = ";") { it.absolutePath }}"
    }
    return roots
}

internal fun collectMountedUsbFallbackRoots(mntRoot: File): List<File> {
    val results = linkedSetOf<File>()

    val usbContainer = File(mntRoot, "usb")
    usbContainer.listFiles()
        .orEmpty()
        .filter { it.isBrowsableDirectory() }
        .mapTo(results, File::canonicalFileOrSelf)

    val usbStorageContainer = File(mntRoot, "usb_storage")
    usbStorageContainer.listFiles()
        .orEmpty()
        .filter { it.isBrowsableDirectory() }
        .forEach { child ->
            if (child.name.startsWith("USB_DISK", ignoreCase = true)) {
                val entries = child.listFiles().orEmpty()
                val udiskEntries = entries.filter { entry ->
                    entry.isDirectory && USB_DISK_PARTITION_NAME_REGEX.matches(entry.name)
                }
                if (udiskEntries.isNotEmpty()) {
                    udiskEntries
                        .filter { nested -> nested.hasReadableDirectoryEntries() }
                        .mapTo(results, File::canonicalFileOrSelf)
                } else if (entries.any { entry -> entry.isFile || entry.hasReadableDirectoryEntries() }) {
                    results += child.canonicalFileOrSelf()
                }
            } else if (child.hasReadableDirectoryEntries()) {
                results += child.canonicalFileOrSelf()
            }
        }

    val usbHostContainer = File(mntRoot, "usbhost")
    usbHostContainer.listFiles()
        .orEmpty()
        .filter { it.hasReadableDirectoryEntries() }
        .mapTo(results, File::canonicalFileOrSelf)

    mntRoot.listFiles()
        .orEmpty()
        .filter { child ->
            val name = child.name.lowercase()
            name !in MNT_USB_CONTAINER_NAMES &&
                isUsbMountSegmentName(name) &&
                child.hasReadableDirectoryEntries()
        }
        .mapTo(results, File::canonicalFileOrSelf)

    val mediaRwContainer = File(mntRoot, "media_rw")
    mediaRwContainer.listFiles()
        .orEmpty()
        .filter { it.isBrowsableDirectory() }
        .mapTo(results, File::canonicalFileOrSelf)

    return results.toList()
}

internal fun extractStorageVolumeRootFromExternalFilesDir(externalFilesDir: File): File? {
    val normalizedPath = externalFilesDir.absolutePath.replace('\\', '/')
    val androidDataIndex = normalizedPath.indexOf("/Android/data/")
    if (androidDataIndex > 0) {
        val candidatePath = normalizedPath.substring(0, androidDataIndex)
        if (candidatePath.isNotBlank() &&
            candidatePath != "/" &&
            candidatePath != STORAGE_ROOT_PATH &&
            candidatePath != MNT_ROOT_PATH
        ) {
            return File(candidatePath)
        }
    }
    var current: File? = externalFilesDir
    while (current != null) {
        val parentPath = current.parentFile?.absolutePath
        if (parentPath == STORAGE_ROOT_PATH || parentPath == MNT_USB_ROOT_PATH) {
            return current
        }
        current = current.parentFile
    }
    return null
}

internal fun File.isBrowsableDirectory(): Boolean {
    if (!exists() || !isDirectory) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return runCatching {
            Files.newDirectoryStream(toPath()).use { true }
        }.getOrDefault(false)
    }
    return runCatching { list() != null }.getOrDefault(false)
}

private fun File.hasReadableDirectoryEntries(): Boolean {
    if (!exists() || !isDirectory) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return runCatching {
            Files.newDirectoryStream(toPath()).use { stream -> stream.iterator().hasNext() }
        }.getOrDefault(false)
    }
    return runCatching { list()?.isNotEmpty() == true }.getOrDefault(false)
}

private fun isSameOrAncestorOfPrimary(candidate: File, normalizedPrimary: File): Boolean {
    val candidatePath = candidate.canonicalFileOrSelf().absolutePath
    val primaryPath = normalizedPrimary.canonicalFileOrSelf().absolutePath
    return candidatePath == primaryPath || primaryPath.startsWith(candidatePath + File.separator)
}

private fun File.isWithinOrSame(root: File): Boolean {
    val rootPath = root.canonicalFileOrSelf().absolutePath
    val filePath = canonicalFileOrSelf().absolutePath
    return filePath == rootPath || filePath.startsWith(rootPath + File.separator)
}

private fun File.canonicalFileOrSelf(): File {
    return runCatching { canonicalFile }.getOrDefault(absoluteFile)
}

private fun hasLegacyExternalStorageReadWriteAccess(context: Context): Boolean {
    return legacyDirectLocalFileAccessPermissions().all { permission ->
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}

private fun hasLegacyExternalStorageReadAccess(context: Context): Boolean {
    return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

private const val EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"
private const val PRIMARY_VOLUME_ID = "primary"
private const val STORAGE_ROOT_PATH = "/storage"
private const val MNT_ROOT_PATH = "/mnt"
private const val MNT_USB_ROOT_PATH = "/mnt/usb"
private const val MNT_MEDIA_RW_ROOT_PATH = "/mnt/media_rw"
private const val EXTERNAL_STORAGE_CONTAINER_NAME = "external_storage"
private const val FRAMEWORK_PACKAGE_STUBS_PACKAGE = "com.android.tv.frameworkpackagestubs"
private const val FRAMEWORK_PACKAGE_STUBS_MARKER = "frameworkpackagestubs"
private const val LOCAL_IMPORT_LOG_TAG = "LocalImport"

private val PROC_MOUNTS_PATHS = listOf("/proc/self/mounts", "/proc/mounts")
private val IGNORED_STORAGE_ENTRIES = setOf("emulated", "self", "knox-emulated", "enc_emulated", "sdcard0")
private val MNT_USB_CONTAINER_NAMES = setOf("usb", "usb_storage", "usbhost", "media_rw")
private val USB_CANDIDATE_FILESYSTEM_TYPES = setOf(
    "vfat",
    "fat",
    "fat32",
    "msdos",
    "exfat",
    "texfat",
    "sdfat",
    "ntfs",
    "ntfs3",
    "tntfs",
    "fuseblk",
    "fuse",
    "sdcardfs",
    "esdfs",
    "ext2",
    "ext3",
    "ext4",
    "f2fs",
    "hfs",
    "hfsplus",
    "iso9660",
    "udf",
)
private val USB_NUMBERED_SEGMENT_REGEX = Regex("^usb\\d+$")
private val OTG_NUMBERED_SEGMENT_REGEX = Regex("^otg\\d+$")
private val BLOCK_DEVICE_MOUNT_SEGMENT_REGEX = Regex("^sd[a-z]\\d*$")
private val USB_DISK_PARTITION_NAME_REGEX = Regex("^udisk\\d+$", RegexOption.IGNORE_CASE)
