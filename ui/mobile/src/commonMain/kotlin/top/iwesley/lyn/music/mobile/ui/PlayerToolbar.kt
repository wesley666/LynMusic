package top.iwesley.lyn.music.mobile.ui

import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.FormatPaint
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import top.iwesley.lyn.music.core.model.OfflineDownloadStatus
import top.iwesley.lyn.music.core.model.PlayerToolbarAction
import top.iwesley.lyn.music.resources.*
import top.iwesley.lyn.music.uiString

internal val PHONE_PLAYER_CONTROLS_PADDING = 24.dp
private val OUTER_BUTTON_CENTER_INSET = 42.dp

internal val PlayerToolbarAction.label: StringResource
    get() = when (this) {
        PlayerToolbarAction.DOWNLOAD -> Res.string.player_offline_downloads_title
        PlayerToolbarAction.ADD_TO_PLAYLIST -> Res.string.playlist_add_track
        PlayerToolbarAction.SPEED -> Res.string.player_playback_speed
        PlayerToolbarAction.SLEEP_TIMER -> Res.string.player_sleep_timer_title
        PlayerToolbarAction.CAST -> Res.string.player_cast_action
        PlayerToolbarAction.LYRICS_STYLE -> Res.string.player_lyrics_style
        PlayerToolbarAction.EQUALIZER -> Res.string.settings_equalizer_title
        PlayerToolbarAction.ARTIST -> Res.string.common_artist
        PlayerToolbarAction.ALBUM -> Res.string.library_albums_title
    }

internal val PlayerToolbarAction.icon: ImageVector
    get() = when (this) {
        PlayerToolbarAction.DOWNLOAD -> Icons.Rounded.Download
        PlayerToolbarAction.ADD_TO_PLAYLIST -> Icons.Rounded.Add
        PlayerToolbarAction.SPEED -> Icons.Rounded.Speed
        PlayerToolbarAction.SLEEP_TIMER -> Icons.Rounded.Timer
        PlayerToolbarAction.CAST -> Icons.Rounded.Cast
        PlayerToolbarAction.LYRICS_STYLE -> Icons.Rounded.FormatPaint
        PlayerToolbarAction.EQUALIZER -> Icons.Rounded.GraphicEq
        PlayerToolbarAction.ARTIST -> Icons.Rounded.Person
        PlayerToolbarAction.ALBUM -> Icons.Rounded.Album
    }

internal class PlayerActionItem(
    val action: PlayerToolbarAction,
    val detail: String,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val onClick: () -> Unit,
) {
    // The existing menu keeps unavailable library links but omits unsupported commands.
    val visibleInMenu: Boolean
        get() = enabled || action == PlayerToolbarAction.ARTIST || action == PlayerToolbarAction.ALBUM
}

@Composable
internal fun PlayerControlRow(
    centered: Boolean = true,
    minCenterWidth: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    if (!centered) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { content() }
        return
    }

    // Keep the original button sizes even when the five centers span a wider area.
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val count = measurables.size
        val middle = if (count % 2 == 1) count / 2 else -1
        val contentWidth = (width - 2 * PHONE_PLAYER_CONTROLS_PADDING.roundToPx()).coerceAtLeast(0)
        val slot = contentWidth.toFloat() / count.coerceAtLeast(1)
        val centerWidth = maxOf(slot, minCenterWidth.roundToPx().toFloat()).coerceAtMost(contentWidth.toFloat())
        val sideWidth = if (middle > 0) (contentWidth - centerWidth) / (count - 1) else slot
        val spacing = if (count == 5) {
            // On narrow screens, move both rows out together to keep touch targets separate.
            val minSpacing = minOf(48.dp.toPx(), width.toFloat() / count)
            ((width - 2 * OUTER_BUTTON_CENTER_INSET.toPx()) / (count - 1)).coerceAtLeast(minSpacing)
        } else {
            slot
        }
        val buttons = measurables.mapIndexed { index, measurable ->
            val available = if (index == middle) centerWidth else sideWidth
            measurable.measure(constraints.copy(minWidth = 0, maxWidth = available.toInt()))
        }
        val height = buttons.maxOfOrNull { it.height } ?: constraints.minHeight
        layout(width, height) {
            buttons.forEachIndexed { index, button ->
                val center = width / 2f + (index - (count - 1) / 2f) * spacing
                button.placeRelative((center - button.width / 2f).roundToInt(), (height - button.height) / 2)
            }
        }
    }
}

@Composable
internal fun PlayerControlButton(
    onClick: () -> Unit,
    modifier: Modifier,
    circularFeedback: Boolean,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!circularFeedback) {
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
        return
    }

    val interactions = remember { MutableInteractionSource() }
    Box {
        // Keep the button's full touch area. Only the ripple uses the shorter side.
        CompositionLocalProvider(LocalRippleConfiguration provides null) {
            IconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                interactionSource = interactions,
                content = content,
            )
        }
        Spacer(
            Modifier.matchParentSize()
                .wrapContentSize()
                .aspectRatio(1f)
                .clip(CircleShape)
                .indication(interactions, ripple(bounded = false, focusRingShape = CircleShape)),
        )
    }
}

@Composable
internal fun PlayerQuickToolbar(
    shortcuts: List<PlayerToolbarAction>,
    items: List<PlayerActionItem>,
    downloadStatus: OfflineDownloadStatus?,
) {
    PlayerControlRow {
        shortcuts.forEach { action ->
            val item = items.first { it.action == action }
            val title = uiString(action.label)
            val tint = when {
                !item.enabled -> Color.White.copy(alpha = 0.35f)
                item.active -> Color(0xFFFFD369)
                else -> Color.White.copy(alpha = 0.85f)
            }
            PlayerControlButton(
                onClick = item.onClick,
                circularFeedback = true,
                enabled = item.enabled,
                modifier = Modifier.size(48.dp).semantics {
                    contentDescription = title
                    if (item.enabled) stateDescription = item.detail
                },
            ) {
                PlayerShortcutSymbol(action, tint, item.detail, downloadStatus, item.active)
            }
        }
    }
}

@Composable
internal fun PlayerShortcutSymbol(
    action: PlayerToolbarAction,
    tint: Color,
    value: String,
    downloadStatus: OfflineDownloadStatus? = null,
    active: Boolean = false,
) {
    if (action == PlayerToolbarAction.SPEED) {
        Text(
            value,
            color = tint,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 15.sp, stepSize = 0.5.sp),
        )
        return
    }
    val image = when (action) {
        PlayerToolbarAction.DOWNLOAD -> when (downloadStatus) {
            OfflineDownloadStatus.Pending, OfflineDownloadStatus.Downloading -> Icons.Rounded.Downloading
            OfflineDownloadStatus.Completed -> Icons.Rounded.DownloadDone
            else -> action.icon
        }
        PlayerToolbarAction.CAST -> if (active) Icons.Rounded.CastConnected else action.icon
        else -> action.icon
    }
    Icon(image, contentDescription = null, modifier = Modifier.size(23.dp), tint = tint)
}
