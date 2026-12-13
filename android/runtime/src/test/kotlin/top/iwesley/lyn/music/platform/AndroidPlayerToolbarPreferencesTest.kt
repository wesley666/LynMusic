package top.iwesley.lyn.music.platform

import android.app.Application
import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.iwesley.lyn.music.core.model.PlayerToolbarAction
import top.iwesley.lyn.music.core.model.PlayerToolbarMode
import top.iwesley.lyn.music.core.model.PlayerToolbarPreferences
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidPlayerToolbarPreferencesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val settings get() = context.getSharedPreferences("lynmusic.settings", Context.MODE_PRIVATE)

    @Test
    fun defaultToolbarAndCustomOrderSurviveRestart() = runTest {
        settings.edit().clear().commit()
        val store = AndroidAppPreferencesStore(context)
        assertEquals(PlayerToolbarMode.SIMPLE, store.playerToolbar.value.mode)
        assertEquals(
            listOf("download", "add_to_playlist", "speed", "sleep_timer", "cast"),
            store.playerToolbar.value.actions.map { it.id },
        )
        val selected = PlayerToolbarPreferences(
            PlayerToolbarMode.DOUBLE,
            listOf(PlayerToolbarAction.SPEED, PlayerToolbarAction.ALBUM, PlayerToolbarAction.CAST),
        )
        store.setPlayerToolbar(selected)
        assertEquals(selected, AndroidAppPreferencesStore(context).playerToolbar.value)
        val simple = selected.copy(mode = PlayerToolbarMode.SIMPLE)
        store.setPlayerToolbar(simple)
        assertEquals(simple, AndroidAppPreferencesStore(context).playerToolbar.value)
    }

    @Test
    fun invalidPreferencesKeepOnlyKnownDistinctActionsOrRestoreDefaults() {
        settings.edit().putString("player_toolbar_mode", "obsolete")
            .putString("player_toolbar_actions", "missing,cast,cast,speed,artist,download,album,equalizer")
            .commit()
        val store = AndroidAppPreferencesStore(context)
        assertEquals(PlayerToolbarMode.SIMPLE, store.playerToolbar.value.mode)
        assertEquals(
            listOf("cast", "speed", "artist", "download", "album"),
            store.playerToolbar.value.actions.map { it.id },
        )
        settings.edit().putString("player_toolbar_actions", "removed,").commit()
        assertEquals(PlayerToolbarPreferences(), AndroidAppPreferencesStore(context).playerToolbar.value)
    }
}
