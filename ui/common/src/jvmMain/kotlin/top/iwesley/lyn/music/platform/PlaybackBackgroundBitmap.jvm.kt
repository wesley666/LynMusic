package top.iwesley.lyn.music.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import top.iwesley.lyn.music.core.model.DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION
import top.iwesley.lyn.music.core.model.DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.blurArgbPixelsClampToEdge
import top.iwesley.lyn.music.core.model.deriveLyricsShareArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.derivePlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.resolveArtworkBlurRadius
import top.iwesley.lyn.music.rememberLynArtworkModel

internal actual val platformPlaybackBackgroundCacheMaxBytes: Long = 12L * 1024L * 1024L

internal class JvmFloatBlurredBackground(
    val f16Image: Image,
    val width: Int,
    val height: Int,
)

@Composable
actual fun rememberPreparedPlaybackBackground(
    locator: String?,
    artworkCacheKey: String?,
    cacheRemote: Boolean,
    enabled: Boolean,
): PreparedPlaybackBackgroundState {
    if (!enabled) {
        return PreparedPlaybackBackgroundState.Fallback(
            blurredBitmap = null,
            spec = DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC,
            lyricsShareSpec = DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC,
        )
    }
    val hasLocator = !locator.isNullOrBlank()
    val model = if (hasLocator) {
        rememberLynArtworkModel(
            artworkLocator = locator,
            artworkCacheKey = artworkCacheKey,
            cacheRemote = cacheRemote,
            maxDecodeSizePx = JVM_PLAYBACK_BACKGROUND_BLUR_SIZE_PX,
        )
    } else {
        null
    }
    return rememberPreparedPlaybackBackgroundForResolvedTarget(
        target = model?.target,
        targetVersion = model?.targetVersion,
        cacheVersion = model?.cacheVersion ?: 0L,
        targetPending = hasLocator && model?.targetPending == true,
        cacheRemote = cacheRemote,
        enabled = true,
    )
}

@Composable
actual fun rememberPreparedPlaybackBackgroundForResolvedTarget(
    target: String?,
    targetVersion: String?,
    cacheVersion: Long,
    targetPending: Boolean,
    cacheRemote: Boolean,
    enabled: Boolean,
): PreparedPlaybackBackgroundState {
    if (!enabled) {
        return PreparedPlaybackBackgroundState.Fallback(
            blurredBitmap = null,
            spec = DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC,
            lyricsShareSpec = DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC,
        )
    }
    val normalizedTarget = target?.trim()?.takeIf { it.isNotEmpty() }
    val cacheKey = normalizedTarget?.let { resolved ->
        PlaybackBackgroundCacheKey(
            target = resolved,
            targetVersion = targetVersion,
            cacheVersion = cacheVersion,
        )
    }
    val initialState: PreparedPlaybackBackgroundState = when {
        targetPending -> PreparedPlaybackBackgroundState.Loading
        cacheKey == null -> SharedPlaybackBackgroundCaches.peekDefaultFallback() ?: PreparedPlaybackBackgroundState.Loading
        else -> SharedPlaybackBackgroundCaches.tracks.peek(cacheKey)?.let { cached ->
            PreparedPlaybackBackgroundState.Ready(
                key = cacheKey,
                blurredBitmap = cached.blurredBitmap,
                spec = cached.spec,
                nativeHandle = cached.nativeHandle,
                lyricsShareSpec = cached.lyricsShareSpec,
            )
        } ?: PreparedPlaybackBackgroundState.Loading
    }

    val state by produceState<PreparedPlaybackBackgroundState>(
        initialValue = initialState,
        targetPending,
        cacheKey,
        cacheRemote,
    ) {
        if (targetPending) {
            value = PreparedPlaybackBackgroundState.Loading
            return@produceState
        }
        if (cacheKey == null) {
            value = resolveJvmDefaultPlaybackBackground()
            return@produceState
        }
        SharedPlaybackBackgroundCaches.tracks.get(cacheKey)?.let { cached ->
            value = PreparedPlaybackBackgroundState.Ready(
                key = cacheKey,
                blurredBitmap = cached.blurredBitmap,
                spec = cached.spec,
                nativeHandle = cached.nativeHandle,
                lyricsShareSpec = cached.lyricsShareSpec,
            )
            return@produceState
        }
        value = PreparedPlaybackBackgroundState.Loading
        val prepared = prepareJvmTrackPlaybackBackground(
            target = cacheKey.target,
            cacheRemote = cacheRemote,
        )
        if (prepared != null) {
            SharedPlaybackBackgroundCaches.tracks.put(cacheKey, prepared)
            value = PreparedPlaybackBackgroundState.Ready(
                key = cacheKey,
                blurredBitmap = prepared.blurredBitmap,
                spec = prepared.spec,
                nativeHandle = prepared.nativeHandle,
                lyricsShareSpec = prepared.lyricsShareSpec,
            )
        } else {
            value = resolveJvmDefaultPlaybackBackground()
        }
    }
    return state
}

