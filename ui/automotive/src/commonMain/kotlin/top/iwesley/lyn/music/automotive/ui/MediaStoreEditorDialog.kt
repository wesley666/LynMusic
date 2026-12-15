package top.iwesley.lyn.music.automotive.ui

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun MediaStoreEditorDialog(editor: MediaStoreEditor, onIntent: (ImportIntent) -> Unit) {
    var draft by remember(editor) { mutableStateOf(editor.filter) }
    val cancel = { onIntent(ImportIntent.DismissMediaStoreEditor) }
    val internal = uiString(Res.string.folder_picker_internal_storage)
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(16.dp).widthIn(max = 840.dp).heightIn(max = 552.dp).fillMaxSize(),
            shape = MaterialTheme.shapes.extraLarge,
            color = mainShellColors.cardContainer,
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                Text(uiString(Res.string.media_store_title), style = MaterialTheme.typography.titleLarge)
                Row(
                    Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    LazyColumn(Modifier.weight(0.35f)) {
                        item { Text(uiString(Res.string.media_store_minimum_size), style = MaterialTheme.typography.titleMedium) }
                        items(mediaStoreSizeOptionsKb) { kb ->
                            val selected = kb == draft.minimumKb
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .selectable(selected, role = Role.RadioButton) { draft = draft.copy(minimumKb = kb) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RadioButton(selected, onClick = null)
                                Text(minimumSizeLabel(kb))
                            }
                        }
                    }
                    VerticalDivider()
                    LazyColumn(Modifier.weight(0.65f)) {
                        item {
                            Text(uiString(Res.string.media_store_exclusions), style = MaterialTheme.typography.titleMedium)
                            Text(uiString(Res.string.media_store_exclusion_hint), style = MaterialTheme.typography.bodyMedium)
                            if (editor.folders.isEmpty()) {
                                Text(uiString(Res.string.media_store_empty_folders), Modifier.padding(top = 12.dp))
                            }
                        }
                        items(editor.folders, key = { it }) { path ->
                            val selected = path in draft.excludedFolders
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 60.dp)
                                    .toggleable(selected, role = Role.Checkbox) { draft = draft.toggleFolder(path) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Checkbox(selected, onCheckedChange = null)
                                Text(mediaStoreDisplayPath(path, internal))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End)) {
                    TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 52.dp)) {
                        Text(uiString(Res.string.common_cancel))
                    }
                    Button(onClick = { onIntent(ImportIntent.SaveMediaStore(draft)) }, modifier = Modifier.heightIn(min = 52.dp)) {
                        Text(uiString(Res.string.common_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun minimumSizeLabel(kb: Int) = when {
    kb == 0 -> uiString(Res.string.media_store_no_limit)
    kb < 1024 -> uiString(Res.string.media_store_size_kb, kb)
    else -> uiString(Res.string.media_store_size_mb, kb / 1024)
}
