package top.iwesley.lyn.music.mobile.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.launch
import top.iwesley.lyn.music.LynArtworkImage
import top.iwesley.lyn.music.core.model.PlaybackMode
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.trackArtworkCacheKey
import top.iwesley.lyn.music.feature.player.PlayerIntent
import top.iwesley.lyn.music.formatDuration
import top.iwesley.lyn.music.resources.*
import top.iwesley.lyn.music.ui.mainShellColors
import top.iwesley.lyn.music.uiString

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneQueueSheet(
    queue: List<Track>,
    currentIndex: Int,
    isPlaying: Boolean,
    mode: PlaybackMode,
    onPlayerIntent: (PlayerIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex.coerceAtLeast(0))
    suspend fun locateCurrent() {
        if (currentIndex !in queue.indices) return
        val layout = list.layoutInfo
        val rowHeight = layout.visibleItemsInfo.firstOrNull()?.size ?: 0
        val offset = ((layout.viewportSize.height - rowHeight) / 2).coerceAtLeast(0)
        list.scrollToItem(currentIndex, scrollOffset = -offset)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        sheetMaxWidth = Dp.Unspecified,
        shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp),
        containerColor = mainShellColors.cardContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            // Selecting a song updates the highlight without interrupting browsing.
            LaunchedEffect(mode) { locateCurrent() }
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.62f)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = uiString(Res.string.player_queue_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = uiString(Res.plurals.common_track_count_short, queue.size, queue.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = {
                        scope.launch {
                            sheet.hide()
                            if (!sheet.isVisible) onDismiss()
                        }
                    }) {
                        Icon(Icons.Rounded.Close, uiString(Res.string.common_close), Modifier.size(20.dp))
                    }
                }
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodySmall) {
                    val indexWidth = rememberListIndexColumnWidth(queue.size)
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
                        state = list,
                    ) {
                        itemsIndexed(queue) { index, track ->
                            PhoneQueueRow(
                                track = track,
                                index = index,
                                indexWidth = indexWidth,
                                isCurrent = index == currentIndex,
                                isPlaying = isPlaying && index == currentIndex,
                                onClick = { onPlayerIntent(PlayerIntent.PlayQueueIndex(index)) },
                            )
                        }
                    }
                }
                HorizontalDivider(color = mainShellColors.cardBorder)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { onPlayerIntent(PlayerIntent.CycleMode) },
                        modifier = Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(
                            imageVector = playbackModeIcon(mode),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = modeLabel(mode),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { scope.launch { locateCurrent() } },
                        modifier = Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = uiString(Res.string.player_queue_locate_current),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueuePlayingBars(color: Color) {
    val transition = rememberInfiniteTransition(label = "QueuePlayingBars")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(durationMillis = 1600, easing = LinearEasing)),
        label = "BarPhase",
    )
    Canvas(Modifier.size(18.dp)) {
        val angle = phase.value
        repeat(5) { index ->
            val x = size.width * (index + 0.5f) / 5f
            val pulse = 0.10f * sin(2f * angle + index * 2.4f) + 0.06f * sin(3f * angle + index * 1.3f)
            val halfHeight = size.height * (0.24f + pulse)
            drawLine(
                color = color,
                start = Offset(x, center.y - halfHeight),
                end = Offset(x, center.y + halfHeight),
                strokeWidth = size.width / 9f,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun PhoneQueueRow(
    track: Track,
    index: Int,
    indexWidth: Dp,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val secondary = colors.onSurfaceVariant
    TrackActionContainer(
        track = track,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (isCurrent) colors.primary.copy(alpha = 0.09f) else Color.Transparent)
            .semantics { selected = isCurrent },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isCurrent) {
            ListIndexColumn(index, indexWidth) {
                if (isPlaying) {
                    QueuePlayingBars(colors.primary)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Pause,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            ListIndexColumn(index, indexWidth, color = secondary)
        }
        LynArtworkImage(
            artworkLocator = track.artworkLocator,
            artworkCacheKey = trackArtworkCacheKey(track),
            contentDescription = null,
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)),
        )
        Layout(
            modifier = Modifier.weight(1f),
            content = {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isCurrent) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistName ?: uiString(Res.string.common_unknown_artist),
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        ) { (title, artist), constraints ->
            val gap = 8.dp.roundToPx().coerceAtMost(constraints.maxWidth)
            val textWidth = constraints.maxWidth - gap
            // Reserve up to 40% for the artist, then give it any space the title leaves unused.
            val artistReserve = minOf(artist.maxIntrinsicWidth(constraints.maxHeight), (textWidth * 0.4f).toInt())
            val titlePlaceable = title.measure(constraints.copy(minWidth = 0, maxWidth = textWidth - artistReserve))
            val artistPlaceable = artist.measure(constraints.copy(minWidth = 0, maxWidth = textWidth - titlePlaceable.width))
            val height = maxOf(titlePlaceable.height, artistPlaceable.height)
            layout(constraints.maxWidth, height) {
                titlePlaceable.placeRelative(0, (height - titlePlaceable.height) / 2)
                artistPlaceable.placeRelative(titlePlaceable.width + gap, (height - artistPlaceable.height) / 2)
            }
        }
        Text(
            text = formatDuration(track.durationMs),
            modifier = Modifier.padding(end = 12.dp),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = if (isCurrent) colors.primary else secondary,
            maxLines = 1,
        )
    }
}