private suspend fun resolveJvmDefaultPlaybackBackground(): PreparedPlaybackBackgroundState.Fallback {
    return SharedPlaybackBackgroundCaches.getOrPrepareDefaultFallback {
        val bytes = loadBundledDefaultCoverBytes()
        val entry = bytes?.let { payload ->
            withContext(Dispatchers.Default) {
                prepareJvmBackgroundEntryFromBytes(payload)
            }
        }
        PreparedPlaybackBackgroundState.Fallback(
            blurredBitmap = entry?.blurredBitmap,
            spec = entry?.spec ?: DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC,
            nativeHandle = entry?.nativeHandle,
            lyricsShareSpec = entry?.lyricsShareSpec ?: DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC,
        )
    }
}

private suspend fun prepareJvmTrackPlaybackBackground(
    target: String,
    cacheRemote: Boolean,
): PreparedPlaybackBackgroundEntry? {
    val bytes = loadJvmArtworkBytesOrNull(
        locator = target,
        cacheRemote = cacheRemote,
    ) ?: return null
    return withContext(Dispatchers.Default) {
        prepareJvmBackgroundEntryFromBytes(bytes)
    }
}

internal fun prepareJvmBackgroundEntryFromBytes(
    bytes: ByteArray,
    maxSizePx: Int = JVM_PLAYBACK_BACKGROUND_BLUR_SIZE_PX,
): PreparedPlaybackBackgroundEntry? {
    val verifiedImage = decodeVerifiedJvmArtworkImageOrNull(bytes) ?: return null
    return verifiedImage.use { sourceImage ->
        runCatching { prepareJvmNativeSkiaF16GaussianEntry(sourceImage, maxSizePx) }.getOrNull()
            ?: runCatching { prepareJvmCpuFallbackEntry(sourceImage, maxSizePx) }.getOrNull()
    }
}

private fun decodeVerifiedJvmArtworkImageOrNull(bytes: ByteArray): Image? {
    return runCatching {
        Data.makeFromBytes(bytes).use { data ->
            Codec.makeFromData(data).use { codec ->
                val width = codec.width
                val height = codec.height
                if (width <= 0 || height <= 0) return null
                Bitmap().use { bitmap ->
                    if (!bitmap.allocN32Pixels(width, height)) return null
                    // Codec.readPixels rejects incomplete/corrupt pixel streams (e.g. corrupt IDAT).
                    codec.readPixels(bitmap)
                    bitmap.setImmutable()
                    val origin = codec.encodedOrigin
                    if (origin == EncodedOrigin.TOP_LEFT || origin == EncodedOrigin.UNUSED) {
                        Image.makeFromBitmap(bitmap)
                    } else {
                        Image.makeFromBitmap(bitmap).use { rawImage ->
                            orientSkiaImageByEncodedOrigin(rawImage, origin)
                        }
                    }
                }
            }
        }
    }.getOrNull()
}

