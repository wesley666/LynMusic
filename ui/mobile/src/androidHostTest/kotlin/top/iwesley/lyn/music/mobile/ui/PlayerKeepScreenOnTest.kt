package top.iwesley.lyn.music.mobile.ui

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.iwesley.lyn.music.keepScreenOnForPlayer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerKeepScreenOnTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun pausedPlayerKeepsScreenOnOnlyWhileExpandedAndEnabled() {
        val player = PlayerPresentation()
        val enabled = mutableStateOf(false)
        lateinit var view: View
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            controller.get().setContent {
                view = LocalView.current
                Box(Modifier.keepScreenOnForPlayer(player.isExpanded, enabled.value))
            }

            compose.runOnIdle { player.expand() }
            compose.runOnIdle {
                assertFalse(view.keepScreenOn)
                enabled.value = true
            }
            compose.runOnIdle {
                assertTrue(view.keepScreenOn)
                player.collapse()
            }
            compose.runOnIdle {
                assertFalse(view.keepScreenOn)
                player.expand()
            }
            compose.runOnIdle {
                assertTrue(view.keepScreenOn)
                enabled.value = false
            }
            compose.runOnIdle { assertFalse(view.keepScreenOn) }
        }
    }
}
