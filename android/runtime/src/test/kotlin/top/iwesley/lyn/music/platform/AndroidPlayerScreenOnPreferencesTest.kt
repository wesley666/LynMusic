package top.iwesley.lyn.music.platform

import android.app.Application
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidPlayerScreenOnPreferencesTest {
    @Test
    fun defaultsToOffAndPersistsBothValues() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val initial = AndroidAppPreferencesStore(context)
        try {
            assertFalse(initial.keepScreenOnInPlayer.value)
            initial.setKeepScreenOnInPlayer(true)
            assertTrue(initial.keepScreenOnInPlayer.value)
        } finally {
            initial.close()
        }

        val restored = AndroidAppPreferencesStore(context)
        try {
            assertTrue(restored.keepScreenOnInPlayer.value)
            assertFalse(restored.autoOpenPlayerOnStartup.value)
            restored.setKeepScreenOnInPlayer(false)
        } finally {
            restored.close()
        }

        val disabled = AndroidAppPreferencesStore(context)
        try {
            assertFalse(disabled.keepScreenOnInPlayer.value)
        } finally {
            disabled.close()
        }
    }
}
