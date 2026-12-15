package top.iwesley.lyn.music.platform

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.uiText
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.Settings
import androidx.annotation.RequiresApi
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.GlobalDiagnosticLogger
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CancellationException

internal data class AndroidStorageRoot(
    val label: String,
    val root: File?,
    val isRemovable: Boolean,
    val uiLabel: UiText? = null,
    val volumeId: String? = null,
    val treeUri: Uri? = null,
) {
    init {
        require((root == null) != (treeUri == null))
    }

    val reference: String get() = root?.absolutePath ?: requireNotNull(treeUri).toString()
    val displayPath: String get() = root?.absolutePath ?: DocumentsContract.getTreeDocumentId(requireNotNull(treeUri))
}

internal fun hasManageAllFilesAccess(context: Context): Boolean {
    // Some systems have no primary volume while storage is starting up. SAF grants still work.
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || tryDirectoryRead { Environment.isExternalStorageManager() } == true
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

internal data class AndroidVolume(
    val directory: File?,
    val uuid: String?,
    val description: String = "",
)

internal fun resolveStorageVolumeDirectoryByReflection(volume: Any, logger: DiagnosticLogger? = null): File? {
    val path = tryDirectoryRead(logger, "getPath") { volume.javaClass.getMethod("getPath").invoke(volume) as? String }
    if (!path.isNullOrBlank()) return File(path)
    return listOf("getDirectory", "getPathFile").firstNotNullOfOrNull { method ->
        tryDirectoryRead(logger, method) { volume.javaClass.getMethod(method).invoke(volume) as? File }
            ?.also { logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-path fallback=$method" } }
    }
}

internal fun readStorageVolumes(
    manager: Any,
    sdk: Int,
    logger: DiagnosticLogger? = null,
    publicVolumes: () -> List<StorageVolume>,
): List<StorageVolume> = buildList {
    if (sdk < Build.VERSION_CODES.R) {
        val raw = tryDirectoryRead(logger, "getVolumeList") {
            manager.javaClass.getMethod("getVolumeList").invoke(manager) as? Array<*>
        }
        val reflected = raw?.filterIsInstance<StorageVolume>().orEmpty()
        logger?.info(LOCAL_IMPORT_LOG_TAG) {
            "storage-volumes method=getVolumeList returned=${raw?.size} volumes=${reflected.size}"
        }
        // Keep the reflected paths first. The public API can report additional USB volumes.
        addAll(reflected)
    }
    val volumes = tryDirectoryRead(logger, "getStorageVolumes", publicVolumes)
    logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-volumes method=getStorageVolumes returned=${volumes?.size}" }
    addAll(volumes.orEmpty())
}

private fun Context.storageVolumes(logger: DiagnosticLogger? = null): List<AndroidVolume> {
    val manager = tryDirectoryRead(logger, "StorageManager") { getSystemService(StorageManager::class.java) }
    if (manager == null) {
        logger?.warn(LOCAL_IMPORT_LOG_TAG) { "storage-manager unavailable" }
        return emptyList()
    }
    return readStorageVolumes(manager, Build.VERSION.SDK_INT, logger) { manager.storageVolumes }
        .mapIndexed { index, volume ->
            val directory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tryDirectoryRead(logger, "getDirectory") { volume.directory }
            } else {
                resolveStorageVolumeDirectoryByReflection(volume, logger)
            }
            val uuid = tryDirectoryRead(logger, "getUuid") { volume.uuid }?.takeIf { it.isNotBlank() }
            val primary = (uuid == null && tryDirectoryRead(logger, "isPrimary") { volume.isPrimary } == true) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    tryDirectoryRead(logger, "isEmulated") { volume.isEmulated } == true)
            val id = if (primary) PRIMARY_VOLUME_ID else uuid
            logger?.info(LOCAL_IMPORT_LOG_TAG) {
                val mappedId = if (id == uuid) "" else " id=$id"
                "storage-volume index=$index path=$directory uuid=$uuid$mappedId " +
                    "state=${tryDirectoryRead { volume.state }} removable=${tryDirectoryRead { volume.isRemovable }}"
            }
            AndroidVolume(
                directory = directory,
                uuid = id,
                description = tryDirectoryRead { volume.getDescription(this) }.orEmpty(),
            )
        }
}

