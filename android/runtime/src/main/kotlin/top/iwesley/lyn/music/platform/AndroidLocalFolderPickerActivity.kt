package top.iwesley.lyn.music.platform

import top.iwesley.lyn.music.core.model.ProvideUiLanguage

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.core.model.uiErrorText
import top.iwesley.lyn.music.platform.nativeUiString as uiString

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.annotation.RequiresApi
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.iwesley.lyn.music.core.model.GlobalDiagnosticLogger
import top.iwesley.lyn.music.core.model.LocalFolderSelection
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import java.io.File
import java.util.Locale

class AndroidLocalFolderPickerActivity : ComponentActivity() {
    private var refreshKey by mutableIntStateOf(0)
    private var unregisterStorageListener: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ProvideUiLanguage {
                AndroidLocalFolderPickerScreen(
                    refreshKey = refreshKey,
                    onPermissionChanged = { refreshKey++ },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    },
                    onSelectDirectory = { directory ->
                        setResult(
                            Activity.RESULT_OK,
                            Intent()
                                .putExtra(EXTRA_SELECTED_PATH, directory.reference)
                                .putExtra(EXTRA_SELECTED_LABEL, directory.name),
                        )
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshKey++
        unregisterStorageListener = runCatching {
            observeStorageChanges { refreshKey++ }
        }.onFailure {
            GlobalDiagnosticLogger.warn(LOCAL_IMPORT_LOG_TAG) { "storage-listener-unavailable reason=${it.message}" }
        }.getOrNull()
    }

    override fun onPause() {
        val unregister = unregisterStorageListener
        unregisterStorageListener = null
        runCatching { unregister?.invoke() }.onFailure {
            GlobalDiagnosticLogger.warn(LOCAL_IMPORT_LOG_TAG) { "storage-listener-unregister-failed reason=${it.message}" }
        }
        super.onPause()
    }

    companion object {
        fun createIntent(context: Context): Intent {
            return Intent(context, AndroidLocalFolderPickerActivity::class.java)
        }

        suspend fun selectionFromResult(data: Intent?): LocalFolderSelection? {
            val path = data?.getStringExtra(EXTRA_SELECTED_PATH)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val label = data.getStringExtra(EXTRA_SELECTED_LABEL)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: File(path).name.ifBlank { resolveNativeUiString(Res.string.folder_picker_local_music_title) }
            return LocalFolderSelection(
                label = label,
                persistentReference = path,
            )
        }
    }
}

internal fun Context.observeStorageChanges(debounceMs: Long = 300L, refresh: () -> Unit): () -> Unit {
    val handler = Handler(mainLooper)
    val pending = Runnable { refresh() }
    var active = true
    fun onChange() {
        if (!active) return
        handler.removeCallbacks(pending)
        handler.postDelayed(pending, debounceMs)
    }
    val manager = getSystemService(StorageManager::class.java)
    val unregister = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && manager != null) {
        observeVolumes(manager, ::onChange)
    } else {
        observeMediaBroadcasts(::onChange)
    }
    return {
        active = false
        handler.removeCallbacks(pending)
        unregister()
    }
}

private fun Context.observeMediaBroadcasts(onChange: () -> Unit): () -> Unit {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            GlobalDiagnosticLogger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-event action=${intent.action} root=${intent.data?.path}"
            }
            onChange()
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_MEDIA_MOUNTED)
        addAction(Intent.ACTION_MEDIA_UNMOUNTED)
        addAction(Intent.ACTION_MEDIA_EJECT)
        addAction(Intent.ACTION_MEDIA_REMOVED)
        addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
        addDataScheme("file")
    }
    ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    return { unregisterReceiver(receiver) }
}

@RequiresApi(Build.VERSION_CODES.R)
private fun Context.observeVolumes(manager: StorageManager, onChange: () -> Unit): () -> Unit {
    val callback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            GlobalDiagnosticLogger.info(LOCAL_IMPORT_LOG_TAG) {
                "storage-event uuid=${volume.uuid} state=${volume.state} root=${volume.directory}"
            }
            onChange()
        }
    }
    manager.registerStorageVolumeCallback(mainExecutor, callback)
    return { manager.unregisterStorageVolumeCallback(callback) }
}

@Composable
private fun AndroidLocalFolderPickerScreen(
    refreshKey: Int,
    onPermissionChanged: () -> Unit,
    onCancel: () -> Unit,
    onSelectDirectory: (AndroidFolderEntry) -> Unit,
) {
    val directLocalFileAccess = hasDirectLocalFileReadAccess(LocalContext.current)
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (directLocalFileAccess) {
                AndroidLocalFolderBrowser(
                    refreshKey = refreshKey,
                    onCancel = onCancel,
                    onSelectDirectory = onSelectDirectory,
                )
            } else {
                AndroidLocalFolderPermissionScreen(
                    onPermissionChanged = onPermissionChanged,
                    onCancel = onCancel,
                )
            }
        }
    }
}

