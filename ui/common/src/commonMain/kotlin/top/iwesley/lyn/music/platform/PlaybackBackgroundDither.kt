package top.iwesley.lyn.music.platform

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Returns true when this platform supports single-pass float-precision background
 * compositing with pre-quantization 1:1 physical-pixel TPDF dithering (Desktop SkSL
 * or Android 13+ AGSL).
 */
expect fun supportsSinglePassPlaybackBackgroundShader(nativeHandle: Any?): Boolean

/**
 * Composites [blurredBitmap] (using its 16-bit float [nativeHandle] when available),
 * [baseColor], [coverAlpha], [artworkScale], uniform scrim, smooth 5-stop vertical
 * scrim, and pre-quantization 1:1 physical-pixel Triangular-PDF dithering in a single
 * GPU float pass with zero intermediate 8-bit quantization.
 *
 * Returns true if drawn via single-pass shader; returns false when the caller should
 * fall back to standard multi-layer Compose rendering.
 */
expect fun DrawScope.drawPreparedPlaybackBackgroundSinglePass(
    blurredBitmap: ImageBitmap,
    nativeHandle: Any?,
    baseColor: Color,
    coverAlpha: Float,
    artworkScale: Float,
    uniformScrimAlpha: Float,
    topScrimAlpha: Float,
    middleScrimAlpha: Float,
    bottomScrimAlpha: Float,
): Boolean

/**
 * Attempts single-pass float-precision GPU rendering and transparently falls back to
 * multi-pass Compose image + scrim + dither drawing within the same [DrawScope] if
 * the shader pass returns false at draw time, guaranteeing the background never drops
 * to a blank solid color.
 */
fun DrawScope.drawPreparedPlaybackBackgroundWithFallback(
    blurredBitmap: ImageBitmap,
    nativeHandle: Any?,
    baseColor: Color,
    coverAlpha: Float,
    artworkScale: Float,
    uniformScrimAlpha: Float,
    topScrimAlpha: Float,
    middleScrimAlpha: Float,
    bottomScrimAlpha: Float,
) {
    val drawn = drawPreparedPlaybackBackgroundSinglePass(
        blurredBitmap = blurredBitmap,
        nativeHandle = nativeHandle,
        baseColor = baseColor,
        coverAlpha = coverAlpha,
        artworkScale = artworkScale,
        uniformScrimAlpha = uniformScrimAlpha,
        topScrimAlpha = topScrimAlpha,
        middleScrimAlpha = middleScrimAlpha,
        bottomScrimAlpha = bottomScrimAlpha,
    )
    if (drawn) return

    drawRect(color = baseColor)
    val imgW = blurredBitmap.width.toFloat()
    val imgH = blurredBitmap.height.toFloat()
    if (imgW > 0f && imgH > 0f && size.width > 0f && size.height > 0f) {
        val totalScale = max(size.width / imgW, size.height / imgH) * artworkScale
        val scaledW = (imgW * totalScale).roundToInt().coerceAtLeast(1)
        val scaledH = (imgH * totalScale).roundToInt().coerceAtLeast(1)
        val tx = ((size.width - scaledW) * 0.5f).roundToInt()
        val ty = ((size.height - scaledH) * 0.5f).roundToInt()
        clipRect {
            drawImage(
                image = blurredBitmap,
                dstOffset = IntOffset(tx, ty),
                dstSize = IntSize(scaledW, scaledH),
                alpha = coverAlpha,
                filterQuality = FilterQuality.High,
            )
        }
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

/**
 * Draws a 1:1 physical-pixel screen-space micro-dither pass over fallback multi-layer
 * player backgrounds (initial fallback gradient or Android 6-12 legacy path).
 */
expect fun DrawScope.drawPlaybackBackgroundDither()