internal fun orientSkiaImageByEncodedOrigin(
    image: Image,
    origin: EncodedOrigin,
): Image {
    val w = image.width
    val h = image.height
    val swapsDimensions = when (origin) {
        EncodedOrigin.LEFT_TOP,
        EncodedOrigin.RIGHT_TOP,
        EncodedOrigin.RIGHT_BOTTOM,
        EncodedOrigin.LEFT_BOTTOM,
        -> true

        else -> false
    }
    val dstW = if (swapsDimensions) h else w
    val dstH = if (swapsDimensions) w else h
    return Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
        val canvas = surface.canvas
        when (origin) {
            EncodedOrigin.TOP_RIGHT -> {
                canvas.translate(w.toFloat(), 0f)
                canvas.scale(-1f, 1f)
            }

            EncodedOrigin.BOTTOM_RIGHT -> {
                canvas.translate(w.toFloat(), h.toFloat())
                canvas.scale(-1f, -1f)
            }

            EncodedOrigin.BOTTOM_LEFT -> {
                canvas.translate(0f, h.toFloat())
                canvas.scale(1f, -1f)
            }

            EncodedOrigin.LEFT_TOP -> {
                canvas.rotate(90f)
                canvas.scale(1f, -1f)
            }

            EncodedOrigin.RIGHT_TOP -> {
                canvas.translate(h.toFloat(), 0f)
                canvas.rotate(90f)
            }

            EncodedOrigin.RIGHT_BOTTOM -> {
                canvas.translate(h.toFloat(), w.toFloat())
                canvas.rotate(-90f)
                canvas.scale(1f, -1f)
            }

            EncodedOrigin.LEFT_BOTTOM -> {
                canvas.translate(0f, w.toFloat())
                canvas.rotate(-90f)
            }

            EncodedOrigin.TOP_LEFT,
            EncodedOrigin.UNUSED,
            -> Unit
        }
        canvas.drawImage(image, 0f, 0f)
        surface.makeImageSnapshot()
    }
}

private fun prepareJvmNativeSkiaF16GaussianEntry(
    sourceImage: Image,
    maxSizePx: Int,
): PreparedPlaybackBackgroundEntry? {
    val maxSize = maxSizePx.coerceAtLeast(1)
    val srcWidth = sourceImage.width
    val srcHeight = sourceImage.height
    if (srcWidth <= 0 || srcHeight <= 0) return null
    val longest = maxOf(srcWidth, srcHeight)
    val scale = if (longest <= maxSize) 1f else maxSize.toFloat() / longest.toFloat()
    val targetWidth = (srcWidth * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (srcHeight * scale).roundToInt().coerceAtLeast(1)

    return Bitmap().use { scaledBitmap ->
        if (!scaledBitmap.allocN32Pixels(targetWidth, targetHeight)) return null
        Canvas(scaledBitmap).use { canvas ->
            canvas.drawImageRect(
                image = sourceImage,
                src = Rect.makeWH(srcWidth.toFloat(), srcHeight.toFloat()),
                dst = Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
                samplingMode = SamplingMode.MITCHELL,
                paint = null,
                strict = true,
            )
        }
        Image.makeFromBitmap(scaledBitmap).use { scaledImage ->
            val sourcePixels = extractArgbPixelsFromSkiaImage(scaledImage, targetWidth, targetHeight)
            val sigma = (maxOf(targetWidth, targetHeight) * DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION)
                .coerceIn(4f, 32f)
            val f16Info = ImageInfo(targetWidth, targetHeight, ColorType.RGBA_F16, ColorAlphaType.PREMUL)
            val f16Image = Surface.makeRaster(f16Info).use { f16Surface ->
                ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blurFilter ->
                    Paint().use { paint ->
                        paint.imageFilter = blurFilter
                        f16Surface.canvas.drawImage(scaledImage, 0f, 0f, paint)
                    }
                }
                f16Surface.makeImageSnapshot()
            }
            val blurredComposeBitmap = f16Image.toComposeImageBitmap()
            val blurredPixels = extractArgbPixelsFromComposeBitmap(
                blurredComposeBitmap,
                targetWidth,
                targetHeight,
            )
            val spec = derivePlayerArtworkBackgroundSpec(
                sourcePixels = sourcePixels,
                sourceWidth = targetWidth,
                sourceHeight = targetHeight,
                blurredPixels = blurredPixels,
                blurredWidth = targetWidth,
                blurredHeight = targetHeight,
            )
            val lyricsShareSpec = deriveLyricsShareArtworkBackgroundSpec(
                sourcePixels = sourcePixels,
                sourceWidth = targetWidth,
                sourceHeight = targetHeight,
                blurredPixels = blurredPixels,
                blurredWidth = targetWidth,
                blurredHeight = targetHeight,
            )
            PreparedPlaybackBackgroundEntry(
                blurredBitmap = blurredComposeBitmap,
                spec = spec,
                // Account for both the RGBA_F16 Skia Image (8 B/px) and the 32-bit Compose ImageBitmap copy (4 B/px).
                sizeBytes = targetWidth.toLong() * targetHeight.toLong() * 12L,
                nativeHandle = JvmFloatBlurredBackground(
                    f16Image = f16Image,
                    width = targetWidth,
                    height = targetHeight,
                ),
                lyricsShareSpec = lyricsShareSpec,
            )
        }
    }
}