@Composable
private fun AndroidLocalFolderPermissionScreen(
    onPermissionChanged: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val manageAllFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        onPermissionChanged()
    }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onPermissionChanged()
    }
    BackHandler(onBack = onCancel)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = uiString(Res.string.folder_picker_permission_required_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                uiString(Res.string.folder_picker_manage_files_permission_hint)
            } else {
                uiString(Res.string.folder_picker_storage_permission_hint)
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        manageAllFilesLauncher.launch(buildManageAllFilesAccessIntent(context))
                    } else {
                        legacyStorageLauncher.launch(legacyDirectLocalFileAccessPermissions())
                    }
                },
            ) {
                Text(uiString(Res.string.folder_picker_grant_permission))
            }
            OutlinedButton(onClick = onCancel) {
                Text(uiString(Res.string.common_cancel))
            }
        }
    }
}

@Composable
private fun AndroidLocalFolderBrowser(
    refreshKey: Int,
    onCancel: () -> Unit,
    onSelectDirectory: (AndroidFolderEntry) -> Unit,
) {
    val context = LocalContext.current
    val roots = produceState<List<AndroidStorageRoot>?>(null, refreshKey) {
        value = withContext(Dispatchers.IO) { listAndroidStorageRoots(context) }
    }.value
    if (roots == null) {
        BackHandler(onBack = onCancel)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(uiString(Res.string.folder_picker_loading_folder))
        }
        return
    }
    var selectedRoot by remember { mutableStateOf<AndroidStorageRoot?>(null) }
    var path by remember { mutableStateOf<List<AndroidFolderEntry>>(emptyList()) }
    val root = roots.findPickerRoot(selectedRoot)
    val directory = path.lastOrNull()
    LaunchedEffect(root, selectedRoot) {
        if (root == null && selectedRoot != null) {
            selectedRoot = null
            path = emptyList()
        }
    }

    if (root == null || directory == null) {
        AndroidStorageRootList(
            roots = roots,
            onRootSelected = {
                selectedRoot = it
                path = listOf(AndroidFolderEntry(it.reference, it.label, isDirectory = true))
            },
            onCancel = onCancel,
        )
    } else {
        fun navigateUp() {
            path = path.dropLast(1)
            if (path.isEmpty()) selectedRoot = null
        }
        BackHandler { navigateUp() }
        AndroidDirectoryList(
            root = root,
            directory = directory,
            refreshKey = refreshKey,
            onNavigate = { path = path + it },
            onNavigateUp = { navigateUp() },
            onSelectCurrent = { onSelectDirectory(directory) },
            onCancel = onCancel,
        )
    }
}

// Some head units reuse the mount point immediately when the user swaps drives.
internal fun List<AndroidStorageRoot>.findPickerRoot(selected: AndroidStorageRoot?): AndroidStorageRoot? =
    selected?.let { previous ->
        firstOrNull { it.reference == previous.reference && it.volumeId.equals(previous.volumeId, ignoreCase = true) }
    }

