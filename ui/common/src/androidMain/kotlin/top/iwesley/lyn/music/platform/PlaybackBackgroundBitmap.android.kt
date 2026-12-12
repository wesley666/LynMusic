package top.iwesley.lyn.music.platform

import android.content.Context
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import android.util.Half
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.iwesley.lyn.music.ArtworkDecodeSize
import top.iwesley.lyn.music.core.model.DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC
import top.iwesley.lyn.music.core.model.blurArgbPixelsClampToEdgeFloat
import top.iwesley.lyn.music.core.model.deriveLyricsShareArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.derivePlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.premultipliedFloatRgbaToStraightArgb
import top.iwesley.lyn.music.core.model.resolveArtworkBlurRadius
import top.iwesley.lyn.music.rememberLynArtworkModel

internal actual val platformPlaybackBackgroundCacheMaxBytes: Long = 3L * 1024L * 1024L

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
            maxDecodeSizePx = ArtworkDecodeSize.BackgroundBlur,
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
    val context = LocalContext.current.applicationContext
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
            value = resolveAndroidDefaultPlaybackBackground()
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
        val prepared = prepareAndroidTrackPlaybackBackground(
            context = context,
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
            value = resolveAndroidDefaultPlaybackBackground()
        }
    }
    return state
}

private suspend fun resolveAndroidDefaultPlaybackBackground(): PreparedPlaybackBackgroundState.Fallback {
    return SharedPlaybackBackgroundCaches.getOrPrepareDefaultFallback {
        val bytes = loadBundledDefaultCoverBytes()
        val entry = bytes?.let { payload ->
            withContext(Dispatchers.Default) {
                val decoded = decodeAndroidArtworkBytes(payload, ArtworkDecodeSize.BackgroundBlur)
                    ?: return@withContext null
                prepareAndroidBackgroundEntryFromBitmap(decoded)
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

private suspend fun prepareAndroidTrackPlaybackBackground(
    context: Context,
    target: String,
    cacheRemote: Boolean,
): PreparedPlaybackBackgroundEntry? {
    val decoded = loadAndroidArtworkRawBitmapOrNull(
        context = context,
        locator = target,
        cacheRemote = cacheRemote,
        maxDecodeSizePx = ArtworkDecodeSize.BackgroundBlur,
    ) ?: return null
    return withContext(Dispatchers.Default) {
        prepareAndroidBackgroundEntryFromBitmap(decoded)
    }
}

private fun prepareAndroidBackgroundEntryFromBitmap(
    sourceBitmap: Bitmap,
): PreparedPlaybackBackgroundEntry? {
    val argbBitmap = if (sourceBitmap.config == Bitmap.Config.ARGB_8888) {
        sourceBitmap
    } else {
        sourceBitmap.copy(Bitmap.Config.ARGB_8888, false).also {
            sourceBitmap.recycle()
        }
    } ?: return null
    return try {
        val width = argbBitmap.width
        val height = argbBitmap.height
        if (width <= 0 || height <= 0) return null
        val pixelCount = width * height
        val sourcePixels = IntArray(pixelCount)
        argbBitmap.getPixels(sourcePixels, 0, width, 0, 0, width, height)
        val radius = resolveArtworkBlurRadius(width, height)
        val blurredFloatRgba = blurArgbPixelsClampToEdgeFloat(sourcePixels, width, height, radius)
        val blurredArgbPixels = premultipliedFloatRgbaToStraightArgb(blurredFloatRgba, pixelCount)

        val spec = derivePlayerArtworkBackgroundSpec(
            sourcePixels = sourcePixels,
            sourceWidth = width,
            sourceHeight = height,
            blurredPixels = blurredArgbPixels,
            blurredWidth = width,
            blurredHeight = height,
        )
        val lyricsShareSpec = deriveLyricsShareArtworkBackgroundSpec(
            sourcePixels = sourcePixels,
            sourceWidth = width,
            sourceHeight = height,
            blurredPixels = blurredArgbPixels,
            blurredWidth = width,
            blurredHeight = height,
        )

        val f16Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createAndroidRgbaF16BitmapOrNull(blurredFloatRgba, width, height)
        } else {
            null
        }
        val finalBitmap = f16Bitmap ?: Bitmap.createBitmap(
            blurredArgbPixels,
            width,
            height,
            Bitmap.Config.ARGB_8888,
        )
        val bytesPerPixel = if (f16Bitmap != null) 8L else 4L
        PreparedPlaybackBackgroundEntry(
            blurredBitmap = finalBitmap.asImageBitmap(),
            spec = spec,
            sizeBytes = width.toLong() * height.toLong() * bytesPerPixel,
            lyricsShareSpec = lyricsShareSpec,
        )
    } finally {
        argbBitmap.recycle()
    }
}

@RequiresApi(Build.VERSION_CODES.O)
@SuppressLint("HalfFloat")
private fun createAndroidRgbaF16BitmapOrNull(
    rgbaFloats: FloatArray,
    width: Int,
    height: Int,
): Bitmap? {
    return runCatching {
        val pixelCount = width * height
        val buffer = ByteBuffer.allocateDirect(pixelCount * 8).order(ByteOrder.nativeOrder())
        var fIdx = 0
        for (i in 0 until pixelCount) {
            // blurredFloatRgba is already premultiplied ([rPre, gPre, bPre, a]) from blurArgbPixelsClampToEdgeFloat.
            val a = rgbaFloats[fIdx + 3].coerceIn(0f, 1f)
            val r = rgbaFloats[fIdx].coerceIn(0f, a)
            val g = rgbaFloats[fIdx + 1].coerceIn(0f, a)
            val b = rgbaFloats[fIdx + 2].coerceIn(0f, a)
            buffer.putShort(Half.toHalf(r))
            buffer.putShort(Half.toHalf(g))
            buffer.putShort(Half.toHalf(b))
            buffer.putShort(Half.toHalf(a))
            fIdx += 4
        }
        buffer.rewind()
        val bitmap = Bitmap.createBitmap(
            width,
            height,
            Bitmap.Config.RGBA_F16,
            true,
            ColorSpace.get(ColorSpace.Named.SRGB),
        )
        bitmap.copyPixelsFromBuffer(buffer)
        bitmap
    }.getOrNull()
}
