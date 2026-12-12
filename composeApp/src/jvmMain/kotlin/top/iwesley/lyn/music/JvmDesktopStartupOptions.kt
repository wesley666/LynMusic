package top.iwesley.lyn.music

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.window.application
import java.util.Properties
import java.util.Timer
import kotlin.concurrent.schedule
import kotlin.system.exitProcess
import kotlinx.coroutines.CompletableDeferred
import top.iwesley.lyn.music.platform.isJvmWindowsOs

internal fun configureDesktopLiveResize(osName: String, properties: Properties) {
    val key = when {
        isJvmMacOs(osName) -> "skiko.rendering.macos.metalSynchronousLiveResize"
        isJvmWindowsOs(osName) -> "skiko.rendering.windows.direct3DSynchronousLiveResize"
        else -> return
    }
    properties.putIfAbsent(key, "true")
}

/** Preload the real startup UI without creating any application services. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun runAppCdsTraining() {
    // A blocked AWT event thread cannot run a coroutine timeout.
    val watchdog = Timer("AppCDS training timeout", true)
    watchdog.schedule(30_000L) {
        System.err.println("AppCDS training timed out after 30 seconds")
        exitProcess(1)
    }
    try {
        val firstDraw = CompletableDeferred<Unit>()
        application {
            SwingWindow(onCloseRequest = {}, title = "LynMusic", focusable = false, init = {}) {
                JvmDesktopStartingScreen(Modifier.drawWithContent {
                    drawContent()
                    firstDraw.complete(Unit)
                })
                LaunchedEffect(Unit) {
                    firstDraw.await()
                    withFrameNanos { }
                    exitApplication()
                }
            }
        }
    } finally {
        watchdog.cancel()
    }
}
