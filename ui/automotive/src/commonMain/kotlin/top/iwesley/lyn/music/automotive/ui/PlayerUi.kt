package top.iwesley.lyn.music.automotive.ui

import top.iwesley.lyn.music.*

import top.iwesley.lyn.music.resources.*
import top.iwesley.lyn.music.core.model.uiPlural
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.platform.PreparedPlaybackBackgroundState
import top.iwesley.lyn.music.platform.drawPlaybackBackgroundDither
import top.iwesley.lyn.music.platform.drawPreparedPlaybackBackgroundWithFallback
import top.iwesley.lyn.music.platform.rememberPreparedPlaybackBackground
import top.iwesley.lyn.music.platform.supportsSinglePassPlaybackBackgroundShader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.FormatPaint
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import top.iwesley.lyn.music.core.model.AppDisplayScalePreset
import top.iwesley.lyn.music.core.model.AppThemeTextPalette
import top.iwesley.lyn.music.core.model.AppThemeTokens
import top.iwesley.lyn.music.cast.CastSessionState
import top.iwesley.lyn.music.cast.CastSessionStatus
import top.iwesley.lyn.music.cast.castSessionStatusText
import top.iwesley.lyn.music.cast.displayNameText
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.LyricsDocument
import top.iwesley.lyn.music.core.model.NavidromeAudioQuality
import top.iwesley.lyn.music.core.model.OfflineDownload
import top.iwesley.lyn.music.core.model.OfflineDownloadStatus
import top.iwesley.lyn.music.core.model.PlatformDescriptor
import top.iwesley.lyn.music.core.model.PlaybackAudioFormat
import top.iwesley.lyn.music.core.model.PLAYBACK_SPEED_PRESETS
import top.iwesley.lyn.music.core.model.formatPlaybackSpeed
import top.iwesley.lyn.music.core.model.PlaybackSnapshot
import top.iwesley.lyn.music.core.model.PlayerArtworkStyle
import top.iwesley.lyn.music.core.model.Track
import top.iwesley.lyn.music.core.model.debug
import top.iwesley.lyn.music.core.model.parseSubsonicCompatibleSongLocator
import top.iwesley.lyn.music.core.model.supportsOfflineDownload
import top.iwesley.lyn.music.core.model.trackArtworkCacheKey
import top.iwesley.lyn.music.feature.offline.OfflineDownloadIntent
import top.iwesley.lyn.music.feature.player.PlayerIntent
import top.iwesley.lyn.music.feature.player.PlayerState
import top.iwesley.lyn.music.feature.player.canChangePlaybackSpeed
import top.iwesley.lyn.music.feature.player.SLEEP_TIMER_PRESET_MINUTES
import top.iwesley.lyn.music.feature.player.SleepTimerState
import top.iwesley.lyn.music.feature.player.normalizeSleepTimerMinutes
import top.iwesley.lyn.music.automotive.ui.platform.PlatformBackHandler
import top.iwesley.lyn.music.ui.LynMusicTheme
import top.iwesley.lyn.music.ui.heroGlow
import top.iwesley.lyn.music.ui.mainShellColors

@Composable
internal fun PlayerDrawerHost(
    visible: Boolean,
    platform: PlatformDescriptor,
    logger: DiagnosticLogger,
    state: PlayerState,
    appDisplayScalePreset: AppDisplayScalePreset,
    showCompactPlayerLyrics: Boolean,
    playerArtworkStyle: PlayerArtworkStyle,
    showEqualizerEntry: Boolean,
    onOpenEqualizer: () -> Unit,
    lyricsShareThemeTokens: AppThemeTokens,
    lyricsShareTextPalette: AppThemeTextPalette,
    onPlayerIntent: (PlayerIntent) -> Unit,
    isFavorite: Boolean,
    canToggleFavorite: Boolean = true,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    onlineNavigationSourceId: String? = null,
    onOpenLibraryNavigationTarget: (LibraryNavigationTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.fillMaxSize(),
            enter = slideInVertically(
                initialOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(
                    durationMillis = 320,
                    easing = FastOutSlowInEasing,
                ),
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 320,
                    easing = FastOutSlowInEasing,
                ),
            ),
            exit = slideOutVertically(
                targetOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(
                    durationMillis = 260,
                    easing = FastOutLinearInEasing,
                ),
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = 220,
                    easing = FastOutLinearInEasing,
                ),
            ),
        ) {
            PlayerOverlay(
                platform = platform,
                logger = logger,
                state = state,
                appDisplayScalePreset = appDisplayScalePreset,
                showCompactPlayerLyrics = showCompactPlayerLyrics,
                playerArtworkStyle = playerArtworkStyle,
                showEqualizerEntry = showEqualizerEntry,
                onOpenEqualizer = onOpenEqualizer,
                lyricsShareThemeTokens = lyricsShareThemeTokens,
                lyricsShareTextPalette = lyricsShareTextPalette,
                onPlayerIntent = onPlayerIntent,
                isFavorite = isFavorite,
                canToggleFavorite = canToggleFavorite,
                onToggleFavorite = onToggleFavorite,
                onOpenAddToPlaylist = onOpenAddToPlaylist,
                onOpenQueue = onOpenQueue,
                onlineNavigationSourceId = onlineNavigationSourceId,
                onOpenLibraryNavigationTarget = onOpenLibraryNavigationTarget,
            )
        }
    }
}

@Composable
internal fun MiniPlayerBarVisibility(
    visible: Boolean,
    state: PlayerState,
    onPlayerIntent: (PlayerIntent) -> Unit,
    isFavorite: Boolean,
    canToggleFavorite: Boolean = true,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    compact: Boolean = false,
    mobile: Boolean = false,
    mobilePortraitMiniPlayer: Boolean = false,
    glassStyle: MiniPlayerGlassStyle? = null,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            initialOffsetY = { fullHeight -> fullHeight },
            animationSpec = tween(
                durationMillis = 220,
                delayMillis = 110,
                easing = FastOutSlowInEasing,
            ),
        ) + fadeIn(
            animationSpec = tween(
                durationMillis = 160,
                delayMillis = 110,
                easing = FastOutSlowInEasing,
            ),
        ),
        exit = slideOutVertically(
            targetOffsetY = { fullHeight -> fullHeight },
            animationSpec = tween(
                durationMillis = 150,
                easing = FastOutLinearInEasing,
            ),
        ) + fadeOut(
            animationSpec = tween(
                durationMillis = 110,
                easing = FastOutLinearInEasing,
            ),
        ),
    ) {
        val playerContent: @Composable () -> Unit = {
            MiniPlayerBar(
                state = state,
                onPlayerIntent = onPlayerIntent,
                isFavorite = isFavorite,
                canToggleFavorite = canToggleFavorite,
                onToggleFavorite = onToggleFavorite,
                onOpenAddToPlaylist = onOpenAddToPlaylist,
                onOpenQueue = onOpenQueue,
                compact = compact,
                mobile = mobile,
                mobilePortraitMiniPlayer = mobilePortraitMiniPlayer,
                glassStyle = glassStyle,
            )
        }
        if (glassStyle != null) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
                    playerContent()
                }
            }
        } else {
            playerContent()
        }
    }
}

