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
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.GlobalDiagnosticLogger
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import java.io.File
import java.net.URI
import java.nio.file.Files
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
    val state: String?,
    val description: String = "",
) {
    val available: Boolean
        get() = state.isNullOrBlank() || state == Environment.MEDIA_UNKNOWN ||
            state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
}

internal fun resolveStorageVolumeDirectoryByReflection(volume: Any): File? {
    val path = tryDirectoryRead { volume.javaClass.getMethod("getPath").invoke(volume) as? String }
    if (!path.isNullOrBlank()) return File(path)
    return listOf("getDirectory", "getPathFile").firstNotNullOfOrNull { method ->
        tryDirectoryRead { volume.javaClass.getMethod(method).invoke(volume) as? File }
    }
}

internal fun readStorageVolumes(
    manager: Any,
    sdk: Int,
    publicVolumes: () -> List<StorageVolume>,
): List<StorageVolume> {
    if (sdk < Build.VERSION_CODES.R) {
        val reflected = tryDirectoryRead { manager.javaClass.getMethod("getVolumeList").invoke(manager) as? Array<*> }
            ?.filterIsInstance<StorageVolume>().orEmpty()
        if (reflected.isNotEmpty()) {
            // getVolumeList() can mask a mounted disk as unmounted when the app has only a tree grant.
            val actual by lazy { tryDirectoryRead(publicVolumes).orEmpty() }
            return reflected.map { volume ->
                if (tryDirectoryRead { volume.state } != Environment.MEDIA_UNMOUNTED) return@map volume
                val id = tryDirectoryRead { volume.uuid }?.takeIf { it.isNotBlank() }
                val path = resolveStorageVolumeDirectoryByReflection(volume)
                actual.firstOrNull { candidate ->
                    val otherId = tryDirectoryRead { candidate.uuid }
                    if (id != null && !otherId.isNullOrBlank()) id.equals(otherId, ignoreCase = true)
                    else path != null && path == resolveStorageVolumeDirectoryByReflection(candidate)
                } ?: volume
            }
        }
    }
    return tryDirectoryRead(publicVolumes).orEmpty()
}

private fun Context.externalVolumes(): List<AndroidVolume> {
    val manager = tryDirectoryRead { getSystemService(StorageManager::class.java) } ?: return emptyList()
    return readStorageVolumes(manager, Build.VERSION.SDK_INT) { manager.storageVolumes }
        .filter { volume -> tryDirectoryRead { !volume.isPrimary } == true }
        .map { volume ->
            val directory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tryDirectoryRead { volume.directory }
            } else {
                resolveStorageVolumeDirectoryByReflection(volume)
            }
            AndroidVolume(
                directory = directory?.takeIf { it.isAbsolute },
                uuid = tryDirectoryRead { volume.uuid }?.trim()
                    ?.takeIf { volumeIdPattern.matches(it) && it.lowercase() !in RESERVED_VOLUME_IDS },
                state = tryDirectoryRead { volume.state },
                description = tryDirectoryRead { volume.getDescription(this) }.orEmpty(),
            )
        }
}

private fun AndroidVolume.storageAlias(storage: File): File? =
    uuid?.let { File(storage, it) }

private fun AndroidVolume.browsablePath(legacy: Boolean, storage: File): File? {
    val reported = directory ?: return null
    if (legacy && reported.path.startsWith("/mnt/")) {
        storageAlias(storage)?.takeIf { it.isBrowsableDirectory() }?.let { return it }
    }
    return reported.takeIf { it.isBrowsableDirectory() }
}

