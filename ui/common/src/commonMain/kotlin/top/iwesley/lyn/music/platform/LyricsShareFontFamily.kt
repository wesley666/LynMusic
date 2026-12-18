package top.iwesley.lyn.music.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

expect fun lyricsSharePreviewFontFamily(
    fontKey: String?,
    displayName: String?,
    fontFilePath: String? = null,
): FontFamily?

internal val LocalImportedShareFont = staticCompositionLocalOf<(String, String) -> StateFlow<FontFamily?>> {
    error("Missing lyrics share font provider")
}

/** Keep in-flight and completed file reads only while this share sheet is open. */
@Composable
fun ProvideLyricsShareFonts(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val load = remember(scope) {
        val fonts = mutableMapOf<Pair<String, String>, StateFlow<FontFamily?>>()
        fun resolve(key: String, path: String): StateFlow<FontFamily?> =
            fonts.getOrPut(key to path) {
                flow { emit(lyricsSharePreviewFontFamily(key, null, path)) }
                    .flowOn(Dispatchers.IO)
                    .stateIn(scope, SharingStarted.Lazily, null)
            }
        ::resolve
    }
    CompositionLocalProvider(LocalImportedShareFont provides load, content = content)
}

@Composable
fun rememberLyricsShareFontFamily(fontKey: String?, displayName: String?, fontFilePath: String?): FontFamily? {
    if (fontKey == null || fontFilePath.isNullOrBlank()) {
        return remember(fontKey, displayName) { lyricsSharePreviewFontFamily(fontKey, displayName) }
    }
    val load = LocalImportedShareFont.current
    return key(fontKey, fontFilePath) {
        remember(load) { load(fontKey, fontFilePath) }.collectAsState().value
    }
}
