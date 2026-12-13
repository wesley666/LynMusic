package top.iwesley.lyn.music.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import top.iwesley.lyn.music.core.model.MAX_PLAYER_TOOLBAR_ACTIONS
import top.iwesley.lyn.music.core.model.PlayerToolbarAction
import top.iwesley.lyn.music.core.model.PlayerToolbarMode
import top.iwesley.lyn.music.core.model.PlayerToolbarPreferences
import top.iwesley.lyn.music.core.model.formatPlaybackSpeed
import top.iwesley.lyn.music.resources.*
import top.iwesley.lyn.music.ui.mainShellColors
import top.iwesley.lyn.music.uiString

@Composable
internal fun PlayerToolbarSettings(
    toolbar: PlayerToolbarPreferences,
    onChange: (PlayerToolbarPreferences) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    MainShellElevatedCard(shape = RoundedCornerShape(28.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    uiString(Res.string.player_toolbar_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    uiString(Res.string.player_toolbar_hint),
                    color = mainShellColors.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlayerToolbarMode.entries.forEach { mode ->
                    val active = toolbar.mode == mode
                    val label = uiString(
                        when (mode) {
                            PlayerToolbarMode.SIMPLE -> Res.string.player_toolbar_simple
                            PlayerToolbarMode.DOUBLE -> Res.string.player_toolbar_double
                        },
                    )
                    val modifier = Modifier.weight(1f).semantics { selected = active }
                    val padding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                    if (active) {
                        Button(onClick = {}, modifier = modifier, contentPadding = padding) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = { onChange(toolbar.copy(mode = mode)) },
                            modifier = modifier,
                            contentPadding = padding,
                        ) { Text(label) }
                    }
                }
            }
            if (toolbar.mode == PlayerToolbarMode.DOUBLE) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    toolbar.actions.forEach { action ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            PlayerShortcutSymbol(action, MaterialTheme.colorScheme.onSurface, formatPlaybackSpeed(1f))
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { editing = true }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(uiString(Res.string.player_toolbar_edit), Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                }
            }
        }
    }
    if (editing) {
        PlayerOptionBottomSheet(onDismiss = { editing = false }) { modifier ->
            PlayerToolbarEditor(toolbar.actions, modifier) { actions ->
                onChange(toolbar.copy(actions = actions))
                editing = false
            }
        }
    }
}

@Composable
internal fun PlayerToolbarEditor(
    actions: List<PlayerToolbarAction>,
    modifier: Modifier = Modifier,
    onSave: (List<PlayerToolbarAction>) -> Unit,
) {
    val draft = remember(actions) { actions.toMutableStateList() }
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                uiString(Res.string.player_toolbar_edit),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = {
                draft.clear()
                draft.addAll(PlayerToolbarPreferences.DEFAULT_ACTIONS)
            }) {
                Text(uiString(Res.string.player_toolbar_reset))
            }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(
                uiString(Res.string.player_toolbar_selected, draft.size, MAX_PLAYER_TOOLBAR_ACTIONS),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                uiString(Res.string.player_toolbar_drag_hint),
                Modifier.padding(vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = mainShellColors.secondaryText,
            )
            SelectedShortcuts(draft)
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = mainShellColors.cardBorder)
            Text(uiString(Res.string.player_toolbar_available), style = MaterialTheme.typography.titleMedium)
            PlayerToolbarAction.entries.filterNot { it in draft }.forEach { action ->
                val title = uiString(action.label)
                Row(
                    Modifier.fillMaxWidth().height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val enabled = draft.size < MAX_PLAYER_TOOLBAR_ACTIONS
                    IconButton(enabled = enabled, onClick = { draft.add(action) }) {
                        Icon(
                            Icons.Rounded.AddCircleOutline,
                            contentDescription = uiString(Res.string.player_toolbar_add, title),
                            tint = if (enabled) colors.primary else colors.onSurface.copy(alpha = 0.35f),
                        )
                    }
                    Icon(action.icon, contentDescription = null)
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Button(
            onClick = { onSave(draft.toList()) },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
        ) { Text(uiString(Res.string.common_done)) }
    }
}

@Composable
private fun SelectedShortcuts(actions: SnapshotStateList<PlayerToolbarAction>) {
    val rowHeight = 52.dp
    val heightPx = with(LocalDensity.current) { rowHeight.roundToPx() }
    val colors = MaterialTheme.colorScheme
    val moveUp = uiString(Res.string.player_toolbar_move_up)
    val moveDown = uiString(Res.string.player_toolbar_move_down)
    var dragging by remember { mutableStateOf<PlayerToolbarAction?>(null) }
    var offsetPx by remember { mutableFloatStateOf(0f) }

    fun move(from: Int, to: Int): Boolean {
        if (from == to || to !in actions.indices) return false
        actions.add(to, actions.removeAt(from))
        return true
    }

    actions.forEachIndexed { index, action ->
        key(action) {
            val title = uiString(action.label)
            val moving = dragging == action
            Row(
                Modifier.fillMaxWidth().height(rowHeight)
                    .zIndex(if (moving) 1f else 0f)
                    .offset { IntOffset(0, if (moving) offsetPx.roundToInt() else 0) }
                    .background(if (moving) mainShellColors.cardContainer else Color.Transparent, RoundedCornerShape(14.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val canRemove = actions.size > 1
                IconButton(enabled = canRemove, onClick = { actions.remove(action) }) {
                    Icon(
                        Icons.Rounded.RemoveCircleOutline,
                        contentDescription = uiString(Res.string.player_toolbar_remove, title),
                        tint = if (canRemove) colors.error else colors.onSurface.copy(alpha = 0.35f),
                    )
                }
                Icon(action.icon, contentDescription = null)
                Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (canRemove) {
                    Box(
                        Modifier.size(48.dp)
                            .semantics {
                                contentDescription = title
                                customActions = buildList {
                                    if (index > 0) add(CustomAccessibilityAction(moveUp) { move(index, index - 1) })
                                    if (index < actions.lastIndex) add(CustomAccessibilityAction(moveDown) { move(index, index + 1) })
                                }
                            }
                            .pointerInput(action, heightPx) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        dragging = action
                                        offsetPx = 0f
                                    },
                                    onDragEnd = { dragging = null },
                                    onDragCancel = { dragging = null },
                                ) { change, delta ->
                                    change.consume()
                                    val from = actions.indexOf(action)
                                    if (from < 0) return@detectVerticalDragGestures
                                    val y = (from * heightPx + offsetPx + delta)
                                        .coerceIn(0f, actions.lastIndex * heightPx.toFloat())
                                    val to = (y / heightPx).roundToInt()
                                    if (from != to) move(from, to)
                                    offsetPx = y - to * heightPx
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = mainShellColors.secondaryText)
                    }
                }
            }
        }
    }
}