private fun File.isReadableStoragePath(logger: DiagnosticLogger?, requireDirectory: Boolean = true): Boolean =
    tryDirectoryRead(logger, "check-root") {
        val exists = exists()
        val readable = if (exists) canRead() else null
        val directory = if (requireDirectory && readable == true) isDirectory else null
        val accessible = readable == true && (!requireDirectory || directory == true)
        if (!accessible) {
            logger?.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-check path=$path exists=$exists canRead=${readable ?: "skipped"} isDirectory=${directory ?: "skipped"}"
            }
        }
        accessible
    } == true

// Deduplicate mounts without a UUID using only the top level, never as a saved music source ID.
private fun File.fallbackVolumeId(logger: DiagnosticLogger?): String {
    val fingerprint = tryDirectoryRead(logger, "fingerprint") {
        buildString {
            append(totalSpace)
            for (name in list().orEmpty()) {
                val child = File(this@fallbackVolumeId, name)
                append(child.name)
                if (child.isFile) append(child.length())
                append(child.lastModified())
            }
        }
    } ?: absolutePath
    return UUID.nameUUIDFromBytes(fingerprint.toByteArray()).toString()
}

internal fun collectStorageRoots(
    primary: File,
    volumes: List<AndroidVolume>,
    sdk: Int,
    storage: File = File(STORAGE_ROOT_PATH),
    logger: DiagnosticLogger? = null,
): List<AndroidStorageRoot> {
    val legacy = sdk < Build.VERSION_CODES.R
    val roots = mutableListOf<AndroidStorageRoot>()
    val seenIds = mutableSetOf<String>()
    val reportedPaths = mutableSetOf<File>()
    val candidates = linkedSetOf<File>()

    fun add(root: File, id: String?, description: String = "") {
        logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-root action=add path=$root id=$id" }
        if (id == PRIMARY_VOLUME_ID) {
            roots += AndroidStorageRoot("内置存储", root, false, uiText(Res.string.folder_picker_internal_storage), id)
            return
        }
        roots += AndroidStorageRoot(
            label = description.ifBlank { "U 盘 ${root.name}" },
            root = root,
            isRemovable = true,
            uiLabel = if (description.isBlank()) uiText(Res.string.folder_picker_usb_drive_named, root.name) else null,
            volumeId = id,
        )
    }

    // A system volume with an ID is listed before any attempt to read its contents.
    for (volume in volumes) {
        val reported = volume.directory
        val id = volume.uuid
        if (reported == null) {
            logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-root action=skip id=$id reason=no-path" }
            continue
        }
        if (id == null) {
            candidates.add(reported)
            continue
        }
        val path = if (legacy && reported.path.startsWith("/mnt/") && id != PRIMARY_VOLUME_ID) {
            val alias = File(storage, id)
            val selected = if (alias.isReadableStoragePath(logger, requireDirectory = false)) alias else reported
            logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-alias reported=$reported alias=$alias selected=$selected" }
            selected
        } else reported
        reportedPaths += path
        if (seenIds.add(id.lowercase())) {
            add(path, id, volume.description)
        } else {
            logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-root action=skip path=$path id=$id reason=duplicate-id" }
        }
    }
    // Some systems only expose internal storage through Environment.
    if (PRIMARY_VOLUME_ID !in seenIds && primary !in reportedPaths && primary.isReadableStoragePath(logger)) {
        reportedPaths += primary
        add(primary, PRIMARY_VOLUME_ID)
    }
    if (legacy) {
        val names = tryDirectoryRead(logger, "list-storage") { storage.list() }
        logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-list path=$storage entries=${names?.size}" }
        for (name in names.orEmpty()) {
            if (name == "self" || name == "emulated") continue
            candidates.add(File(storage, name))
        }
    }
    val seenFingerprints = mutableSetOf<String>()
    for (path in candidates) {
        val id = path.name.takeIf { path.parentFile == storage }
        val skipReason = when {
            path in reportedPaths -> "duplicate-path"
            legacy && id != null && id.lowercase() in seenIds -> "duplicate-id"
            !path.isReadableStoragePath(logger) -> "failed-check"
            !seenFingerprints.add(path.fallbackVolumeId(logger)) -> "duplicate-fingerprint"
            else -> null
        }
        if (skipReason == null) {
            add(path, id)
        } else {
            logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-root action=skip path=$path reason=$skipReason" }
        }
    }
    return roots
}

