package top.iwesley.lyn.music.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import top.iwesley.lyn.music.core.model.MediaStoreEditor
import top.iwesley.lyn.music.core.model.mediaStoreDisplayPath
import top.iwesley.lyn.music.core.model.mediaStoreSizeOptionsKb
import top.iwesley.lyn.music.feature.importing.ImportIntent
import top.iwesley.lyn.music.resources.*
import top.iwesley.lyn.music.ui.mainShellColors
import top.iwesley.lyn.music.uiString

@Composable
internal fun MediaStoreEditorDialog(editor: MediaStoreEditor, onIntent: (ImportIntent) -> Unit) {
    var draft by remember(editor) { mutableStateOf(editor.filter) }
    val cancel = { onIntent(ImportIntent.DismissMediaStoreEditor) }
    val internal = uiString(Res.string.folder_picker_internal_storage)
    AlertDialog(
        onDismissRequest = cancel,
        containerColor = mainShellColors.cardContainer,
        title = { Text(uiString(Res.string.media_store_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                item {
                    Text(uiString(Res.string.media_store_minimum_size), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        mediaStoreSizeOptionsKb.forEach { kb ->
                            FilterChip(
                                selected = draft.minimumKb == kb,
                                onClick = { draft = draft.copy(minimumKb = kb) },
                                label = { Text(minimumSizeLabel(kb)) },
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(uiString(Res.string.media_store_exclusions), style = MaterialTheme.typography.titleSmall)
                    Text(uiString(Res.string.media_store_exclusion_hint), style = MaterialTheme.typography.bodySmall)
                    if (editor.folders.isEmpty()) {
                        Text(uiString(Res.string.media_store_empty_folders), Modifier.padding(top = 12.dp))
                    }
                }
                items(editor.folders, key = { it }) { path ->
                    val selected = path in draft.excludedFolders
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(selected, role = Role.Checkbox) { draft = draft.toggleFolder(path) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(selected, onCheckedChange = null)
                        Text(mediaStoreDisplayPath(path, internal), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(uiString(Res.string.common_cancel)) } },
        confirmButton = {
            TextButton(onClick = { onIntent(ImportIntent.SaveMediaStore(draft)) }) {
                Text(uiString(Res.string.common_save))
            }
        },
    )
}

@Composable
private fun minimumSizeLabel(kb: Int) = when {
    kb == 0 -> uiString(Res.string.media_store_no_limit)
    kb < 1024 -> uiString(Res.string.media_store_size_kb, kb)
    else -> uiString(Res.string.media_store_size_mb, kb / 1024)
}