@Composable
private fun AndroidStorageRootList(
    roots: List<AndroidStorageRoot>,
    onRootSelected: (AndroidStorageRoot) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
    ) {
        AndroidPickerHeader(
            title = uiString(Res.string.folder_picker_select_storage),
            subtitle = uiString(Res.string.folder_picker_storage_selection_hint),
            onCancel = onCancel,
        )
        Spacer(Modifier.height(12.dp))
        if (roots.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = uiString(Res.string.folder_picker_storage_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
            ) {
                items(roots, key = { "${it.volumeId}:${it.reference}" }) { root ->
                    AndroidStorageRootRow(
                        root = root,
                        onClick = { onRootSelected(root) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun AndroidDirectoryList(
    root: AndroidStorageRoot,
    directory: AndroidFolderEntry,
    refreshKey: Int,
    onNavigate: (AndroidFolderEntry) -> Unit,
    onNavigateUp: () -> Unit,
    onSelectCurrent: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val atRoot = directory.reference == root.reference
    val listState = remember(directory.reference) { LazyListState() }
    var listing by remember(directory, refreshKey) {
        mutableStateOf(AndroidDirectoryListing(isLoading = true))
    }
    LaunchedEffect(directory, refreshKey) {
        listing = AndroidDirectoryListing(isLoading = true)
        listing = withContext(Dispatchers.IO) {
            context.loadAndroidDirectoryListing(directory.reference, atRoot)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
    ) {
        AndroidPickerHeader(
            title = if (atRoot) root.uiLabel?.nativeDisplayText() ?: root.label else directory.name,
            subtitle = if (directory.reference.startsWith('/')) {
                directory.reference
            } else {
                selectedDocumentId(Uri.parse(directory.reference))
            },
            onCancel = onCancel,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onNavigateUp,
                enabled = !atRoot,
            ) {
                Text(uiString(Res.string.folder_picker_parent_folder))
            }
            Button(
                onClick = onSelectCurrent,
                enabled = !listing.isLoading && listing.errorMessage == null,
            ) {
                Text(uiString(Res.string.folder_picker_select_current_folder))
            }
        }
        Spacer(Modifier.height(12.dp))
        when {
            listing.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(uiString(Res.string.folder_picker_loading_folder))
                }
            }

            listing.errorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = listing.errorMessage?.nativeDisplayText().orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            listing.entries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = uiString(Res.string.folder_picker_folder_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    state = listState,
                ) {
                    items(listing.entries, key = { it.reference }) { entry ->
                        AndroidDirectoryEntryRow(
                            entry = entry,
                            onOpenDirectory = { onNavigate(entry) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun AndroidPickerHeader(
    title: String,
    subtitle: String,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        OutlinedButton(onClick = onCancel) {
            Text(uiString(Res.string.common_cancel))
        }
    }
}

@Composable
private fun AndroidStorageRootRow(
    root: AndroidStorageRoot,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (root.isRemovable) uiString(Res.string.folder_picker_usb_drive_label) else uiString(Res.string.folder_picker_storage_label),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(52.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = root.uiLabel?.nativeDisplayText() ?: root.label,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = root.displayPath,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AndroidDirectoryEntryRow(
    entry: AndroidFolderEntry,
    onOpenDirectory: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isDirectory, onClick = onOpenDirectory)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when {
                entry.isDirectory -> uiString(Res.string.folder_picker_folder_type)
                entry.isAudio -> uiString(Res.string.folder_picker_audio_type)
                else -> uiString(Res.string.folder_picker_file_type)
            },
            color = if (entry.isDirectory || entry.isAudio) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(52.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = entry.name,
                fontWeight = if (entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (entry.isDirectory) {
                    uiString(Res.string.folder_picker_open_folder)
                } else {
                    formatAndroidFileSize(entry.size)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class AndroidDirectoryListing(
    val entries: List<AndroidFolderEntry> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: UiText? = null,
)

private val AndroidFolderEntry.isAudio: Boolean
    get() = !isDirectory && name.substringAfterLast('.', "").lowercase() in androidAudioFileExtensions

private fun Context.loadAndroidDirectoryListing(reference: String, atRoot: Boolean): AndroidDirectoryListing {
    val logger = if (atRoot) GlobalDiagnosticLogger else null
    logger?.info(LOCAL_IMPORT_LOG_TAG) {
        "storage-open root=${if (reference.startsWith('/')) reference else "SAF"}"
    }
    return runCatching {
        val children = AndroidFolderReader(this).children(reference, forPicker = true, logger = logger)
        if (children == null) {
            logger?.warn(LOCAL_IMPORT_LOG_TAG) { "storage-open result=unreadable" }
            return AndroidDirectoryListing(errorMessage = uiText(Res.string.folder_picker_folder_unreadable))
        }
        val entries = children.sortedWith(
            compareBy<AndroidFolderEntry> {
                when {
                    it.isDirectory -> 0
                    it.isAudio -> 1
                    else -> 2
                }
            }.thenBy { it.name.lowercase() },
        )
        AndroidDirectoryListing(entries = entries)
    }.getOrElse { throwable ->
        logger?.warn(LOCAL_IMPORT_LOG_TAG) { "storage-open result=failed error=${throwable.javaClass.simpleName}" }
        AndroidDirectoryListing(
            errorMessage = throwable.uiErrorText(uiText(Res.string.folder_picker_folder_unreadable)),
        )
    }
}

private fun formatAndroidFileSize(size: Long): String {
    if (size < 1024L) return "$size B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = size / 1024.0
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex += 1
    }
    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}

private val androidAudioFileExtensions = setOf(
    "aac",
    "aiff",
    "alac",
    "ape",
    "dff",
    "dsf",
    "flac",
    "m4a",
    "mka",
    "mp3",
    "mp4",
    "oga",
    "ogg",
    "opus",
    "wav",
    "wma",
)

private const val EXTRA_SELECTED_PATH = "top.iwesley.lyn.music.platform.extra.SELECTED_PATH"
private const val EXTRA_SELECTED_LABEL = "top.iwesley.lyn.music.platform.extra.SELECTED_LABEL"
private const val LOCAL_IMPORT_LOG_TAG = "LocalImport"