@Suppress("DEPRECATION")
internal fun listAndroidStorageRoots(
    context: Context,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
): List<AndroidStorageRoot> {
    val volumes = context.storageVolumes(logger)
    val direct = collectStorageRoots(
        Environment.getExternalStorageDirectory(), volumes, Build.VERSION.SDK_INT, logger = logger,
    )
    val grants = context.authorizedStorageRoots(direct, volumes, logger)
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "storage-roots sdk=${Build.VERSION.SDK_INT} direct=${direct.size} authorized=${grants.size}"
    }
    return (direct + grants).sortedWith(compareBy<AndroidStorageRoot> { it.isRemovable }.thenBy { it.label.lowercase() })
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

// A selected descendant has a document ID different from the persisted tree grant.
internal fun selectedDocumentId(uri: Uri): String =
    if (uri.pathSegments.getOrNull(2) == "document") DocumentsContract.getDocumentId(uri)
    else DocumentsContract.getTreeDocumentId(uri)

private fun Context.readableTreeGrants(logger: DiagnosticLogger? = null): List<Uri> =
    tryDirectoryRead(logger, "persistedUriPermissions") { contentResolver.persistedUriPermissions }.orEmpty()
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .map { it.uri }

// One snapshot per browser listing or import. A grant can cover a folder inside a directly visible disk.
@Suppress("DEPRECATION")
internal class AndroidFolderReader(private val context: Context) {
    private val primary by lazy { Environment.getExternalStorageDirectory() }
    private val volumes by lazy { context.storageVolumes() }
    private val directAccess by lazy { hasDirectLocalFileReadAccess(context) }
    private val roots by lazy { collectStorageRoots(primary, volumes, Build.VERSION.SDK_INT) }
    private val grants by lazy {
        context.readableTreeGrants().mapNotNull { uri ->
            fileFor(uri)?.let { it to uri }
        }.sortedByDescending { it.first.path.length }
    }

    fun canScanLocalDirectory(file: File, allowTreeGrant: Boolean = true): Boolean {
        return directAccess || (allowTreeGrant && grantFor(file) != null) ||
            roots.any { it.isRemovable && it.root != null && file.isWithinOrSame(it.root) }
    }

    private fun fileFor(uri: Uri): File? {
        if (uri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY) return null
        val documentId = tryDirectoryRead { selectedDocumentId(uri) } ?: return null
        val id = documentId.substringBefore(':')
        val root = if (id.equals(PRIMARY_VOLUME_ID, ignoreCase = true)) {
            primary
        } else {
            roots.firstOrNull { it.volumeId.equals(id, ignoreCase = true) }?.root
                ?: return null
        }
        val relative = documentId.substringAfter(':', "").trim('/')
        return File(root, relative).takeIf { it.isWithinOrSame(root) }
    }

    private fun grantFor(directory: File): Uri? {
        val (folder, grant) = grants.firstOrNull { directory.startsWith(it.first) } ?: return null
        if (folder == directory) return grant
        val relative = directory.relativeTo(folder).invariantSeparatorsPath
        val id = DocumentsContract.getTreeDocumentId(grant)
        val childId = if (id.endsWith(':')) id + relative else "$id/$relative"
        return DocumentsContract.buildDocumentUriUsingTree(grant, childId)
    }

    // Keep file locators for directly readable songs so tag editing remains available.
    fun trackUri(reference: String): Uri {
        if (reference.startsWith('/')) return Uri.fromFile(File(reference))
        val uri = Uri.parse(reference)
        if (directAccess) {
            val file = fileFor(uri)
            if (file != null && file.isFile && file.canRead()) return Uri.fromFile(file)
        }
        return uri
    }

