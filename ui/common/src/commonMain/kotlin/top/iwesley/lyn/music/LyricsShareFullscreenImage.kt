package top.iwesley.lyn.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.compose.rememberAsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Size

@Composable
fun rememberLyricsShareFullscreenPainter(bytes: ByteArray, maxDecodeSizePx: Int): Painter? {
    val context = LocalPlatformContext.current
    var previous by remember(context) { mutableStateOf<Painter?>(null) }
    val painter = key(bytes, maxDecodeSizePx) {
        val prefix = remember { bytes.artworkBytesCacheKeyPrefix() }
        val cache = remember(context) { SingletonImageLoader.get(context).memoryCache }
        val fullscreen = remember(context) {
            cache?.get(MemoryCache.Key("$prefix:$maxDecodeSizePx"))?.image?.asPainter(context)
        }
        if (fullscreen != null) {
            fullscreen
        } else {
            val preview = remember(context) {
                cache?.get(MemoryCache.Key("$prefix:${ArtworkDecodeSize.Preview}"))?.image?.asPainter(context)
            }
            val request = remember(context) {
                ImageRequest.Builder(context)
                    .data(bytes)
                    .memoryCacheKey("$prefix:$maxDecodeSizePx")
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .maxBitmapSize(Size(maxDecodeSizePx, maxDecodeSizePx))
                    .build()
            }
            val state by rememberAsyncImagePainter(request).state.collectAsState()
            when (val current = state) {
                is AsyncImagePainter.State.Success -> current.painter
                is AsyncImagePainter.State.Error -> preview
                else -> preview ?: previous
            }
        }
    }
    SideEffect { previous = painter }
    return painter
}