internal fun collectStorageRoots(
    primary: File,
    volumes: List<AndroidVolume>,
    sdk: Int,
    storage: File = File(STORAGE_ROOT_PATH),
): List<AndroidStorageRoot> {
    val legacy = sdk < Build.VERSION_CODES.R
    val roots = linkedMapOf<File, AndroidStorageRoot>()
    val seenIds = mutableSetOf<String>()
    val blocked = volumes.filterNot { it.available }
        .flatMap { listOfNotNull(it.directory, it.storageAlias(storage)) }
        .mapTo(mutableSetOf(), File::canonicalFileOrSelf)
    val primaryRoot = primary.canonicalFileOrSelf()
    if (primaryRoot.isBrowsableDirectory()) {
        roots[primaryRoot] = AndroidStorageRoot(
            "内置存储", primaryRoot, false, uiText(Res.string.folder_picker_internal_storage),
        )
    }

    fun add(path: File, id: String?, description: String = "") {
        val root = path.canonicalFileOrSelf()
        if (root in roots || root in blocked || primaryRoot.startsWith(root)) return
        if (id != null && !seenIds.add(id.lowercase())) return
        roots[root] = AndroidStorageRoot(
            label = description.ifBlank { "U 盘 ${root.name}" },
            root = root,
            isRemovable = true,
            uiLabel = if (description.isBlank()) uiText(Res.string.folder_picker_usb_drive_named, root.name) else null,
            volumeId = id,
        )
    }

    for (volume in volumes) {
        if (!volume.available) continue
        val path = volume.browsablePath(legacy, storage) ?: continue
        val id = volume.uuid ?: path.name.takeIf { path.parentFile == storage }
        add(path, id, volume.description)
    }
    // Before Android 11 the storage service can omit a volume exposed under /storage.
    if (legacy) {
        for (name in tryDirectoryRead { storage.list() }.orEmpty()) {
            if (name == "self" || name == "emulated" || name.lowercase() in seenIds) continue
            val child = File(storage, name)
            if (child !in blocked && child.isBrowsableDirectory()) add(child, name)
        }
    }
    return roots.values.toList()
}

@Suppress("DEPRECATION")
internal fun listAndroidStorageRoots(
    context: Context,
    logger: DiagnosticLogger = GlobalDiagnosticLogger,
): List<AndroidStorageRoot> {
    val volumes = context.externalVolumes()
    val direct = collectStorageRoots(Environment.getExternalStorageDirectory(), volumes, Build.VERSION.SDK_INT)
    val grants = context.authorizedStorageRoots(direct, volumes)
    logger.info(LOCAL_IMPORT_LOG_TAG) {
        "storage-roots sdk=${Build.VERSION.SDK_INT} direct=${direct.size} authorized=${grants.size}"
    }
    return (direct + grants).sortedWith(compareBy<AndroidStorageRoot> { it.isRemovable }.thenBy { it.label.lowercase() })
}

private fun AndroidVolume.containsPath(file: File): Boolean =
    listOfNotNull(directory, storageAlias(File(STORAGE_ROOT_PATH))).any { file.isWithinOrSame(it) }

internal fun isDetachedStoragePath(file: File, volumes: List<AndroidVolume>): Boolean =
    volumes.any { !it.available && it.containsPath(file) }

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

private fun Context.readableTreeGrants(): List<Uri> =
    tryDirectoryRead { contentResolver.persistedUriPermissions }.orEmpty()
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .map { it.uri }

// One snapshot per browser listing or import. A grant can cover a folder inside a directly visible disk.
@Suppress("DEPRECATION")
internal class AndroidFolderReader(private val context: Context) {
    private val primary by lazy { Environment.getExternalStorageDirectory() }
    private val volumes by lazy { context.externalVolumes() }
    private val directAccess by lazy { hasDirectLocalFileReadAccess(context) }
    private val roots by lazy { collectStorageRoots(primary, volumes, Build.VERSION.SDK_INT) }
    private val grants by lazy {
        context.readableTreeGrants().mapNotNull { uri ->
            fileFor(uri)?.let { it to uri }
        }.sortedByDescending { it.first.path.length }
    }