    fun children(
        reference: String,
        forPicker: Boolean = false,
        logger: DiagnosticLogger? = null,
    ): List<AndroidFolderEntry>? {
        val file = if (reference.startsWith('/')) File(reference) else null
        val tree = if (file == null) Uri.parse(reference) else grantFor(file)
        val documents = tree?.let { context.listTreeChildren(it, logger = logger) }
        logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-read method=SAF matched=${tree != null} entries=${documents?.size}" }
        if (!documents.isNullOrEmpty()) return documents

        val directory = file ?: tree?.let { fileFor(it) } ?: return documents
        // A tree grant alone does not authorize a direct filesystem fallback.
        if (tree != null && !canScanLocalDirectory(directory, allowTreeGrant = false)) return documents
        val files = directory.listDirectoryCompat(logger) ?: return documents
        return files.mapNotNull { child ->
            val isDirectory = child.isDirectory
            if (!isDirectory && !child.isFile) return@mapNotNull null
            AndroidFolderEntry(
                reference = child.absolutePath,
                name = child.name,
                isDirectory = isDirectory,
                size = if (isDirectory) 0 else child.length(),
                modifiedAt = if (isDirectory || forPicker) 0 else child.lastModified(),
            )
        }
    }
}

internal data class AndroidFolderEntry(
    val reference: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val modifiedAt: Long = 0L,
)

private fun Context.authorizedStorageRoots(
    direct: List<AndroidStorageRoot>,
    volumes: List<AndroidVolume>,
    logger: DiagnosticLogger,
): List<AndroidStorageRoot> {
    val grants = readableTreeGrants(logger)
    logger.info(LOCAL_IMPORT_LOG_TAG) { "storage-grants readable=${grants.size}" }
    if (grants.isEmpty()) return emptyList()
    val directAccess = hasDirectLocalFileReadAccess(this)
    return collectAuthorizedRoots(grants, direct.filter { it.isRemovable || directAccess }, volumes, logger) { uri ->
        listTreeChildren(uri, probeOnly = true, logger = logger) != null
    }
}

internal fun collectAuthorizedRoots(
    grants: List<Uri>,
    direct: List<AndroidStorageRoot>,
    volumes: List<AndroidVolume>,
    logger: DiagnosticLogger? = null,
    canOpen: (Uri) -> Boolean,
): List<AndroidStorageRoot> {
    val roots = mutableListOf<AndroidStorageRoot>()
    for ((index, uri) in grants.distinct().withIndex()) {
        if (!DocumentsContract.isTreeUri(uri)) continue
        val documentId = tryDirectoryRead(logger, "getTreeDocumentId") {
            DocumentsContract.getTreeDocumentId(uri)
        } ?: continue
        val id = documentId.substringBefore(':')
        val relative = documentId.substringAfter(':', "").trim('/')
        val primary = id.equals(PRIMARY_VOLUME_ID, ignoreCase = true)
        val volume = volumes.firstOrNull { it.uuid.equals(id, ignoreCase = true) }
        // An unrelated document provider (e.g. cloud storage) is not a local disk.
        if (uri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY && volume == null) {
            logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-grant index=$index action=skip reason=unmatched-provider" }
            continue
        }
        val covered = uri.authority == EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY && direct.any { root ->
            val path = root.root ?: return@any false
            val matches = if (primary) !root.isRemovable else root.volumeId.equals(id, ignoreCase = true)
            matches && (relative.isEmpty() || File(path, relative).isBrowsableDirectory())
        }
        val accessible = if (covered) null else canOpen(uri)
        logger?.info(LOCAL_IMPORT_LOG_TAG) {
            // Never include the granted URI or its relative folder name.
            "storage-grant index=$index volume=${volume?.uuid} subfolder=${relative.isNotEmpty()} " +
                "covered=$covered canOpen=${accessible ?: "skipped"}"
        }
        if (accessible != true) continue
        val name = relative.substringAfterLast('/').ifBlank { volume?.description.orEmpty().ifBlank { id } }
        roots += AndroidStorageRoot(name, null, !primary, volumeId = id, treeUri = uri)
    }
    return roots
}

