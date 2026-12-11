package top.iwesley.lyn.music.tv

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.platform.PreparedPlaybackBackgroundState
import top.iwesley.lyn.music.platform.drawPlaybackBackgroundDither
import top.iwesley.lyn.music.platform.drawPreparedPlaybackBackgroundWithFallback
import top.iwesley.lyn.music.platform.rememberPreparedPlaybackBackgroundForResolvedTarget
import top.iwesley.lyn.music.platform.supportsSinglePassPlaybackBackgroundShader

@Composable
internal fun TvPlaybackArtworkBackground(
    artworkModel: String?,
    artworkTargetVersion: String? = null,
    artworkCacheVersion: Long = 0L,
    artworkTargetPending: Boolean = false,
    cacheRemote: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val preparedBackground = rememberPreparedPlaybackBackgroundForResolvedTarget(
        target = artworkModel,
        targetVersion = artworkTargetVersion,
        cacheVersion = artworkCacheVersion,
        targetPending = artworkTargetPending,
        cacheRemote = cacheRemote,
        enabled = true,
    )
    var displayedBackground by remember {
        mutableStateOf(
            resolveTvDisplayedPlaybackBackground(
                previous = TvDisplayedPlaybackBackground.Initial,
                incoming = preparedBackground,
            ),
        )
    }
    LaunchedEffect(preparedBackground) {
        displayedBackground = resolveTvDisplayedPlaybackBackground(
            previous = displayedBackground,
            incoming = preparedBackground,
        )
    }
    val activeSpec = displayedBackground.spec
    val baseColor by animateColorAsState(
        targetValue = Color(activeSpec.baseColorArgb),
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-base",
    )
    val fallbackPrimaryColor by animateColorAsState(
        targetValue = Color(activeSpec.fallbackPrimaryArgb),
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-fallback-primary",
    )
    val fallbackSecondaryColor by animateColorAsState(
        targetValue = Color(activeSpec.fallbackSecondaryArgb),
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-fallback-secondary",
    )
    val uniformScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.uniformScrimAlpha,
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-scrim-uniform",
    )
    val topScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.topScrimAlpha,
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-scrim-top",
    )
    val middleScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.middleScrimAlpha,
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-scrim-middle",
    )
    val bottomScrimAlpha by animateFloatAsState(
        targetValue = activeSpec.bottomScrimAlpha,
        animationSpec = tween(durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS, easing = FastOutSlowInEasing),
        label = "tv-playback-background-scrim-bottom",
    )

    Box(modifier = modifier.background(baseColor)) {
        Crossfade(
            targetState = displayedBackground.artworkFrame,
            animationSpec = tween(
                durationMillis = TV_PLAYBACK_BACKGROUND_TRANSITION_MS,
                easing = FastOutSlowInEasing,
            ),
            label = "tv-playback-background-artwork",
            modifier = Modifier.fillMaxSize(),
        ) { frame ->
            if (frame != null && supportsSinglePassPlaybackBackgroundShader(frame.nativeHandle)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawPreparedPlaybackBackgroundWithFallback(
                        blurredBitmap = frame.blurredBitmap,
                        nativeHandle = frame.nativeHandle,
                        baseColor = baseColor,
                        coverAlpha = frame.coverAlpha,
                        artworkScale = TV_PLAYBACK_BACKGROUND_ARTWORK_SCALE,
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
                                    scaleX = TV_PLAYBACK_BACKGROUND_ARTWORK_SCALE,
                                    scaleY = TV_PLAYBACK_BACKGROUND_ARTWORK_SCALE,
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
    }
}

internal data class TvPlaybackBackgroundArtworkFrame(
    val identity: Any,
    val blurredBitmap: ImageBitmap,
    val coverAlpha: Float,
    val nativeHandle: Any? = null,
)

internal data class TvDisplayedPlaybackBackground(
    val artworkFrame: TvPlaybackBackgroundArtworkFrame?,
    val spec: PlayerArtworkBackgroundSpec,
) {
    companion object {
        val Initial = TvDisplayedPlaybackBackground(
            artworkFrame = null,
            spec = applyTvPlaybackScrimFloor(DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC),
        )
    }
}

internal fun applyTvPlaybackScrimFloor(
    spec: PlayerArtworkBackgroundSpec,
): PlayerArtworkBackgroundSpec {
    val uniform = maxOf(spec.uniformScrimAlpha, TV_MIN_UNIFORM_SCRIM_ALPHA)
    val top = maxOf(spec.topScrimAlpha, TV_MIN_TOP_SCRIM_ALPHA)
    val middle = maxOf(spec.middleScrimAlpha, TV_MIN_MIDDLE_SCRIM_ALPHA, top)
    val bottom = maxOf(spec.bottomScrimAlpha, TV_MIN_BOTTOM_SCRIM_ALPHA, middle)
    return spec.copy(
        uniformScrimAlpha = uniform,
        topScrimAlpha = top,
        middleScrimAlpha = middle,
        bottomScrimAlpha = bottom,
    )
}

internal fun resolveTvDisplayedPlaybackBackground(
    previous: TvDisplayedPlaybackBackground,
    incoming: PreparedPlaybackBackgroundState,
): TvDisplayedPlaybackBackground {
    return when (incoming) {
        PreparedPlaybackBackgroundState.Loading -> previous
        is PreparedPlaybackBackgroundState.Ready -> {
            val tunedSpec = applyTvPlaybackScrimFloor(incoming.spec)
            TvDisplayedPlaybackBackground(
                artworkFrame = TvPlaybackBackgroundArtworkFrame(
                    identity = incoming.key,
                    blurredBitmap = incoming.blurredBitmap,
                    coverAlpha = tunedSpec.coverAlpha,
                    nativeHandle = incoming.nativeHandle,
                ),
                spec = tunedSpec,
            )
        }
        is PreparedPlaybackBackgroundState.Fallback -> {
            val tunedSpec = applyTvPlaybackScrimFloor(incoming.spec)
            TvDisplayedPlaybackBackground(
                artworkFrame = incoming.blurredBitmap?.let { bitmap ->
                    TvPlaybackBackgroundArtworkFrame(
                        identity = TV_FALLBACK_BACKGROUND_FRAME_ID,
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

private const val TV_PLAYBACK_BACKGROUND_TRANSITION_MS = 380
private const val TV_PLAYBACK_BACKGROUND_ARTWORK_SCALE = 1.04f
private const val TV_FALLBACK_BACKGROUND_FRAME_ID = "tv-playback-background-fallback"
private const val TV_MIN_UNIFORM_SCRIM_ALPHA = 0.24f
private const val TV_MIN_TOP_SCRIM_ALPHA = 0.14f
private const val TV_MIN_MIDDLE_SCRIM_ALPHA = 0.22f
private const val TV_MIN_BOTTOM_SCRIM_ALPHA = 0.56f