@Composable
internal fun QueueDrawer(
    state: PlayerState,
    compact: Boolean,
    onPlayerIntent: (PlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
    drawerSide: QueueDrawerSide = QueueDrawerSide.End,
) {
    val presentation = currentPlayerPresentation()
    val effectiveSnapshot = state.effectiveSnapshot
    if (effectiveSnapshot.currentTrack == null) return
    val shellColors = mainShellColors
    val listState = rememberLazyListState()
    val indexColumnWidth = rememberListIndexColumnWidth(state.snapshot.queue.size)
    LaunchedEffect(presentation.isQueueVisible, effectiveSnapshot.currentIndex, state.snapshot.queue.size) {
        if (presentation.isQueueVisible && effectiveSnapshot.currentIndex in state.snapshot.queue.indices) {
            listState.scrollToItem((effectiveSnapshot.currentIndex - 2).coerceAtLeast(0))
        }
    }
    if (presentation.isQueueVisible) {
        // Register this only while visible so it takes precedence over the underlying player overlay.
        PlatformBackHandler(
            onBack = { presentation.showQueue(false) },
        )
    }
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = presentation.isQueueVisible,
            enter = fadeIn(animationSpec = tween(durationMillis = 220)),
            exit = fadeOut(animationSpec = tween(durationMillis = 180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f))
                    .clickable { presentation.showQueue(false) },
            )
        }
        AnimatedVisibility(
            visible = presentation.isQueueVisible,
            modifier = Modifier.align(queueDrawerAlignment(drawerSide)),
            enter = slideInHorizontally(
                initialOffsetX = { fullWidth -> queueDrawerHorizontalSlideOffset(drawerSide, fullWidth) },
                animationSpec = tween(
                    durationMillis = 280,
                    easing = FastOutSlowInEasing,
                ),
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 180,
                    easing = FastOutSlowInEasing,
                ),
            ),
            exit = slideOutHorizontally(
                targetOffsetX = { fullWidth -> queueDrawerHorizontalSlideOffset(drawerSide, fullWidth) },
                animationSpec = tween(
                    durationMillis = 220,
                    easing = FastOutLinearInEasing,
                ),
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = 160,
                    easing = FastOutLinearInEasing,
                ),
            ),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(if (compact) 340.dp else 420.dp),
                shape = queueDrawerShape(drawerSide),
                colors = CardDefaults.cardColors(containerColor = shellColors.cardContainer),
                border = BorderStroke(1.dp, shellColors.cardBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(uiString(Res.string.player_queue_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                            Text(
                                uiString(Res.plurals.player_queue_summary, (state.snapshot.queue.size).toInt(), state.snapshot.queue.size, modeLabel(state.snapshot.mode)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { presentation.showQueue(false) }) {
                            Text(uiString(Res.string.common_close))
                        }
                    }
                    if (state.snapshot.queue.isEmpty()) {
                        EmptyStateCard(
                            title = uiString(Res.string.player_restored_queue_empty),
                            body = uiString(Res.string.player_queue_empty_hint),
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            itemsIndexed(state.snapshot.queue, key = { _, item -> item.id }) { index, track ->
                                QueueTrackRow(
                                    track = track,
                                    index = index,
                                    indexColumnWidth = indexColumnWidth,
                                    isCurrent = index == effectiveSnapshot.currentIndex,
                                    isPlaying = index == effectiveSnapshot.currentIndex && effectiveSnapshot.isPlaying,
                                    onClick = { onPlayerIntent(PlayerIntent.PlayQueueIndex(index)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal enum class QueueDrawerSide {
    Start,
    End,
}

internal fun queueDrawerAlignment(side: QueueDrawerSide): Alignment {
    return when (side) {
        QueueDrawerSide.Start -> Alignment.CenterStart
        QueueDrawerSide.End -> Alignment.CenterEnd
    }
}

internal fun queueDrawerHorizontalSlideOffset(side: QueueDrawerSide, fullWidth: Int): Int {
    return when (side) {
        QueueDrawerSide.Start -> -fullWidth
        QueueDrawerSide.End -> fullWidth
    }
}

private fun queueDrawerShape(side: QueueDrawerSide): RoundedCornerShape {
    return when (side) {
        QueueDrawerSide.Start -> RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp)
        QueueDrawerSide.End -> RoundedCornerShape(topStart = 30.dp, bottomStart = 30.dp)
    }
}

@Composable
private fun MiniPlayerBar(
    state: PlayerState,
    onPlayerIntent: (PlayerIntent) -> Unit,
    isFavorite: Boolean,
    canToggleFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    compact: Boolean = false,
    mobile: Boolean = false,
    mobilePortraitMiniPlayer: Boolean = false,
    glassStyle: MiniPlayerGlassStyle? = null,
) {
    val snapshot = state.effectiveSnapshot
    if (snapshot.currentTrack == null) {
        if (snapshot.isHydratingPlayback) {
            MiniPlayerHydratingBar(mobile = mobile, compact = compact, glassStyle = glassStyle)
        }
        return
    }
    val miniPlayerLyricsText = rememberMiniPlayerLyricsText(state)
    if (mobile) {
        MobileMiniPlayerBar(
            snapshot = snapshot,
            lyricsText = miniPlayerLyricsText,
            showPortraitLyrics = mobilePortraitMiniPlayer,
            glassStyle = glassStyle,
            onPlayerIntent = onPlayerIntent,
            onOpenQueue = onOpenQueue,
        )
        return
    }
    AutomotiveLandscapeMiniPlayerBar(
        snapshot = snapshot,
        lyricsText = miniPlayerLyricsText,
        isFavorite = isFavorite,
        canToggleFavorite = canToggleFavorite,
        onToggleFavorite = onToggleFavorite,
        onPlayerIntent = onPlayerIntent,
        onOpenQueue = onOpenQueue,
    )
}

internal enum class AutomotiveLandscapeMiniPlayerAction {
    Previous,
    PlayPause,
    Next,
    Queue,
    Favorite,
}

internal fun automotiveLandscapeMiniPlayerActions(): List<AutomotiveLandscapeMiniPlayerAction> {
    return listOf(
        AutomotiveLandscapeMiniPlayerAction.Previous,
        AutomotiveLandscapeMiniPlayerAction.PlayPause,
        AutomotiveLandscapeMiniPlayerAction.Next,
        AutomotiveLandscapeMiniPlayerAction.Queue,
        AutomotiveLandscapeMiniPlayerAction.Favorite,
    )
}

@Composable
private fun AutomotiveLandscapeMiniPlayerBar(
    snapshot: PlaybackSnapshot,
    lyricsText: String?,
    isFavorite: Boolean,
    canToggleFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onPlayerIntent: (PlayerIntent) -> Unit,
    onOpenQueue: () -> Unit,
) {
    val presentation = currentPlayerPresentation()
    val actionTint = Color.White.copy(alpha = 0.96f)
    val supportingText = lyricsText
        ?.takeIf { hasMiniPlayerLyricsContent(showPortraitLyrics = true, lyricsText = it, loadingText = MINI_PLAYER_LYRICS_LOADING_TEXT) }
        ?: snapshot.currentDisplayArtistName
        ?: uiString(Res.string.common_unknown_artist)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 0.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.42f))
            .border(
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                shape = RoundedCornerShape(26.dp),
            )
            .clickable { presentation.expand() }
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.widthIn(min = 290.dp, max = 330.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            automotiveLandscapeMiniPlayerActions().forEach { action ->
                when (action) {
                    AutomotiveLandscapeMiniPlayerAction.Previous -> {
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipPrevious) }, modifier = Modifier.size(46.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = uiString(Res.string.player_previous_track),
                                tint = actionTint,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    AutomotiveLandscapeMiniPlayerAction.PlayPause -> {
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.TogglePlayPause) }, modifier = Modifier.size(58.dp)) {
                            Icon(
                                imageVector = if (snapshot.isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                                contentDescription = if (snapshot.isPlaying) uiString(Res.string.player_pause) else uiString(Res.string.player_play),
                                tint = actionTint,
                                modifier = Modifier.size(44.dp),
                            )
                        }
                    }

                    AutomotiveLandscapeMiniPlayerAction.Next -> {
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipNext) }, modifier = Modifier.size(46.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = uiString(Res.string.player_next_track),
                                tint = actionTint,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    AutomotiveLandscapeMiniPlayerAction.Queue -> {
                        QueueToggleButton(
                            onClick = onOpenQueue,
                            tint = actionTint,
                            buttonSize = 46.dp,
                            iconSize = 24.dp,
                        )
                    }

                    AutomotiveLandscapeMiniPlayerAction.Favorite -> {
                        FavoriteToggleButton(
                            isFavorite = isFavorite,
                            onClick = onToggleFavorite,
                            tint = if (isFavorite) Color(0xFFE5484D) else actionTint,
                            buttonSize = 46.dp,
                            iconSize = 24.dp,
                            enabled = canToggleFavorite,
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "${formatDuration(snapshot.positionMs)}/${formatDuration(snapshot.durationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.86f),
                maxLines = 1,
            )
            MiniPlayerProgressScrubber(
                snapshot = snapshot,
                onPlayerIntent = onPlayerIntent,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.widthIn(min = 300.dp, max = 390.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            Column(
                modifier = Modifier.weight(1f, fill = false),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = snapshot.currentDisplayTitle,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White.copy(alpha = 0.96f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
            VinylPlaceholder(
                vinylSize = 52.dp,
                artworkLocator = snapshot.currentDisplayArtworkLocator,
                artworkCacheKey = snapshot.currentTrack?.let(::trackArtworkCacheKey),
                spinning = snapshot.isPlaying,
                retainPreviousArtworkWhileLoading = true,
            )
        }
    }
}

@Composable
private fun MiniPlayerHydratingBar(
    mobile: Boolean,
    compact: Boolean,
    glassStyle: MiniPlayerGlassStyle? = null,
) {
    val shape = if (glassStyle != null) RoundedCornerShape(50) else RoundedCornerShape(28.dp)
    val background = if (glassStyle != null) {
        Modifier.miniPlayerGlassBackground(glassStyle, shape).clip(shape)
    } else {
        Modifier.clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.42f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), shape)
    }
    val modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = if (glassStyle != null || mobile || compact) 0.dp else 18.dp, vertical = 12.dp)
        .then(background)
        .padding(horizontal = 18.dp, vertical = 14.dp)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VinylPlaceholder(
            vinylSize = if (mobile) 42.dp else 50.dp,
            artworkLocator = null,
            spinning = false,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = uiString(Res.string.player_restoring_playback_title),
                color = glassStyle?.content ?: LocalContentColor.current,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = uiString(Res.string.player_restoring_playback_description),
                style = MaterialTheme.typography.bodySmall,
                color = glassStyle?.secondaryContent ?: Color.White.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MobileMiniPlayerBar(
    snapshot: PlaybackSnapshot,
    lyricsText: String?,
    showPortraitLyrics: Boolean,
    onPlayerIntent: (PlayerIntent) -> Unit,
    onOpenQueue: () -> Unit,
    glassStyle: MiniPlayerGlassStyle? = null,
) {
    val presentation = currentPlayerPresentation()
    val shape = if (glassStyle != null) RoundedCornerShape(50) else RoundedCornerShape(26.dp)
    val background = if (glassStyle != null) {
        Modifier.miniPlayerGlassBackground(glassStyle, shape).clip(shape)
    } else {
        Modifier.clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.42f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), shape)
    }
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 72.dp.toPx() }
    val maxVisualOffsetPx = with(density) { 84.dp.toPx() }
    var dragOffsetPx by remember(snapshot.currentTrack?.id) { mutableStateOf(0f) }
    val showLyrics = hasMiniPlayerLyricsContent(
        showPortraitLyrics = showPortraitLyrics,
        lyricsText = lyricsText,
        loadingText = MINI_PLAYER_LYRICS_LOADING_TEXT,
    )
    var preferLyricsView by remember(snapshot.currentTrack?.id) { mutableStateOf(false) }
    LaunchedEffect(snapshot.currentTrack?.id, showLyrics) {
        if (showLyrics) {
            preferLyricsView = true
        }
    }
    val animatedDragOffsetPx by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "mobile-mini-player-drag-offset",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (glassStyle != null) 0.dp else 12.dp, vertical = 10.dp)
            .then(background)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .offset { IntOffset(animatedDragOffsetPx.roundToInt(), 0) }
                .pointerInput(snapshot.currentTrack?.id) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount ->
                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(
                                -maxVisualOffsetPx,
                                maxVisualOffsetPx,
                            )
                        },
                        onDragEnd = {
                            val finalOffset = dragOffsetPx
                            dragOffsetPx = 0f
                            when {
                                finalOffset <= -swipeThresholdPx -> onPlayerIntent(PlayerIntent.SkipNext)
                                finalOffset >= swipeThresholdPx -> onPlayerIntent(PlayerIntent.SkipPrevious)
                            }
                        },
                        onDragCancel = { dragOffsetPx = 0f },
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { presentation.expand() }
                .padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VinylPlaceholder(
                vinylSize = 46.dp,
                artworkLocator = snapshot.currentDisplayArtworkLocator,
                artworkCacheKey = snapshot.currentTrack?.let(::trackArtworkCacheKey),
                spinning = snapshot.isPlaying,
                retainPreviousArtworkWhileLoading = true,
            )
            if (showLyrics && preferLyricsView) {
                Text(
                    text = lyricsText.orEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .basicMarquee(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = glassStyle?.content ?: Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                )
            } else {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = snapshot.currentDisplayTitle,
                        fontWeight = FontWeight.SemiBold,
                        color = glassStyle?.content ?: Color.White.copy(alpha = 0.96f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = snapshot.currentDisplayArtistName ?: uiString(Res.string.common_unknown_artist),
                        style = MaterialTheme.typography.bodySmall,
                        color = glassStyle?.secondaryContent ?: Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        QueueToggleButton(
            onClick = onOpenQueue,
            tint = glassStyle?.controlContent ?: Color.White.copy(alpha = 0.96f),
            buttonSize = 46.dp,
            iconSize = 25.dp,
        )
        IconButton(
            onClick = { onPlayerIntent(PlayerIntent.TogglePlayPause) },
            modifier = Modifier.size(50.dp),
        ) {
            if (glassStyle != null && glassStyle.usePlainPlaybackIcon) {
                Icon(
                    imageVector = if (snapshot.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = glassStyle.controlContent,
                    modifier = Modifier.size(28.dp),
                )
            } else {
                Icon(
                    imageVector = if (snapshot.isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                    contentDescription = null,
                    tint = glassStyle?.content ?: Color.White.copy(alpha = 0.96f),
                    modifier = Modifier.size(36.dp),
                )
            }
        }
    }
}

@Composable
private fun rememberMiniPlayerLyricsText(state: PlayerState): String? {
    return resolveMiniPlayerLyricsText(state.lyrics, state.highlightedLineIndex, state.isLyricsLoading)
}

@Composable
private fun rememberCompactPlayerLyricsText(state: PlayerState): String? {
    return remember(
        state.lyrics,
        state.highlightedLineIndex,
    ) {
        resolveCompactPlayerLyricsText(
            lyrics = state.lyrics,
            highlightedLineIndex = state.highlightedLineIndex,
        )
    }
}

private fun resolveHighlightedOrFirstLyricsText(
    lyrics: LyricsDocument?,
    highlightedLineIndex: Int,
): String? {
    val highlighted = lyrics
        ?.lines
        ?.getOrNull(highlightedLineIndex)
        ?.text
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (highlighted != null) {
        return highlighted
    }
    return lyrics
        ?.lines
        ?.firstOrNull { line -> line.text.trim().isNotEmpty() }
        ?.text
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

internal fun resolveMiniPlayerLyricsDescription(lyrics: LyricsDocument?, highlightedLineIndex: Int, isLyricsLoading: Boolean): UiText? =
    resolveHighlightedOrFirstLyricsText(lyrics, highlightedLineIndex)?.let(UiText::Raw)
        ?: if (isLyricsLoading) uiText(Res.string.player_preparing_lyrics) else null
@Composable
internal fun resolveMiniPlayerLyricsText(lyrics: LyricsDocument?, highlightedLineIndex: Int, isLyricsLoading: Boolean): String? =
    resolveMiniPlayerLyricsDescription(lyrics, highlightedLineIndex, isLyricsLoading)?.displayText()

internal fun resolveCompactPlayerLyricsText(
    lyrics: LyricsDocument?,
    highlightedLineIndex: Int,
): String? {
    return resolveHighlightedOrFirstLyricsText(
        lyrics = lyrics,
        highlightedLineIndex = highlightedLineIndex,
    )
}

internal fun shouldShowCompactPlayerLyrics(
    enabled: Boolean,
    compactLyricsText: String?,
): Boolean {
    return enabled && !compactLyricsText.isNullOrBlank()
}

internal fun resolvePlayerInfoVinylSize(
    maxWidth: Dp,
    maxHeight: Dp,
    compact: Boolean,
    hasCompactLyrics: Boolean,
): Dp {
    return if (compact) {
        val widthBound = maxWidth * 0.90f //if (hasCompactLyrics) 0.90f else 0.90f
        val heightReserve = 32.dp //if (hasCompactLyrics) 32.dp else 32.dp
        val heightBound = (maxHeight - heightReserve).coerceAtLeast(180.dp)
        minOf(widthBound, heightBound).coerceIn(
            minimumValue = 220.dp,
            maximumValue = 400.dp //if (hasCompactLyrics) 400.dp else 400.dp
        )
    } else {
        minOf(maxWidth * 0.88f, maxHeight * 0.74f).coerceIn(
            minimumValue = 220.dp,
            maximumValue = 400.dp,
        )
    }
}

internal fun resolvePlayerArtworkDragOffsetPx(
    currentOffsetPx: Float,
    dragAmountPx: Float,
    maxVisualOffsetPx: Float,
): Float {
    if (maxVisualOffsetPx <= 0f) return 0f
    return (currentOffsetPx + dragAmountPx).coerceIn(-maxVisualOffsetPx, maxVisualOffsetPx)
}

internal fun resolvePlayerArtworkSwipeIntent(
    finalOffsetPx: Float,
    swipeThresholdPx: Float,
): PlayerIntent? {
    if (swipeThresholdPx <= 0f) return null
    return when {
        finalOffsetPx <= -swipeThresholdPx -> PlayerIntent.SkipNext
        finalOffsetPx >= swipeThresholdPx -> PlayerIntent.SkipPrevious
        else -> null
    }
}

internal fun resolvePlayerSeekPositionMs(
    positionMs: Long?,
    snapshot: PlaybackSnapshot,
): Long? {
    if (positionMs == null || !snapshot.canSeek || snapshot.durationMs <= 0L) {
        return null
    }
    return positionMs.coerceIn(0L, snapshot.durationMs)
}

internal fun hasMiniPlayerLyricsContent(
    showPortraitLyrics: Boolean,
    lyricsText: String?,
    loadingText: String? = null,
): Boolean {
    return showPortraitLyrics &&
        !lyricsText.isNullOrBlank() &&
        lyricsText != loadingText
}

private val MINI_PLAYER_LYRICS_LOADING_TEXT: String @Composable get() = uiString(Res.string.player_preparing_lyrics)

@Composable
private fun MiniPlayerPlaybackProgress(
    snapshot: PlaybackSnapshot,
    modifier: Modifier = Modifier,
    displayPositionMs: Long = snapshot.positionMs,
) {
    val duration = snapshot.durationMs.coerceAtLeast(1L)
    val progressFraction = (displayPositionMs.coerceIn(0L, duration).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    RoundedSliderTrack(
        progressFraction = progressFraction,
        modifier = modifier.height(8.dp),
        trackHeightPx = with(LocalDensity.current) { 3.dp.toPx() },
    )
}

@Composable
private fun MiniPlayerProgressScrubber(
    snapshot: PlaybackSnapshot,
    onPlayerIntent: (PlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = snapshot.durationMs.coerceAtLeast(1L)
    var dragPositionMs by remember(snapshot.currentTrack?.id, snapshot.durationMs) {
        mutableStateOf<Long?>(null)
    }
    val displayPositionMs = (dragPositionMs ?: snapshot.positionMs).coerceIn(0L, duration)
    Box(
        modifier = modifier.height(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        MiniPlayerPlaybackProgress(
            snapshot = snapshot,
            displayPositionMs = displayPositionMs,
            modifier = Modifier.fillMaxWidth(),
        )
        Slider(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .graphicsLayer(scaleY = 0.36f),
            colors = transparentTrackSliderColors(),
            value = displayPositionMs.toFloat(),
            onValueChange = { dragPositionMs = it.toLong() },
            onValueChangeFinished = {
                val targetPositionMs = resolvePlayerSeekPositionMs(dragPositionMs, snapshot)
                dragPositionMs = null
                if (targetPositionMs != null) {
                    onPlayerIntent(PlayerIntent.SeekTo(targetPositionMs))
                }
            },
            enabled = snapshot.canSeek && snapshot.durationMs > 0L,
            valueRange = 0f..duration.toFloat(),
        )
    }
}

@Composable
private fun PlayerOverlay(
    platform: PlatformDescriptor,
    logger: DiagnosticLogger,
    state: PlayerState,
    appDisplayScalePreset: AppDisplayScalePreset,
    showCompactPlayerLyrics: Boolean,
    playerArtworkStyle: PlayerArtworkStyle,
    showEqualizerEntry: Boolean,
    onOpenEqualizer: () -> Unit,
    lyricsShareThemeTokens: AppThemeTokens,
    lyricsShareTextPalette: AppThemeTextPalette,
    onPlayerIntent: (PlayerIntent) -> Unit,
    isFavorite: Boolean,
    canToggleFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    onlineNavigationSourceId: String? = null,
    onOpenLibraryNavigationTarget: (LibraryNavigationTarget) -> Unit,
) {
    val presentation = currentPlayerPresentation()
    val snapshot = state.effectiveSnapshot
    val track = snapshot.currentTrack ?: return
    var isPureModeRequested by remember { mutableStateOf(false) }
    val artworkLocator = snapshot.currentDisplayArtworkLocator
    val artworkCacheKey = trackArtworkCacheKey(track)
    val preparedBackground = rememberPreparedPlaybackBackground(
        locator = artworkLocator,
        artworkCacheKey = artworkCacheKey,
        enabled = true,
    )
    var displayedBackground by remember {
        mutableStateOf(
            resolveAutomotiveDisplayedPlaybackBackground(
                previous = AutomotiveDisplayedPlaybackBackground.Initial,
                incoming = preparedBackground,
            ),
        )
    }
    LaunchedEffect(preparedBackground) {
        displayedBackground = resolveAutomotiveDisplayedPlaybackBackground(
            previous = displayedBackground,
            incoming = preparedBackground,
        )
    }
    val activeSpec = displayedBackground.spec
    val backgroundBaseColor by animateColorAsState(
        targetValue = Color(activeSpec.baseColorArgb),
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-base",
    )
    val fallbackPrimaryColor by animateColorAsState(
        targetValue = Color(activeSpec.fallbackPrimaryArgb),
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-fallback-primary",
    )
    val fallbackSecondaryColor by animateColorAsState(
        targetValue = Color(activeSpec.fallbackSecondaryArgb),
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-fallback-secondary",
    )
    val uniformScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.uniformScrimAlpha,
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-scrim-uniform",
    )
    val topScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.topScrimAlpha,
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-scrim-top",
    )
    val middleScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.middleScrimAlpha,
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-scrim-middle",
    )
    val bottomScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.bottomScrimAlpha,
        animationSpec = tween(durationMillis = PLAYER_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "player-background-scrim-bottom",
    )
    val lyricsSettingsBackdrop = rememberPlayerLyricsBackdrop(presentation.isLyricsStyleVisible)
    Surface(
        modifier = Modifier.fillMaxSize().playerLyricsBackdropSource(lyricsSettingsBackdrop),
        color = backgroundBaseColor,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            Crossfade(
                targetState = displayedBackground.artworkFrame,
                animationSpec = tween(
                    durationMillis = PLAYER_BACKGROUND_TRANSITION_MS,
                    easing = FastOutSlowInEasing,
                ),
                label = "automotive-player-background-artwork",
                modifier = Modifier.matchParentSize(),
            ) { frame ->
                if (frame != null && supportsSinglePassPlaybackBackgroundShader(frame.nativeHandle)) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawPreparedPlaybackBackgroundWithFallback(
                            blurredBitmap = frame.blurredBitmap,
                            nativeHandle = frame.nativeHandle,
                            baseColor = backgroundBaseColor,
                            coverAlpha = frame.coverAlpha,
                            artworkScale = PLAYER_BACKGROUND_ARTWORK_SCALE,
                            uniformScrimAlpha = uniformScrimAlpha,
                            topScrimAlpha = topScrimAlpha,
                            middleScrimAlpha = middleScrimAlpha,
                            bottomScrimAlpha = bottomScrimAlpha,
                        )
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (frame != null) {
                            Image(
                                bitmap = frame.blurredBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.High,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(
                                        scaleX = PLAYER_BACKGROUND_ARTWORK_SCALE,
                                        scaleY = PLAYER_BACKGROUND_ARTWORK_SCALE,
                                    )
                                    .alpha(frame.coverAlpha),
                            )
                        }
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (frame == null) {
                                val radius = maxOf(size.width, size.height)
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            fallbackPrimaryColor.copy(alpha = 0.42f),
                                            Color.Transparent,
                                        ),
                                        center = Offset(size.width * 0.16f, size.height * 0.70f),
                                        radius = radius * 0.80f,
                                    ),
                                )
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            fallbackSecondaryColor.copy(alpha = 0.34f),
                                            Color.Transparent,
                                        ),
                                        center = Offset(size.width * 0.88f, size.height * 0.22f),
                                        radius = radius * 0.72f,
                                    ),
                                )
                            }
                            drawRect(color = Color.Black.copy(alpha = uniformScrimAlpha))
                            val upperMidScrimAlpha = topScrimAlpha + (middleScrimAlpha - topScrimAlpha) * 0.56f
                            val smoothedMiddleScrimAlpha = middleScrimAlpha + (bottomScrimAlpha - middleScrimAlpha) * 0.06f
                            val lowerMidScrimAlpha = middleScrimAlpha + (bottomScrimAlpha - middleScrimAlpha) * 0.52f
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Black.copy(alpha = topScrimAlpha),
                                    0.28f to Color.Black.copy(alpha = upperMidScrimAlpha),
                                    0.52f to Color.Black.copy(alpha = smoothedMiddleScrimAlpha),
                                    0.76f to Color.Black.copy(alpha = lowerMidScrimAlpha),
                                    1.0f to Color.Black.copy(alpha = bottomScrimAlpha),
                                    startY = 0f,
                                    endY = size.height,
                                ),
                            )
                            drawPlaybackBackgroundDither()
                        }
                    }
                }
            }
            val layoutProfile = AutomotiveLayoutProfile(maxWidth = maxWidth, maxHeight = maxHeight)
            val menuHost = remember(presentation, layoutProfile.orientation, presentation.isExpanded) { Any() }
            val currentMenuHost by rememberUpdatedState(menuHost)
            var isMenuHostActive by remember(menuHost) { mutableStateOf(true) }
            val menuTrackKey = Triple(track.sourceId, track.id, onlineNavigationSourceId)
            val currentMenuTrackKey by rememberUpdatedState(menuTrackKey)
            var isMenuTrackActive by remember(menuHost, menuTrackKey) { mutableStateOf(true) }
            var isMoreSheetVisible by remember(menuHost, menuTrackKey) { mutableStateOf(false) }
            val canChangeSpeed = state.castState.canChangePlaybackSpeed
            var isSpeedSheetVisible by remember(menuHost, menuTrackKey, canChangeSpeed) { mutableStateOf(false) }
            var isSleepTimerSheetVisible by remember(menuHost, menuTrackKey) { mutableStateOf(false) }
            var isOfflineDownloadSheetVisible by remember(menuHost, menuTrackKey) { mutableStateOf(false) }
            fun isCurrentMenuHost() = isMenuHostActive && presentation.isExpanded && currentMenuHost === menuHost
            fun isCurrentMenuTrack() = isCurrentMenuHost() && isMenuTrackActive && currentMenuTrackKey == menuTrackKey
            fun completeMoreAction(action: () -> Unit) {
                if (isMoreSheetVisible && isCurrentMenuTrack()) {
                    isMoreSheetVisible = false
                    action()
                }
            }
            val onOpenMore: () -> Unit = {
                if (isCurrentMenuTrack()) isMoreSheetVisible = true
            }
            DisposableEffect(menuHost, menuTrackKey) {
                onDispose {
                    isMenuTrackActive = false
                    isMoreSheetVisible = false
                    isSpeedSheetVisible = false
                    isSleepTimerSheetVisible = false
                    isOfflineDownloadSheetVisible = false
                }
            }
            DisposableEffect(presentation, menuHost) {
                onDispose {
                    isMenuHostActive = false
                    presentation.closeCast()
                }
            }
            val mobilePlayback = false
            val wide = layoutProfile.isExpandedLayout
            if (presentation.isLyricsStyleVisible) {
                PlayerLyricsSettingsOverlay(state, mobile = mobilePlayback && !wide, onIntent = onPlayerIntent, backdrop = lyricsSettingsBackdrop)
            }
            val isPureMode = wide && isPureModeRequested
            val useTapToRevealLyrics = layoutProfile.isCompactLayout
            val useAutomotiveLandscapePlayer =
                layoutProfile.isLandscape
            PlatformBackHandler(
                onBack = {
                    if (
                        shouldExitAutomotivePureModeOnBack(
                            useAutomotiveLandscapePlayer = useAutomotiveLandscapePlayer,
                            isPureMode = isPureMode,
                        )
                    ) {
                        isPureModeRequested = false
                    } else {
                        presentation.collapse()
                    }
                },
            )
            LaunchedEffect(wide) {
                if (!wide) {
                    isPureModeRequested = false
                }
            }
            LaunchedEffect(platform.name, maxWidth, maxHeight) {
                logger.debug(PLAYER_UI_LOG_TAG) {
                    "platform=${platform.name} maxWidth=$maxWidth maxHeight=$maxHeight orientation=${layoutProfile.orientation} wide=$wide useTapToRevealLyrics=$useTapToRevealLyrics"
                }
            }
            if (useAutomotiveLandscapePlayer) {
                AutomotiveLandscapePlayerOverlayContent(
                    state = state,
                    track = track,
                    artworkBitmap = null,
                    appDisplayScalePreset = appDisplayScalePreset,
                    isPureMode = isPureMode,
                    playerArtworkStyle = playerArtworkStyle,
                    isFavorite = isFavorite,
                    canToggleFavorite = canToggleFavorite,
                    onToggleFavorite = onToggleFavorite,
                    onOpenQueue = onOpenQueue,
                    onOpenMore = onOpenMore,
                    onlineNavigationSourceId = onlineNavigationSourceId,
                    onOpenLibraryNavigationTarget = onOpenLibraryNavigationTarget,
                    onPlayerIntent = onPlayerIntent,
                    onPureModeChanged = { isPureModeRequested = it },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 26.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(
                            onClick = { presentation.collapse() },
                            modifier = Modifier.padding(start = 0.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = uiString(Res.string.player_collapse),
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(34.dp),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LyricsStyleButton(onClick = { presentation.openLyricsStyle() })
                            IconButton(
                                onClick = { presentation.openShare() },
                                enabled = state.lyrics != null && !state.isLyricsLoading,
                                modifier = Modifier.size(52.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = uiString(Res.string.lyrics_share_action),
                                    tint = if (state.lyrics != null && !state.isLyricsLoading) {
                                        Color.White.copy(alpha = 0.92f)
                                    } else {
                                        Color.White.copy(alpha = 0.42f)
                                    },
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            IconButton(
                                onClick = { presentation.openSearch() },
                                modifier = Modifier.size(52.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = uiString(Res.string.lyrics_manual_search_action),
                                    tint = Color.White.copy(alpha = 0.92f),
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                    AutomotivePortraitPlayerPane(
                        state = state,
                        track = track,
                        artworkBitmap = null,
                        showCompactPlayerLyrics = showCompactPlayerLyrics,
                        playerArtworkStyle = playerArtworkStyle,
                        onPlayerIntent = onPlayerIntent,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                    PlayerBottomControls(
                        snapshot = snapshot,
                        sleepTimer = state.sleepTimer,
                        track = track,
                        mobilePlayback = mobilePlayback,
                        wide = wide,
                        isFavorite = isFavorite,
                        canToggleFavorite = canToggleFavorite,
                        onToggleFavorite = onToggleFavorite,
                        onOpenAddToPlaylist = onOpenAddToPlaylist,
                        onOpenQueue = onOpenQueue,
                        onOpenMore = onOpenMore,
                        onPlayerIntent = onPlayerIntent,
                        onlineNavigationSourceId = onlineNavigationSourceId,
                        onOpenLibraryNavigationTarget = onOpenLibraryNavigationTarget,
                    )
                }

            }
            if (presentation.isLyricsShareVisible) {
                LynMusicTheme(
                    themeTokens = lyricsShareThemeTokens,
                    textPalette = lyricsShareTextPalette,
                ) {
                    LyricsShareOverlay(
                        platform = platform,
                        state = state,
                        onPlayerIntent = onPlayerIntent,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            val navigationTargets = remember(
                snapshot.currentDisplayArtistName,
                snapshot.currentDisplayAlbumTitle,
                track.artistName,
                track.albumTitle,
                track.albumId,
                track.artistId,
                track.artworkLocator,
                onlineNavigationSourceId,
            ) {
                if (onlineNavigationSourceId != null) {
                    deriveOnlinePlaybackLibraryNavigationTargets(
                        snapshot = snapshot,
                        track = track,
                        sourceId = onlineNavigationSourceId,
                    )
                } else {
                    derivePlaybackLibraryNavigationTargets(snapshot, track)
                }
            }
            val offlineUiState = LocalOfflineDownloadUiState.current
            val offlineDownload = offlineUiState.downloadsByTrackId[track.id]
            val onOfflineDownloadIntent = offlineUiState.onIntent
            val currentOfflineDownloadIntent by rememberUpdatedState(onOfflineDownloadIntent)
            val showOfflineDownloadEntry = platform.supportsOfflineDownloadUiActions() &&
                supportsOfflineDownload(track) && onOfflineDownloadIntent != null
            val currentShowOfflineDownloadEntry by rememberUpdatedState(showOfflineDownloadEntry)
            if (isMoreSheetVisible && isCurrentMenuTrack()) {
                CompactPlayerMoreSheet(
                    snapshot = snapshot,
                    track = track,
                    navigationTargets = navigationTargets,
                    sleepTimer = state.sleepTimer,
                    castState = state.castState,
                    castMessage = state.castMessage?.displayText(),
                    onDismiss = { isMoreSheetVisible = false },
                    onOpenLyricsStyle = { completeMoreAction { presentation.openLyricsStyle() } },
                    onOpenAddToPlaylist = { completeMoreAction(onOpenAddToPlaylist) },
                    onOpenLibraryNavigationTarget = { target ->
                        completeMoreAction { onOpenLibraryNavigationTarget(target) }
                    },
                    showOfflineDownload = showOfflineDownloadEntry,
                    offlineDownloadStatus = compactPlayerOfflineDownloadStatusLabel(offlineDownload),
                    onOpenOfflineDownload = {
                        completeMoreAction {
                            if (currentShowOfflineDownloadEntry) isOfflineDownloadSheetVisible = true
                        }
                    },
                    onOpenPlaybackSpeed = { completeMoreAction { isSpeedSheetVisible = true } },
                    onOpenSleepTimer = { completeMoreAction { isSleepTimerSheetVisible = true } },
                    onOpenCast = { completeMoreAction { presentation.openCast() } },
                    showEqualizerEntry = showEqualizerEntry,
                    onOpenEqualizer = { completeMoreAction(onOpenEqualizer) },
                )
            }
            if (presentation.isCastSheetVisible && isCurrentMenuHost()) {
                CastDeviceBottomSheet(
                    castState = state.castState,
                    castMessage = state.castMessage?.displayText(),
                    onDismiss = { if (isCurrentMenuHost()) presentation.closeCast() },
                    onRefresh = { if (isCurrentMenuHost()) onPlayerIntent(PlayerIntent.RefreshCastDevices) },
                    onCastDevice = { deviceId ->
                        if (isCurrentMenuHost()) onPlayerIntent(PlayerIntent.CastToDevice(deviceId))
                    },
                    onStopCast = { if (isCurrentMenuHost()) onPlayerIntent(PlayerIntent.StopCast) },
                )
            }
            if (isOfflineDownloadSheetVisible && showOfflineDownloadEntry && isCurrentMenuTrack()) {
                TrackOfflineDownloadBottomSheet(
                    track = track,
                    download = offlineDownload,
                    onIntent = { intent ->
                        // Download rows dismiss their sheet before dispatching the selected action.
                        if (isCurrentMenuTrack() && currentShowOfflineDownloadEntry) {
                            currentOfflineDownloadIntent?.invoke(intent)
                        }
                    },
                    onDismiss = { isOfflineDownloadSheetVisible = false },
                )
            }
            if (isSpeedSheetVisible && canChangeSpeed && isCurrentMenuTrack()) {
                PlaybackSpeedBottomSheet(
                    speed = snapshot.playbackSpeed,
                    onDismiss = { isSpeedSheetVisible = false },
                    onSelect = { speed ->
                        if (isSpeedSheetVisible && isCurrentMenuTrack()) {
                            isSpeedSheetVisible = false
                            onPlayerIntent(PlayerIntent.SetPlaybackSpeed(speed))
                        }
                    },
                )
            }
            if (isSleepTimerSheetVisible && isCurrentMenuTrack()) {
                SleepTimerBottomSheet(
                    sleepTimer = state.sleepTimer,
                    onDismiss = { isSleepTimerSheetVisible = false },
                    onStartTimer = { minutes ->
                        if (isSleepTimerSheetVisible && isCurrentMenuTrack()) {
                            isSleepTimerSheetVisible = false
                            onPlayerIntent(PlayerIntent.StartSleepTimer(minutes))
                        }
                    },
                    onCancelTimer = {
                        if (isSleepTimerSheetVisible && isCurrentMenuTrack()) {
                            isSleepTimerSheetVisible = false
                            onPlayerIntent(PlayerIntent.CancelSleepTimer)
                        }
                    },
                )
            }
        }
    }
}

internal fun shouldExitAutomotivePureModeOnBack(
    useAutomotiveLandscapePlayer: Boolean,
    isPureMode: Boolean,
): Boolean = useAutomotiveLandscapePlayer && isPureMode

internal fun shouldRenderPlaybackBackgroundArtwork(
    platform: PlatformDescriptor,
    artworkLocator: String?,
): Boolean {
    return platform.capabilities.supportsPlaybackBackgroundArtworkBlur &&
        !artworkLocator.isNullOrBlank()
}

internal data class AutomotivePlaybackBackgroundArtworkFrame(
    val identity: Any,
    val blurredBitmap: ImageBitmap,
    val coverAlpha: Float,
    val nativeHandle: Any? = null,
)

internal data class AutomotiveDisplayedPlaybackBackground(
    val artworkFrame: AutomotivePlaybackBackgroundArtworkFrame?,
    val spec: PlayerArtworkBackgroundSpec,
) {
    companion object {
        val Initial = AutomotiveDisplayedPlaybackBackground(
            artworkFrame = null,
            spec = applyAutomotivePlaybackScrimFloor(DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )
    }
}

internal fun applyAutomotivePlaybackScrimFloor(
    spec: PlayerArtworkBackgroundSpec,
): PlayerArtworkBackgroundSpec {
    val uniform = maxOf(spec.uniformScrimAlpha, AUTOMOTIVE_MIN_UNIFORM_SCRIM_ALPHA)
    val top = maxOf(spec.topScrimAlpha, AUTOMOTIVE_MIN_TOP_SCRIM_ALPHA)
    val middle = maxOf(spec.middleScrimAlpha, AUTOMOTIVE_MIN_MIDDLE_SCRIM_ALPHA, top)
    val bottom = maxOf(spec.bottomScrimAlpha, AUTOMOTIVE_MIN_BOTTOM_SCRIM_ALPHA, middle)
    return spec.copy(
        uniformScrimAlpha = uniform,
        topScrimAlpha = top,
        middleScrimAlpha = middle,
        bottomScrimAlpha = bottom,
    )
}

internal fun resolveAutomotiveDisplayedPlaybackBackground(
    previous: AutomotiveDisplayedPlaybackBackground,
    incoming: PreparedPlaybackBackgroundState,
): AutomotiveDisplayedPlaybackBackground {
    return when (incoming) {
        PreparedPlaybackBackgroundState.Loading -> previous
        is PreparedPlaybackBackgroundState.Ready -> {
            val tunedSpec = applyAutomotivePlaybackScrimFloor(incoming.spec)
            AutomotiveDisplayedPlaybackBackground(
                artworkFrame = AutomotivePlaybackBackgroundArtworkFrame(
                    identity = incoming.key,
                    blurredBitmap = incoming.blurredBitmap,
                    coverAlpha = tunedSpec.coverAlpha,
                    nativeHandle = incoming.nativeHandle,
                ),
                spec = tunedSpec,
            )
        }
        is PreparedPlaybackBackgroundState.Fallback -> {
            val tunedSpec = applyAutomotivePlaybackScrimFloor(incoming.spec)
            AutomotiveDisplayedPlaybackBackground(
                artworkFrame = incoming.blurredBitmap?.let { bitmap ->
                    AutomotivePlaybackBackgroundArtworkFrame(
                        identity = AUTOMOTIVE_FALLBACK_BACKGROUND_FRAME_ID,
                        blurredBitmap = bitmap,
                        coverAlpha = tunedSpec.coverAlpha,
                        nativeHandle = incoming.nativeHandle,
                    )
                },
                spec = tunedSpec,
            )
        }
    }
}

private const val PLAYER_BACKGROUND_TRANSITION_MS = 380
private const val PLAYER_BACKGROUND_ARTWORK_SCALE = 1.04f
private const val AUTOMOTIVE_FALLBACK_BACKGROUND_FRAME_ID = "automotive-playback-background-fallback"
private const val AUTOMOTIVE_MIN_UNIFORM_SCRIM_ALPHA = 0.22f
private const val AUTOMOTIVE_MIN_TOP_SCRIM_ALPHA = 0.10f
private const val AUTOMOTIVE_MIN_MIDDLE_SCRIM_ALPHA = 0.20f
private const val AUTOMOTIVE_MIN_BOTTOM_SCRIM_ALPHA = 0.54f

@Composable
private fun AutomotivePortraitPlayerPane(
    state: PlayerState,
    track: Track,
    artworkBitmap: ImageBitmap?,
    showCompactPlayerLyrics: Boolean,
    playerArtworkStyle: PlayerArtworkStyle,
    onPlayerIntent: (PlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compactLyricsFont = rememberPlayerLyricsFont(state, onPlayerIntent)
    val compactLyricsText = rememberCompactPlayerLyricsText(state)
    val displayCompactLyricsText = compactLyricsText.takeIf {
        shouldShowCompactPlayerLyrics(
            enabled = showCompactPlayerLyrics,
            compactLyricsText = compactLyricsText,
        )
    }
    var lyricsVisible by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(30.dp))
                .alpha(if (lyricsVisible) 0f else 1f)
                .clickable(
                    enabled = !lyricsVisible,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { lyricsVisible = true },
        ) {
            PlayerInfoPane(
                snapshot = state.effectiveSnapshot,
                track = track,
                artworkBitmap = artworkBitmap,
                playerArtworkStyle = playerArtworkStyle,
                modifier = Modifier.fillMaxSize(),
                compact = true,
                compactLyricsText = displayCompactLyricsText,
                compactLyricsStyle = state.lyricsStyle,
                compactLyricsFont = compactLyricsFont,
                onPlayerIntent = onPlayerIntent,
            )
        }
        if (lyricsVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { lyricsVisible = false },
            ) {
                PlayerLyricsPane(
                    state = state,
                    track = track,
                    onPlayerIntent = onPlayerIntent,
                    modifier = Modifier.fillMaxSize(),
                    compact = true,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerInfoPane(
    snapshot: PlaybackSnapshot,
    track: Track,
    artworkBitmap: ImageBitmap? = null,
    playerArtworkStyle: PlayerArtworkStyle,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    compactLyricsText: String? = null,
    compactLyricsStyle: top.iwesley.lyn.music.core.model.PlayerLyricsStyle = top.iwesley.lyn.music.core.model.PlayerLyricsStyle(),
    compactLyricsFont: androidx.compose.ui.text.font.FontFamily? = null,
    onPlayerIntent: ((PlayerIntent) -> Unit)? = null,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val hasCompactLyrics = compact && !compactLyricsText.isNullOrBlank()
        val vinylSize = remember(maxWidth, maxHeight, compact, hasCompactLyrics) {
            resolvePlayerInfoVinylSize(
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                compact = compact,
                hasCompactLyrics = hasCompactLyrics,
            )
        }
        val compactLyricsAreaTopOffset = ((maxHeight - vinylSize) / 2) + vinylSize
        val compactLyricsAreaHeight = (maxHeight - compactLyricsAreaTopOffset).coerceAtLeast(0.dp)
        if (onPlayerIntent != null) {
            SwipeablePlayerArtwork(
                snapshot = snapshot,
                artworkBitmap = artworkBitmap,
                playerArtworkStyle = playerArtworkStyle,
                vinylSize = vinylSize,
                onPlayerIntent = onPlayerIntent,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            PlayerArtworkDisplay(
                style = playerArtworkStyle,
                artworkSize = vinylSize,
                artworkBitmap = artworkBitmap,
                artworkLocator = snapshot.currentDisplayArtworkLocator,
                artworkCacheKey = snapshot.currentTrack?.let(::trackArtworkCacheKey),
                spinning = snapshot.isPlaying,
                vinylArtworkDiameterFraction = PLAYER_INFO_VINYL_ARTWORK_DIAMETER_FRACTION,
                vinylInnerGlowDiameterFraction = PLAYER_INFO_VINYL_INNER_GLOW_DIAMETER_FRACTION,
                maxArtworkDecodeSizePx = ArtworkDecodeSize.Player,
                retainPreviousArtworkWhileLoading = true,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (hasCompactLyrics) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = compactLyricsAreaTopOffset)
                    .fillMaxWidth()
                    .height(compactLyricsAreaHeight),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = compactLyricsText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp)
                        .basicMarquee(),
                    style = MaterialTheme.typography.bodyLarge.withPlayerLyricsStyle(compactLyricsStyle, compactLyricsFont),
                    color = Color(compactLyricsStyle.highlightArgb).copy(alpha = 0.78f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

@Composable
private fun SwipeablePlayerArtwork(
    snapshot: PlaybackSnapshot,
    artworkBitmap: ImageBitmap?,
    playerArtworkStyle: PlayerArtworkStyle,
    vinylSize: Dp,
    onPlayerIntent: (PlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 72.dp.toPx() }
    val maxVisualOffsetPx = with(density) {
        minOf(vinylSize * 0.32f, 132.dp).toPx()
    }
    var dragOffsetPx by remember(snapshot.currentTrack?.id) { mutableStateOf(0f) }
    val animatedDragOffsetPx by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "player-artwork-swipe-offset",
    )
    Box(
        modifier = modifier
            .size(vinylSize)
            .offset { IntOffset(animatedDragOffsetPx.roundToInt(), 0) }
            .pointerInput(snapshot.currentTrack?.id, swipeThresholdPx, maxVisualOffsetPx) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount ->
                        dragOffsetPx = resolvePlayerArtworkDragOffsetPx(
                            currentOffsetPx = dragOffsetPx,
                            dragAmountPx = dragAmount,
                            maxVisualOffsetPx = maxVisualOffsetPx,
                        )
                    },
                    onDragEnd = {
                        val swipeIntent = resolvePlayerArtworkSwipeIntent(
                            finalOffsetPx = dragOffsetPx,
                            swipeThresholdPx = swipeThresholdPx,
                        )
                        dragOffsetPx = 0f
                        if (swipeIntent != null) {
                            onPlayerIntent(swipeIntent)
                        }
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        PlayerArtworkDisplay(
            style = playerArtworkStyle,
            artworkSize = vinylSize,
            artworkBitmap = artworkBitmap,
            artworkLocator = snapshot.currentDisplayArtworkLocator,
            artworkCacheKey = snapshot.currentTrack?.let(::trackArtworkCacheKey),
            spinning = snapshot.isPlaying,
            vinylArtworkDiameterFraction = PLAYER_INFO_VINYL_ARTWORK_DIAMETER_FRACTION,
            vinylInnerGlowDiameterFraction = PLAYER_INFO_VINYL_INNER_GLOW_DIAMETER_FRACTION,
            maxArtworkDecodeSizePx = ArtworkDecodeSize.Player,
            retainPreviousArtworkWhileLoading = true,
        )
    }
}

@Composable
private fun PlayerBottomControls(
    snapshot: PlaybackSnapshot,
    sleepTimer: SleepTimerState,
    track: Track,
    mobilePlayback: Boolean,
    wide: Boolean,
    isFavorite: Boolean,
    canToggleFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenMore: () -> Unit,
    onPlayerIntent: (PlayerIntent) -> Unit,
    onlineNavigationSourceId: String? = null,
    onOpenLibraryNavigationTarget: (LibraryNavigationTarget) -> Unit,
) {
    val favoriteTint = if (isFavorite) Color(0xFFE5484D) else Color.White.copy(alpha = 0.96f)
    val modeButtonSize = 42.dp
    val modeIconSize = 22.dp
    val skipButtonSize = 45.dp
    val skipIconSize = 27.dp
    val playButtonSize = 60.dp
    val playIconSize = 42.dp
    if (!wide) {
        val navigationTargets = remember(
            mobilePlayback,
            snapshot.currentDisplayArtistName,
            snapshot.currentDisplayAlbumTitle,
            track.artistName,
            track.albumTitle,
            track.albumId,
            track.artistId,
            track.artworkLocator,
            onlineNavigationSourceId,
        ) {
            if (!mobilePlayback) {
                PlaybackLibraryNavigationTargets(albumTarget = null, artistTarget = null)
            } else if (onlineNavigationSourceId != null) {
                deriveOnlinePlaybackLibraryNavigationTargets(
                    snapshot = snapshot,
                    track = track,
                    sourceId = onlineNavigationSourceId,
                )
            } else {
                derivePlaybackLibraryNavigationTargets(snapshot, track)
            }
        }
        val artistNavigationTarget = navigationTargets.artistTarget
        val mobileTopActionButtonSize = 58.dp
        val mobileTopActionIconSize = 30.dp
        val mobileBottomActionButtonSize = 62.dp
        val mobileBottomActionIconSize = 32.dp
        val mobileModeButtonSize = 54.dp
        val mobileModeIconSize = 26.dp
        val mobileSkipButtonSize = 58.dp
        val mobileSkipIconSize = 32.dp
        val mobilePlayButtonSize = 76.dp
        val mobilePlayIconSize = 52.dp
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 5.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = snapshot.currentDisplayTitle,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 20.sp,
                            lineHeight = 28.sp,
                        ),
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White.copy(alpha = 0.96f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = snapshot.currentDisplayArtistName ?: uiString(Res.string.common_unknown_artist),
                        modifier = if (artistNavigationTarget != null) {
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenLibraryNavigationTarget(artistNavigationTarget) }
                        } else {
                            Modifier
                        },
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FavoriteToggleButton(
                        isFavorite = isFavorite,
                        onClick = onToggleFavorite,
                        tint = favoriteTint,
                        buttonSize = mobileTopActionButtonSize,
                        iconSize = mobileTopActionIconSize,
                        enabled = canToggleFavorite,
                    )
                    CompactPlayerMoreButton(
                        onClick = onOpenMore,
                        tint = Color.White.copy(alpha = 0.96f),
                        buttonSize = mobileTopActionButtonSize,
                        iconSize = mobileTopActionIconSize,
                    )
                }
            }
            PlaybackProgress(
                snapshot = snapshot,
                onPlayerIntent = onPlayerIntent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                showTimeLabels = false,
                floating = true,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDuration(snapshot.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
                Text(
                    text = formatDuration(snapshot.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onPlayerIntent(PlayerIntent.CycleMode) }, modifier = Modifier.size(mobileModeButtonSize)) {
                    Icon(
                        imageVector = playbackModeIcon(snapshot.mode),
                        contentDescription = null,
                        modifier = Modifier.size(mobileModeIconSize),
                        tint = Color.White.copy(alpha = 0.92f),
                    )
                }
                IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipPrevious) }, modifier = Modifier.size(mobileSkipButtonSize)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = uiString(Res.string.player_previous_track),
                        modifier = Modifier.size(mobileSkipIconSize),
                        tint = Color.White.copy(alpha = 0.92f),
                    )
                }
                IconButton(onClick = { onPlayerIntent(PlayerIntent.TogglePlayPause) }, modifier = Modifier.size(mobilePlayButtonSize)) {
                    Icon(
                        imageVector = if (snapshot.isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                        contentDescription = null,
                        modifier = Modifier.size(mobilePlayIconSize),
                        tint = Color.White.copy(alpha = 0.96f),
                    )
                }
                IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipNext) }, modifier = Modifier.size(mobileSkipButtonSize)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = uiString(Res.string.player_next_track),
                        modifier = Modifier.size(mobileSkipIconSize),
                        tint = Color.White.copy(alpha = 0.92f),
                    )
                }
                QueueToggleButton(
                    onClick = onOpenQueue,
                    tint = Color.White.copy(alpha = 0.96f),
                    buttonSize = mobileBottomActionButtonSize,
                    iconSize = mobileBottomActionIconSize,
                )
            }
        }
        return
    }
    var isSleepTimerDialogVisible by rememberSaveable(track.id) { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDuration(snapshot.positionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
                Text(
                    text = formatDuration(snapshot.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
            if (wide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = track.sourceId.substringBefore('-').uppercase(),
                        modifier = Modifier.weight(0.30f),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.weight(0.40f),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.CycleMode) }, modifier = Modifier.size(modeButtonSize)) {
                            Icon(
                                imageVector = playbackModeIcon(snapshot.mode),
                                contentDescription = null,
                                modifier = Modifier.size(modeIconSize),
                                tint = Color.White.copy(alpha = 0.92f),
                            )
                        }
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipPrevious) }, modifier = Modifier.size(skipButtonSize)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = uiString(Res.string.player_previous_track),
                                modifier = Modifier.size(skipIconSize),
                                tint = Color.White.copy(alpha = 0.92f),
                            )
                        }
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.TogglePlayPause) }, modifier = Modifier.size(playButtonSize)) {
                            Icon(
                                imageVector = if (snapshot.isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                                contentDescription = null,
                                modifier = Modifier.size(playIconSize),
                                tint = Color.White.copy(alpha = 0.96f),
                            )
                        }
                        IconButton(onClick = { onPlayerIntent(PlayerIntent.SkipNext) }, modifier = Modifier.size(skipButtonSize)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = uiString(Res.string.player_next_track),
                                modifier = Modifier.size(skipIconSize),
                                tint = Color.White.copy(alpha = 0.92f),
                            )
                        }
                        QueueToggleButton(
                            onClick = onOpenQueue,
                            tint = Color.White.copy(alpha = 0.96f),
                            buttonSize = skipButtonSize,
                            iconSize = modeIconSize,
                        )
                    }
                    Row(
                        modifier = Modifier.weight(0.30f),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AddToPlaylistButton(
                            onClick = onOpenAddToPlaylist,
                            tint = Color.White.copy(alpha = 0.96f),
                        )
                        SleepTimerButton(
                            sleepTimer = sleepTimer,
                            onClick = { isSleepTimerDialogVisible = true },
                            tint = Color.White.copy(alpha = 0.96f),
                        )
                        FavoriteToggleButton(
                            isFavorite = isFavorite,
                            onClick = onToggleFavorite,
                            tint = favoriteTint,
                            enabled = canToggleFavorite,
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            PlaybackVolume(snapshot, onPlayerIntent, sliderWidthFraction = 0.5f)
                        }
                    }
                }
            }
        }
        PlaybackProgress(
            snapshot = snapshot,
            onPlayerIntent = onPlayerIntent,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 5.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            showTimeLabels = false,
            floating = true,
        )
    }
    if (isSleepTimerDialogVisible) {
        SleepTimerDialog(
            sleepTimer = sleepTimer,
            onDismiss = { isSleepTimerDialogVisible = false },
            onStartTimer = { minutes ->
                onPlayerIntent(PlayerIntent.StartSleepTimer(minutes))
                isSleepTimerDialogVisible = false
            },
            onCancelTimer = {
                onPlayerIntent(PlayerIntent.CancelSleepTimer)
                isSleepTimerDialogVisible = false
            },
        )
    }
}

