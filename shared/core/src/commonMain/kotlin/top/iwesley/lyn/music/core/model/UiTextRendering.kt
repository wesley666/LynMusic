package top.iwesley.lyn.music.core.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import top.iwesley.lyn.music.resources.ProvideUiResourceLanguage

@Composable
fun ProvideUiLanguage(content: @Composable () -> Unit) {
    AppLanguageRuntime.effectiveLanguageRevision.collectAsState().value
    ProvideUiResourceLanguage(AppLanguageRuntime.effectiveLanguage.value.resourceLanguageTag, content)
}

@Composable
fun UiText.resourceText(): String {
    if (this is UiText.Raw) return value
    val environment = rememberResourceEnvironment()
    return remember(this, environment) {
        // Compose Resources 1.13 can park the UI thread on a cold cache miss
        // during a drag. runBlocking drains the unconfined resource work queued
        // on this thread while resolving the text in the current UI language.
        runBlocking { resolveUiTextInEnvironment(this@resourceText, environment) }
    }
}

@Composable
fun uiString(resource: StringResource, vararg arguments: Any?): String = uiText(resource, *arguments).resourceText()

@Composable
fun uiString(resource: PluralStringResource, quantity: Int, vararg arguments: Any?): String =
    uiPlural(resource, quantity, *arguments).resourceText()