// DocumentFile.listFiles() can turn a failed provider query into an empty list. Keep those outcomes distinct.
internal fun Context.listTreeChildren(
    uri: Uri,
    probeOnly: Boolean = false,
    logger: DiagnosticLogger? = null,
): List<AndroidFolderEntry>? =
    tryDirectoryRead(logger, "SAF") {
        val id = selectedDocumentId(uri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, id)
        val columns = if (probeOnly) arrayOf(Document.COLUMN_DOCUMENT_ID) else arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            val result = mutableListOf<AndroidFolderEntry>()
            if (!cursor.moveToFirst()) {
                // A removed drive can leave a grant whose child query returns an empty cursor.
                val folder = DocumentsContract.buildDocumentUriUsingTree(uri, id)
                val exists = contentResolver.query(folder, arrayOf(Document.COLUMN_MIME_TYPE), null, null, null)
                    ?.use { it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR }
                if (exists != true) return@use null
            } else if (!probeOnly) {
                do {
                    val childId = cursor.getString(0)
                    result += AndroidFolderEntry(
                        reference = DocumentsContract.buildDocumentUriUsingTree(uri, childId).toString(),
                        name = cursor.getString(1) ?: childId.substringAfterLast('/'),
                        isDirectory = cursor.getString(2) == Document.MIME_TYPE_DIR,
                        size = cursor.getLong(3),
                        modifiedAt = cursor.getLong(4),
                    )
                } while (cursor.moveToNext())
            }
            if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) {
                logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-read method=SAF result=loading" }
                return@use null
            }
            if (cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)) {
                logger?.warn(LOCAL_IMPORT_LOG_TAG) { "storage-read method=SAF result=provider-error" }
                return@use null
            }
            result
        }
    }

internal enum class DirectoryAccess { Unreadable, Empty, NonEmpty }

private inline fun <T> tryDirectoryRead(
    logger: DiagnosticLogger? = null,
    operation: String = "",
    read: () -> T,
): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    // Exception messages can include filenames and document URIs.
    logger?.warn(LOCAL_IMPORT_LOG_TAG) {
        "storage-read-failed operation=$operation error=${failure.javaClass.simpleName} " +
            "cause=${failure.cause?.javaClass?.simpleName}"
    }
    null
}

internal fun File.isBrowsableDirectory(): Boolean = directoryAccess() != DirectoryAccess.Unreadable

internal fun File.directoryAccess(): DirectoryAccess {
    if (tryDirectoryRead { exists() && isDirectory } != true) return DirectoryAccess.Unreadable
    val hasEntries = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        tryDirectoryRead { Files.newDirectoryStream(toPath()).use { it.iterator().hasNext() } }
    } else null
    return when (hasEntries ?: tryDirectoryRead { list()?.isNotEmpty() }) {
        true -> DirectoryAccess.NonEmpty
        false -> DirectoryAccess.Empty
        null -> DirectoryAccess.Unreadable
    }
}

/** Empty is a successful read. Only null means every supported method failed. */
internal fun File.listDirectoryCompat(logger: DiagnosticLogger? = null): List<File>? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) listWithNio(logger)?.let { return it }
    val names = tryDirectoryRead(logger, "File.list") { list() }
    logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-read method=File.list entries=${names?.size}" }
    if (names != null) return names.map { File(this, it) }
    val files = tryDirectoryRead(logger, "File.listFiles") { listFiles() }
    logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-read method=File.listFiles entries=${files?.size}" }
    if (files != null) return files.asList()
    return if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.R) listWithNio(logger) else null
}

@RequiresApi(Build.VERSION_CODES.O)
private fun File.listWithNio(logger: DiagnosticLogger?): List<File>? = tryDirectoryRead(logger, "newDirectoryStream") {
    Files.newDirectoryStream(toPath()).use { stream -> stream.map { it.toFile() } }
}.also { entries ->
    logger?.info(LOCAL_IMPORT_LOG_TAG) { "storage-read method=newDirectoryStream entries=${entries?.size}" }
}

private fun File.isWithinOrSame(root: File): Boolean {
    return canonicalFileOrSelf().startsWith(root.canonicalFileOrSelf())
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

internal const val EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"
private const val PRIMARY_VOLUME_ID = "primary"
private const val STORAGE_ROOT_PATH = "/storage"
private const val FRAMEWORK_PACKAGE_STUBS_PACKAGE = "com.android.tv.frameworkpackagestubs"
private const val FRAMEWORK_PACKAGE_STUBS_MARKER = "frameworkpackagestubs"
private const val LOCAL_IMPORT_LOG_TAG = "LocalImport"