@Composable
private fun QueueToggleButton(
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.primary,
    buttonSize: androidx.compose.ui.unit.Dp = 48.dp,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(buttonSize)) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
            contentDescription = uiString(Res.string.player_queue_title),
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun AddToPlaylistButton(
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.primary,
    buttonSize: androidx.compose.ui.unit.Dp = 48.dp,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(buttonSize)) {
        Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = uiString(Res.string.playlist_add_track),
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun SleepTimerButton(
    sleepTimer: SleepTimerState,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.primary,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 24.dp,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(buttonSize)) {
        Icon(
            imageVector = Icons.Rounded.Timer,
            contentDescription = uiString(Res.string.player_sleep_timer_title),
            tint = if (sleepTimer.isActive) Color(0xFFE5484D) else tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun CompactPlayerMoreButton(
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.primary,
    buttonSize: androidx.compose.ui.unit.Dp = 48.dp,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(buttonSize)) {
        Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = uiString(Res.string.common_more_actions),
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactPlayerMoreSheet(
    snapshot: PlaybackSnapshot,
    track: Track,
    navigationTargets: PlaybackLibraryNavigationTargets,
    sleepTimer: SleepTimerState,
    castState: CastSessionState,
    castMessage: String?,
    onDismiss: () -> Unit,
    onOpenLyricsStyle: () -> Unit,
    onOpenAddToPlaylist: () -> Unit,
    showOfflineDownload: Boolean,
    offlineDownloadStatus: String,
    onOpenOfflineDownload: () -> Unit,
    onOpenPlaybackSpeed: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenLibraryNavigationTarget: (LibraryNavigationTarget) -> Unit,
    showEqualizerEntry: Boolean,
    onOpenEqualizer: () -> Unit,
) {
    val shellColors = mainShellColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appDensity = LocalDensity.current
    val artistTarget = navigationTargets.artistTarget
    val albumTarget = navigationTargets.albumTarget
    val technicalSummary = formatTrackTechnicalSummary(track)
    val currentPlaybackAudioQuality = if (currentPlatformDescriptor.isAndroidPlatform()) {
        formatAndroidCurrentPlaybackAudioQuality(
            track = track,
            audioFormat = snapshot.currentPlaybackAudioFormat,
            navidromeQuality = snapshot.currentNavidromeAudioQuality,
        )
    } else {
        formatCurrentNavidromePlaybackAudioQuality(
            track = track,
            audioQuality = snapshot.currentNavidromeAudioQuality,
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = shellColors.navContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        dragHandle = {
            CompositionLocalProvider(LocalDensity provides appDensity) {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 8.dp)
                        .size(width = 50.dp, height = 5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(shellColors.cardBorder.copy(alpha = 0.75f)),
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalDensity provides appDensity) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = uiString(Res.string.common_more_actions),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = compactPlayerMoreTrackTitle(snapshot, track),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = technicalSummary,
                    modifier = Modifier.padding(bottom = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.FormatPaint,
                        title = uiString(Res.string.player_lyrics_style),
                        value = "${uiString(Res.string.player_lyrics_highlight)} · ${uiString(Res.string.player_lyrics_size)} · ${uiString(Res.string.player_lyrics_font)}",
                        enabled = true,
                        onClick = onOpenLyricsStyle,
                        verticalPadding = 10.dp,
                    )
                    currentPlaybackAudioQuality?.let { qualityText ->
                        CompactPlayerMoreSheetRow(
                            icon = Icons.Rounded.GraphicEq,
                            title = uiString(Res.string.player_current_quality_label),
                            value = qualityText,
                            enabled = true,
                            clickable = false,
                            onClick = {},
                            verticalPadding = 10.dp,
                        )
                    }
                    if (showEqualizerEntry) {
                        CompactPlayerMoreSheetRow(
                            icon = Icons.Rounded.GraphicEq,
                            title = uiString(Res.string.settings_equalizer_title),
                            value = uiString(Res.string.player_sound_settings_title),
                            enabled = true,
                            onClick = onOpenEqualizer,
                            verticalPadding = 10.dp,
                        )
                    }
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Cast,
                        title = uiString(Res.string.player_cast_action),
                        value = castMessage ?: castSessionStatusText(castState).displayText(),
                        enabled = true,
                        onClick = onOpenCast,
                        verticalPadding = 10.dp,
                    )
                    if (showOfflineDownload) {
                        CompactPlayerMoreSheetRow(
                            icon = Icons.Rounded.Download,
                            title = uiString(Res.string.player_offline_downloads_title),
                            value = offlineDownloadStatus,
                            enabled = true,
                            onClick = onOpenOfflineDownload,
                            verticalPadding = 10.dp,
                        )
                    }
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Person,
                        title = uiString(Res.string.common_artist),
                        value = compactPlayerMoreArtistLabel(snapshot, track),
                        enabled = artistTarget != null,
                        onClick = { artistTarget?.let(onOpenLibraryNavigationTarget) },
                        verticalPadding = 10.dp,
                    )
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Album,
                        title = uiString(Res.string.library_albums_title),
                        value = compactPlayerMoreAlbumLabel(snapshot, track),
                        enabled = albumTarget != null,
                        onClick = { albumTarget?.let(onOpenLibraryNavigationTarget) },
                        verticalPadding = 10.dp,
                    )
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Add,
                        title = uiString(Res.string.playlist_add_track),
                        value = uiString(Res.string.playlist_save_action),
                        enabled = true,
                        onClick = onOpenAddToPlaylist,
                        verticalPadding = 10.dp,
                    )
                    if (castState.canChangePlaybackSpeed) {
                        CompactPlayerMoreSheetRow(
                            icon = Icons.Rounded.Speed,
                            title = uiString(Res.string.player_playback_speed),
                            value = formatPlaybackSpeed(snapshot.playbackSpeed),
                            enabled = true,
                            onClick = onOpenPlaybackSpeed,
                            verticalPadding = 10.dp,
                        )
                    }
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Timer,
                        title = uiString(Res.string.player_sleep_timer_title),
                        value = sleepTimerStatusText(sleepTimer),
                        enabled = true,
                        onClick = onOpenSleepTimer,
                        verticalPadding = 10.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CastDeviceBottomSheet(
    castState: CastSessionState,
    castMessage: String?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onCastDevice: (String) -> Unit,
    onStopCast: () -> Unit,
) {
    val shellColors = mainShellColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appDensity = LocalDensity.current
    val statusText = castMessage ?: castSessionStatusText(castState).displayText()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = shellColors.navContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        dragHandle = {
            CompositionLocalProvider(LocalDensity provides appDensity) {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 8.dp)
                        .size(width = 50.dp, height = 5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(shellColors.cardBorder.copy(alpha = 0.75f)),
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalDensity provides appDensity) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = uiString(Res.string.player_cast_action),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    color = if (castState.status == CastSessionStatus.Failed || castMessage != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = !castState.isConnecting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(uiString(Res.string.cast_search_again_action), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (castState.isCasting) {
                        Button(
                            onClick = onStopCast,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(uiString(Res.string.cast_stop_action), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (castState.devices.isEmpty()) {
                    CompactPlayerMoreSheetRow(
                        icon = Icons.Rounded.Cast,
                        title = if (castState.isSearching) uiString(Res.string.cast_searching_devices_status) else uiString(Res.string.cast_devices_empty_title),
                        value = if (castState.isSearching) uiString(Res.string.cast_same_network_hint) else uiString(Res.string.cast_search_retry_hint),
                        enabled = false,
                        onClick = {},
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(castState.devices, key = { it.id }) { device ->
                            val isSelected = castState.selectedDeviceId == device.id
                            CompactPlayerMoreSheetRow(
                                icon = Icons.Rounded.Cast,
                                title = device.displayNameText().displayText(),
                                value = when {
                                    isSelected && castState.isCasting -> uiString(Res.string.player_playing_status)
                                    isSelected && castState.isConnecting -> uiString(Res.string.player_connecting_status)
                                    else -> device.description ?: device.location ?: "DLNA Renderer"
                                },
                                enabled = !castState.isConnecting,
                                onClick = { onCastDevice(device.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackOfflineDownloadBottomSheet(
    track: Track,
    download: OfflineDownload?,
    onIntent: (OfflineDownloadIntent) -> Unit,
    onDismiss: () -> Unit,
) {
    val shellColors = mainShellColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appDensity = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = shellColors.navContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        CompositionLocalProvider(LocalDensity provides appDensity) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp),
            ) {
                Text(
                    text = track.title,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                )
                TrackOfflineActionMenuItems(
                    track = track,
                    download = download,
                    onIntent = onIntent,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun PlaybackSpeedBottomSheet(
    speed: Float,
    onDismiss: () -> Unit,
    onSelect: (Float) -> Unit,
) {
    PlayerOptionBottomSheet(onDismiss) { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(
                text = uiString(Res.string.player_playback_speed),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            val colors = MaterialTheme.colorScheme
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                maxItemsInEachRow = 4,
            ) {
                PLAYBACK_SPEED_PRESETS.forEach { preset ->
                    val selected = speed == preset
                    Surface(
                        selected = selected,
                        onClick = { onSelect(preset) },
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) colors.primary else colors.onSurface.copy(alpha = 0.08f),
                        contentColor = if (selected) colors.onPrimary else colors.onSurface,
                    ) {
                        Box(Modifier.widthIn(min = 112.dp).heightIn(min = 64.dp).padding(12.dp), Alignment.Center) {
                            Text(
                                text = formatPlaybackSpeed(preset),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepTimerBottomSheet(
    sleepTimer: SleepTimerState,
    onDismiss: () -> Unit,
    onStartTimer: (Int) -> Unit,
    onCancelTimer: () -> Unit,
) {
    PlayerOptionBottomSheet(onDismiss) { modifier ->
        SleepTimerPickerContent(
            sleepTimer = sleepTimer,
            onStartTimer = onStartTimer,
            onCancelTimer = onCancelTimer,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerOptionBottomSheet(
    onDismiss: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val shellColors = mainShellColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val appDensity = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = shellColors.navContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp),
        dragHandle = {
            CompositionLocalProvider(LocalDensity provides appDensity) {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 8.dp)
                        .size(width = 50.dp, height = 5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(shellColors.cardBorder.copy(alpha = 0.75f)),
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalDensity provides appDensity) {
            content(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 22.dp),
            )
        }
    }
}

@Composable
private fun SleepTimerDialog(
    sleepTimer: SleepTimerState,
    onDismiss: () -> Unit,
    onStartTimer: (Int) -> Unit,
    onCancelTimer: () -> Unit,
) {
    val shellColors = mainShellColors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = shellColors.navContainer,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        title = { Text(uiString(Res.string.player_sleep_timer_title), fontWeight = FontWeight.Bold) },
        text = {
            SleepTimerPickerContent(
                sleepTimer = sleepTimer,
                onStartTimer = onStartTimer,
                onCancelTimer = onCancelTimer,
                showTitle = false,
                useCardContainer = false,
                modifier = Modifier.widthIn(min = 360.dp, max = 480.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(uiString(Res.string.common_done))
            }
        },
    )
}

@Composable
private fun SleepTimerPickerContent(
    sleepTimer: SleepTimerState,
    onStartTimer: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    useCardContainer: Boolean = true,
) {
    var customMinutesText by rememberSaveable { mutableStateOf("") }
    val customMinutes = parseSleepTimerCustomMinutes(customMinutesText)
    val shellColors = mainShellColors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (showTitle) {
            Text(
                text = uiString(Res.string.player_sleep_timer_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
        }
        if (useCardContainer) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = shellColors.cardContainer.copy(alpha = 0.96f)),
                border = BorderStroke(1.dp, shellColors.cardBorder.copy(alpha = 0.45f)),
            ) {
                SleepTimerPickerControls(
                    sleepTimer = sleepTimer,
                    customMinutesText = customMinutesText,
                    customMinutes = customMinutes,
                    onCustomMinutesTextChanged = { customMinutesText = it },
                    onStartTimer = onStartTimer,
                    onCancelTimer = onCancelTimer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                )
            }
        } else {
            SleepTimerPickerControls(
                sleepTimer = sleepTimer,
                customMinutesText = customMinutesText,
                customMinutes = customMinutes,
                onCustomMinutesTextChanged = { customMinutesText = it },
                onStartTimer = onStartTimer,
                onCancelTimer = onCancelTimer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun SleepTimerPickerControls(
    sleepTimer: SleepTimerState,
    customMinutesText: String,
    customMinutes: Int?,
    onCustomMinutesTextChanged: (String) -> Unit,
    onStartTimer: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (sleepTimer.isActive) {
                        uiString(Res.string.player_sleep_timer_scheduled, formatSleepTimerRemaining(sleepTimer.remainingMs))
                    } else {
                        uiString(Res.string.player_sleep_timer_stop_time)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (sleepTimer.isActive) {
                TextButton(onClick = onCancelTimer) {
                    Text(uiString(Res.string.player_sleep_timer_disable))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SLEEP_TIMER_PRESET_MINUTES.forEach { minutes ->
                SleepTimerPresetButton(
                    minutes = minutes,
                    selected = sleepTimer.durationMinutes == minutes && sleepTimer.isActive,
                    onClick = { onStartTimer(minutes) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = customMinutesText,
                onValueChange = { onCustomMinutesTextChanged(it.filter { char -> char.isDigit() }.take(3)) },
                modifier = Modifier.weight(1f),
                label = { Text(uiString(Res.string.player_sleep_timer_custom_minutes)) },
                singleLine = true,
            )
            Button(
                onClick = { customMinutes?.let(onStartTimer) },
                enabled = customMinutes != null,
            ) {
                Text(uiString(Res.string.common_start))
            }
        }
    }
}

@Composable
private fun SleepTimerPresetButton(
    minutes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.size(36.dp),
        shape = RoundedCornerShape(999.dp),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) Color(0xFFE5484D).copy(alpha = 0.12f) else Color.Transparent,
            contentColor = if (selected) Color(0xFFE5484D) else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) Color(0xFFE5484D) else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
        ),
    ) {
        Text(
            text = minutes.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CompactPlayerMoreSheetRow(
    icon: ImageVector,
    title: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
    clickable: Boolean = enabled,
    verticalPadding: Dp = 14.dp,
) {
    val shellColors = mainShellColors
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.46f)
    }
    val rowModifier = if (clickable) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(shellColors.cardContainer.copy(alpha = if (enabled) 0.82f else 0.38f))
            .then(rowModifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = if (enabled) MaterialTheme.colorScheme.primary else contentColor,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = contentColor,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                color = contentColor.copy(alpha = if (enabled) 0.70f else 0.86f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun compactPlayerMoreArtistLabel(
    snapshot: PlaybackSnapshot,
    track: Track,
): String {
    return snapshot.currentDisplayArtistName?.trim()?.takeIf { it.isNotBlank() }
        ?: track.artistName?.trim()?.takeIf { it.isNotBlank() }
        ?: uiString(Res.string.common_unknown_artist)
}

@Composable
private fun compactPlayerMoreAlbumLabel(
    snapshot: PlaybackSnapshot,
    track: Track,
): String {
    return snapshot.currentDisplayAlbumTitle?.trim()?.takeIf { it.isNotBlank() }
        ?: track.albumTitle?.trim()?.takeIf { it.isNotBlank() }
        ?: uiString(Res.string.source_local_track_label)
}

private fun compactPlayerMoreTrackTitle(
    snapshot: PlaybackSnapshot,
    track: Track,
): String {
    return snapshot.currentDisplayTitle.ifBlank { track.title }
}

internal fun formatCurrentNavidromePlaybackAudioQualityText(
    track: Track,
    audioQuality: NavidromeAudioQuality?,
): UiText? {
    if (parseSubsonicCompatibleSongLocator(track.mediaLocator) == null) return null
    return audioQuality?.let { navidromeAudioQualityLabelText(it) }
}

@Composable
internal fun formatCurrentNavidromePlaybackAudioQuality(
    track: Track,
    audioQuality: NavidromeAudioQuality?,
): String? = formatCurrentNavidromePlaybackAudioQualityText(track, audioQuality)?.displayText()

internal fun formatCurrentPlaybackAudioFormat(audioFormat: PlaybackAudioFormat?): String? {
    audioFormat ?: return null
    return listOfNotNull(
        audioFormat.samplingRateHz?.takeIf { it > 0 }?.let(::formatPlaybackSamplingRate),
        audioFormat.bitRateBps?.takeIf { it > 0 }?.let(::formatPlaybackBitRate),
        audioFormat.channelCount?.takeIf { it > 0 }?.let { "${it}ch" },
    ).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun formatAndroidCurrentPlaybackAudioQualityText(track: Track, audioFormat: PlaybackAudioFormat?, navidromeQuality: NavidromeAudioQuality?): UiText? {
    val fallback = navidromeQuality?.takeIf { parseSubsonicCompatibleSongLocator(track.mediaLocator) != null }?.let {
        if (it == NavidromeAudioQuality.Original) uiText(Res.string.common_original)
        else UiText.Raw("${it.maxBitRateKbps}kbps")
    }
    val parts = listOfNotNull(
        audioFormat?.samplingRateHz?.takeIf { it > 0 }?.let { UiText.Raw(formatPlaybackSamplingRate(it)) },
        audioFormat?.bitRateBps?.takeIf { it > 0 }?.let { UiText.Raw(formatPlaybackBitRate(it)) } ?: fallback,
        audioFormat?.channelCount?.takeIf { it > 0 }?.let { UiText.Raw("${it}ch") },
    )
    return parts.takeIf { it.isNotEmpty() }?.let { UiText.Joined(it) }
}
@Composable
internal fun formatAndroidCurrentPlaybackAudioQuality(track: Track, audioFormat: PlaybackAudioFormat?, navidromeQuality: NavidromeAudioQuality?): String? =
    formatAndroidCurrentPlaybackAudioQualityText(track, audioFormat, navidromeQuality)?.displayText()

internal fun compactPlayerOfflineDownloadStatusLabelText(download: OfflineDownload?): UiText {
    return when (download?.status) {
        OfflineDownloadStatus.Pending,
        OfflineDownloadStatus.Downloading -> uiText(Res.string.offline_downloading_status)
        OfflineDownloadStatus.Completed -> uiText(Res.string.offline_available_badge)
        OfflineDownloadStatus.Failed -> uiText(Res.string.offline_download_failed_status)
        null -> uiText(Res.string.offline_download_to_device)
    }
}

@Composable
internal fun compactPlayerOfflineDownloadStatusLabel(download: OfflineDownload?): String = compactPlayerOfflineDownloadStatusLabelText(download).displayText()

@Composable
private fun formatNavidromePlaybackBitRateFallback(quality: NavidromeAudioQuality): String {
    return quality.maxBitRateKbps?.let { "${it}kbps" } ?: uiString(Res.string.common_original)
}

private fun formatPlaybackSamplingRate(samplingRateHz: Int): String {
    if (samplingRateHz % 1_000 == 0) return "${samplingRateHz / 1_000}kHz"
    val rounded = (samplingRateHz / 100.0).roundToInt() / 10.0
    return "${rounded}kHz"
}

private fun formatPlaybackBitRate(bitRateBps: Int): String {
    return "${(bitRateBps / 1_000.0).roundToInt()}kbps"
}

internal fun parseSleepTimerCustomMinutes(input: String): Int? {
    return input.trim().toIntOrNull()?.let(::normalizeSleepTimerMinutes)
}

internal fun formatSleepTimerRemaining(remainingMs: Long): String {
    val totalSeconds = (remainingMs / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    val minuteText = minutes.toString().padStart(2, '0')
    val secondText = seconds.toString().padStart(2, '0')
    return if (hours > 0L) {
        "$hours:$minuteText:$secondText"
    } else {
        "$minuteText:$secondText"
    }
}

internal fun sleepTimerStatusTextText(sleepTimer: SleepTimerState): UiText {
    return if (sleepTimer.isActive) {
        uiText(Res.string.player_sleep_timer_remaining, formatSleepTimerRemaining(sleepTimer.remainingMs))
    } else {
        uiText(Res.string.player_feature_not_enabled)
    }
}

@Composable
internal fun sleepTimerStatusText(sleepTimer: SleepTimerState): String = sleepTimerStatusTextText(sleepTimer).displayText()

@Composable
private fun PlaybackProgress(
    snapshot: PlaybackSnapshot,
    onPlayerIntent: (PlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
    showTimeLabels: Boolean = true,
    floating: Boolean = false,
) {
    val duration = snapshot.durationMs.coerceAtLeast(1L)
    var dragPositionMs by remember(snapshot.currentTrack?.id, snapshot.durationMs) {
        mutableStateOf<Long?>(null)
    }
    val displayPositionMs = (dragPositionMs ?: snapshot.positionMs).coerceIn(0L, duration)
    val progressFraction = (displayPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val platform = currentPlatformDescriptor
    val showFlowerParticles = platform.capabilities.supportsPlaybackProgressFlowerParticles &&
        false
    val particles = remember { mutableStateListOf<ProgressFlowerParticle>() }
    var lastEmissionFraction by remember { mutableStateOf(progressFraction) }
    var lastEmissionNanos by remember { mutableStateOf(0L) }
    var animationFrameNanos by remember { mutableStateOf(0L) }
    LaunchedEffect(showFlowerParticles) {
        if (!showFlowerParticles) {
            particles.clear()
        }
    }
    LaunchedEffect(progressFraction, snapshot.isPlaying, duration, showFlowerParticles) {
        val currentFraction = progressFraction
        if (!showFlowerParticles) {
            lastEmissionFraction = currentFraction
            lastEmissionNanos = 0L
            return@LaunchedEffect
        }
        if (currentFraction < lastEmissionFraction) {
            lastEmissionFraction = currentFraction
            lastEmissionNanos = 0L
            return@LaunchedEffect
        }
        if (!snapshot.isPlaying || duration <= 1L || currentFraction <= 0f) {
            lastEmissionFraction = currentFraction
            return@LaunchedEffect
        }
        val now = withFrameNanos { it }
        val movedEnough = currentFraction - lastEmissionFraction >= 0.018f
        val throttled = lastEmissionNanos == 0L || now - lastEmissionNanos >= 240_000_000L
        if (movedEnough && throttled) {
            val seed = (now % Int.MAX_VALUE.toLong()).toInt().absoluteValue
            repeat(3) { index ->
                particles += buildProgressFlowerParticle(
                    progressFraction = currentFraction,
                    seed = seed + index * 97,
                    bornAtNanos = now,
                )
            }
            lastEmissionFraction = currentFraction
            lastEmissionNanos = now
        }
    }
    LaunchedEffect(particles.size) {
        if (particles.isEmpty()) return@LaunchedEffect
        while (particles.isNotEmpty()) {
            withFrameNanos { now ->
                animationFrameNanos = now
                particles.removeAll { particle -> now - particle.bornAtNanos >= FLOWER_PARTICLE_LIFETIME_NANOS }
            }
        }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (floating) 12.dp else 22.dp),
        ) {
            val thumbInsetPx = with(LocalDensity.current) { if (floating) 6.dp.toPx() else 8.dp.toPx() }
            val sliderAlignment = if (floating) Alignment.Center else Alignment.BottomCenter
            if (showFlowerParticles) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = if (floating) 0.dp else 4.dp),
                ) {
                    particles.forEach { particle ->
                        drawProgressFlowerParticle(
                            particle = particle,
                            nowNanos = animationFrameNanos,
                            thumbInsetPx = thumbInsetPx,
                        )
                    }
                }
            }
            RoundedSliderTrack(
                progressFraction = progressFraction,
                modifier = Modifier
                    .align(sliderAlignment)
                    .fillMaxWidth()
                    .height(8.dp),
                trackHeightPx = with(LocalDensity.current) { if (floating) 3.dp.toPx() else 4.dp.toPx() },
            )
            Slider(
                modifier = Modifier
                    .align(sliderAlignment)
                    .fillMaxWidth()
                    .height(8.dp)
                    .graphicsLayer(scaleY = if (floating) 0.36f else 0.44f),
                colors = transparentTrackSliderColors(),
                value = displayPositionMs.toFloat(),
                onValueChange = { dragPositionMs = it.toLong() },
                onValueChangeFinished = {
                    val targetPositionMs = resolvePlayerSeekPositionMs(dragPositionMs, snapshot)
                    dragPositionMs = null
                    if (targetPositionMs != null) {
                        onPlayerIntent(PlayerIntent.SeekTo(targetPositionMs))
                    }
                },
                enabled = snapshot.canSeek && snapshot.durationMs > 0L,
                valueRange = 0f..duration.toFloat(),
            )
        }
        if (showTimeLabels) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatDuration(displayPositionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
                Text(
                    text = formatDuration(snapshot.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun RoundedSliderTrack(
    progressFraction: Float,
    modifier: Modifier = Modifier,
    trackHeightPx: Float,
) {
    Canvas(modifier = modifier) {
        val trackWidth = size.width.coerceAtLeast(0f)
        if (trackWidth <= 0f || trackHeightPx <= 0f) return@Canvas
        val top = (size.height - trackHeightPx) / 2f
        val radius = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.24f),
            topLeft = Offset(0f, top),
            size = Size(trackWidth, trackHeightPx),
            cornerRadius = radius,
        )
        val activeWidth = (trackWidth * progressFraction.coerceIn(0f, 1f)).coerceIn(0f, trackWidth)
        if (activeWidth > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.96f),
                topLeft = Offset(0f, top),
                size = Size(activeWidth, trackHeightPx),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun PlaybackVolume(
    snapshot: PlaybackSnapshot,
    onPlayerIntent: (PlayerIntent) -> Unit,
    sliderWidthFraction: Float = 1f,
) {
    val volume = snapshot.volume.coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${(volume * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val sliderModifier =
                Modifier
                    .fillMaxWidth(sliderWidthFraction.coerceIn(0.2f, 1f))
                    .height(8.dp)
            RoundedSliderTrack(
                progressFraction = volume,
                modifier = sliderModifier,
                trackHeightPx = with(LocalDensity.current) { 4.dp.toPx() },
            )
            Slider(
                modifier = Modifier
                    .then(sliderModifier)
                    .graphicsLayer(scaleY = 0.44f),
                colors = transparentTrackSliderColors(),
                value = volume,
                onValueChange = { onPlayerIntent(PlayerIntent.SetVolume(it)) },
                valueRange = 0f..1f,
            )
        }
    }
}

@Composable
private fun playerSliderColors() = SliderDefaults.colors(
    thumbColor = Color.White.copy(alpha = 0.98f),
    activeTrackColor = Color.White.copy(alpha = 0.96f),
    inactiveTrackColor = Color.White.copy(alpha = 0.24f),
    activeTickColor = Color.White.copy(alpha = 0.96f),
    inactiveTickColor = Color.White.copy(alpha = 0.24f),
)

@Composable
private fun transparentTrackSliderColors() = SliderDefaults.colors(
    thumbColor = Color.White.copy(alpha = 0.98f),
    activeTrackColor = Color.Transparent,
    inactiveTrackColor = Color.Transparent,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

private data class ProgressFlowerParticle(
    val progressFraction: Float,
    val bornAtNanos: Long,
    val driftX: Float,
    val liftY: Float,
    val sway: Float,
    val bloomRadius: Float,
    val colorIndex: Int,
    val rotationOffset: Float,
)

private fun buildProgressFlowerParticle(
    progressFraction: Float,
    seed: Int,
    bornAtNanos: Long,
): ProgressFlowerParticle {
    val normalized = seed.absoluteValue
    return ProgressFlowerParticle(
        progressFraction = progressFraction,
        bornAtNanos = bornAtNanos,
        driftX = (((normalized % 24) - 12).toFloat()) * 2.1f,
        liftY = 22f + (normalized % 32).toFloat(),
        sway = 6f + (normalized % 9).toFloat(),
        bloomRadius = 3.6f + ((normalized % 4).toFloat() * 0.8f),
        colorIndex = normalized % FLOWER_PARTICLE_COLORS.size,
        rotationOffset = (normalized % 360).toFloat() * (PI.toFloat() / 180f),
    )
}

private fun DrawScope.drawProgressFlowerParticle(
    particle: ProgressFlowerParticle,
    nowNanos: Long,
    thumbInsetPx: Float,
) {
    if (nowNanos <= particle.bornAtNanos) return
    val age = ((nowNanos - particle.bornAtNanos).toFloat() / FLOWER_PARTICLE_LIFETIME_NANOS.toFloat()).coerceIn(0f, 1f)
    if (age >= 1f) return
    val easeOut = 1f - (1f - age) * (1f - age)
    val usableWidth = (size.width - thumbInsetPx * 2f).coerceAtLeast(0f)
    val baseX = thumbInsetPx + usableWidth * particle.progressFraction
    val baseY = size.height - 8.dp.toPx()
    val swayOffset = sin((age * 1.8f + particle.rotationOffset) * PI.toFloat()) * particle.sway
    val center = Offset(
        x = baseX + particle.driftX * easeOut + swayOffset,
        y = baseY - particle.liftY * easeOut,
    )
    val petalColor = FLOWER_PARTICLE_COLORS[particle.colorIndex].copy(alpha = (1f - age) * 0.92f)
    val petalOrbit = particle.bloomRadius * 1.55f
    val rotation = particle.rotationOffset + age * 2.4f
    repeat(5) { index ->
        val angle = rotation + index * ((2f * PI.toFloat()) / 5f)
        val petalCenter = Offset(
            x = center.x + cos(angle) * petalOrbit,
            y = center.y + sin(angle) * petalOrbit,
        )
        drawCircle(
            color = petalColor,
            radius = particle.bloomRadius,
            center = petalCenter,
        )
    }
    drawCircle(
        color = Color(0xFFFFF2A8).copy(alpha = (1f - age) * 0.98f),
        radius = particle.bloomRadius * 0.82f,
        center = center,
    )
}

private val FLOWER_PARTICLE_COLORS = listOf(
    Color(0xFFFF5D9E),
    Color(0xFFFFB341),
    Color(0xFF7DFF93),
    Color(0xFF68D5FF),
    Color(0xFFC792FF),
)

private const val FLOWER_PARTICLE_LIFETIME_NANOS = 900_000_000L
private const val PLAYER_UI_LOG_TAG = "PlayerUi"
private const val PLAYER_INFO_VINYL_ARTWORK_DIAMETER_FRACTION = 0.7f
private const val PLAYER_INFO_VINYL_INNER_GLOW_DIAMETER_FRACTION = 0.8f

@Composable
private fun QueueTrackRow(
    track: Track,
    index: Int,
    indexColumnWidth: Dp,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val shellColors = mainShellColors
    Column(modifier = Modifier.fillMaxWidth()) {
        TrackActionContainer(
            track = track,
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .padding(start = 0.dp, top = 12.dp, end = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (isCurrent) {
                ListIndexColumn(index = index, width = indexColumnWidth) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                ListIndexColumn(
                    index = index,
                    width = indexColumnWidth,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = buildString {
                        append(track.artistName ?: uiString(Res.string.common_unknown_artist))
                        if (isCurrent) {
                            append(if (isPlaying) uiString(Res.string.player_playing_track_badge) else uiString(Res.string.player_current_track_badge))
                        }
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = formatDuration(track.durationMs),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 42.dp)
                .height(1.dp)
                .background(shellColors.cardBorder),
        )
    }
}