private fun prepareJvmCpuFallbackEntry(
    sourceImage: Image,
    maxSizePx: Int,
): PreparedPlaybackBackgroundEntry? {
    val (width, height, sourcePixels) = decodeJvmScaledArgbPixels(sourceImage, maxSizePx) ?: return null
    val radius = resolveArtworkBlurRadius(width, height)
    val blurredPixels = blurArgbPixelsClampToEdge(sourcePixels, width, height, radius)
    val spec = derivePlayerArtworkBackgroundSpec(
        sourcePixels = sourcePixels,
        sourceWidth = width,
        sourceHeight = height,
        blurredPixels = blurredPixels,
        blurredWidth = width,
        blurredHeight = height,
    )
    val lyricsShareSpec = deriveLyricsShareArtworkBackgroundSpec(
        sourcePixels = sourcePixels,
        sourceWidth = width,
        sourceHeight = height,
        blurredPixels = blurredPixels,
        blurredWidth = width,
        blurredHeight = height,
    )
    val blurredBitmap = argbPixelsToComposeImageBitmap(blurredPixels, width, height) ?: return null
    return PreparedPlaybackBackgroundEntry(
        blurredBitmap = blurredBitmap,
        spec = spec,
        sizeBytes = width.toLong() * height.toLong() * 4L,
        lyricsShareSpec = lyricsShareSpec,
    )
}

private fun decodeJvmScaledArgbPixels(
    sourceImage: Image,
    maxSizePx: Int,
): Triple<Int, Int, IntArray>? {
    val maxSize = maxSizePx.coerceAtLeast(1)
    val srcWidth = sourceImage.width
    val srcHeight = sourceImage.height
    if (srcWidth <= 0 || srcHeight <= 0) return null
    val longest = maxOf(srcWidth, srcHeight)
    val scale = if (longest <= maxSize) 1f else maxSize.toFloat() / longest.toFloat()
    val targetWidth = (srcWidth * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (srcHeight * scale).roundToInt().coerceAtLeast(1)
    return Bitmap().use { scaledBitmap ->
        if (!scaledBitmap.allocN32Pixels(targetWidth, targetHeight)) return null
        Canvas(scaledBitmap).use { canvas ->
            canvas.drawImageRect(
                sourceImage,
                Rect.makeWH(srcWidth.toFloat(), srcHeight.toFloat()),
                Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
            )
        }
        val pixels = Image.makeFromBitmap(scaledBitmap).use {
            extractArgbPixelsFromSkiaImage(it, targetWidth, targetHeight)
        }
        Triple(targetWidth, targetHeight, pixels)
    }
}

private fun extractArgbPixelsFromSkiaImage(
    image: Image,
    width: Int,
    height: Int,
): IntArray {
    return extractArgbPixelsFromComposeBitmap(image.toComposeImageBitmap(), width, height)
}

private fun extractArgbPixelsFromComposeBitmap(
    bitmap: ImageBitmap,
    width: Int,
    height: Int,
): IntArray {
    val pixelMap = bitmap.toPixelMap()
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            val color = pixelMap[x, y]
            val a = (color.alpha * 255f).roundToInt().coerceIn(0, 255)
            val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
            val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
            val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
            pixels[rowOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return pixels
}

private fun argbPixelsToComposeImageBitmap(
    pixels: IntArray,
    width: Int,
    height: Int,
): ImageBitmap? {
    val rgbaBytes = ByteArray(width * height * 4)
    var byteIndex = 0
    for (i in 0 until width * height) {
        val argb = pixels[i]
        rgbaBytes[byteIndex] = ((argb ushr 16) and 0xFF).toByte()
        rgbaBytes[byteIndex + 1] = ((argb ushr 8) and 0xFF).toByte()
        rgbaBytes[byteIndex + 2] = (argb and 0xFF).toByte()
        rgbaBytes[byteIndex + 3] = ((argb ushr 24) and 0xFF).toByte()
        byteIndex += 4
    }
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
    return Image.makeRaster(info, rgbaBytes, width * 4).use { it.toComposeImageBitmap() }
}

private const val JVM_PLAYBACK_BACKGROUND_BLUR_SIZE_PX: Int = 384