    fun canScanLocalDirectory(file: File, allowTreeGrant: Boolean = true): Boolean {
        if (isDetachedStoragePath(file, volumes)) return false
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
            // A granted subfolder can still be opened when the disk root cannot be listed.
            roots.firstOrNull { it.volumeId.equals(id, ignoreCase = true) }?.root
                ?: volumes.firstOrNull { it.available && it.uuid.equals(id, ignoreCase = true) }?.directory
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

    fun children(reference: String, forPicker: Boolean = false): List<AndroidFolderEntry>? {
        val file = if (reference.startsWith('/')) File(reference) else null
        val tree = if (file == null) Uri.parse(reference) else grantFor(file)
        val documents = tree?.let { context.listTreeChildren(it) }
        if (!documents.isNullOrEmpty()) return documents

        val directory = file ?: tree?.let { fileFor(it) } ?: return documents
        // A tree grant alone does not authorize a direct filesystem fallback.
        if (tree != null && !canScanLocalDirectory(directory, allowTreeGrant = false)) return documents
        val files = directory.listDirectoryCompat() ?: return documents
        return files.mapNotNull { child ->
            val isDirectory = child.isDirectory
            if (forPicker && !child.canRead()) {
                if (!isDirectory || (grantFor(child) == null && !child.isBrowsableDirectory())) return@mapNotNull null
            }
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
): List<AndroidStorageRoot> {
    val grants = readableTreeGrants()
    if (grants.isEmpty()) return emptyList()
    val directAccess = hasDirectLocalFileReadAccess(this)
    return collectAuthorizedRoots(grants, direct.filter { it.isRemovable || directAccess }, volumes) { uri ->
        listTreeChildren(uri, probeOnly = true) != null
    }
}

internal fun collectAuthorizedRoots(
    grants: List<Uri>,
    direct: List<AndroidStorageRoot>,
    volumes: List<AndroidVolume>,
    canOpen: (Uri) -> Boolean,
): List<AndroidStorageRoot> {
    val roots = mutableListOf<AndroidStorageRoot>()
    for (uri in grants.distinct()) {
        if (!DocumentsContract.isTreeUri(uri)) continue
        val documentId = tryDirectoryRead { DocumentsContract.getTreeDocumentId(uri) } ?: continue
        val id = documentId.substringBefore(':')
        val relative = documentId.substringAfter(':', "").trim('/')
        val primary = id.equals(PRIMARY_VOLUME_ID, ignoreCase = true)
        val volume = volumes.firstOrNull { it.uuid.equals(id, ignoreCase = true) }
        // An unrelated document provider (e.g. cloud storage) is not a local disk.
        if (uri.authority != EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY && volume == null) continue
        if (volume != null && !volume.available) continue
        val covered = uri.authority == EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY && direct.any { root ->
            val path = root.root ?: return@any false
            val matches = if (primary) !root.isRemovable else root.volumeId.equals(id, ignoreCase = true)
            matches && (relative.isEmpty() || File(path, relative).isBrowsableDirectory())
        }
        if (covered || !canOpen(uri)) continue
        val name = relative.substringAfterLast('/').ifBlank { volume?.description.orEmpty().ifBlank { id } }
        roots += AndroidStorageRoot(name, null, !primary, volumeId = id, treeUri = uri)
    }
    return roots
}

// DocumentFile.listFiles() can turn a failed provider query into an empty list. Keep those outcomes distinct.
internal fun Context.listTreeChildren(uri: Uri, probeOnly: Boolean = false): List<AndroidFolderEntry>? =
    tryDirectoryRead {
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
            if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)
            ) null else result
        }
    }

internal enum class DirectoryAccess { Unreadable, Empty, NonEmpty }

private inline fun <T> tryDirectoryRead(read: () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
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
internal fun File.listDirectoryCompat(): List<File>? {
    tryDirectoryRead { listFiles() }?.let { return it.asList() }
    tryDirectoryRead { list() }?.let { names -> return names.map { File(this, it) } }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return tryDirectoryRead {
            Files.newDirectoryStream(toPath()).use { stream -> stream.map { it.toFile() } }
        }
    }
    return null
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

private val volumeIdPattern = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]*")
private val RESERVED_VOLUME_IDS = setOf("self", "emulated", "primary", "null", "unknown")
