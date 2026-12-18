package top.iwesley.lyn.music.platform

import android.app.Application
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.iwesley.lyn.music.core.model.NoopDiagnosticLogger

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidEqualizerControllerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = AndroidAppPreferencesStore(context)
    private val services = createAndroidEqualizerActivityServices(context)
    private val ui = services.equalizerService
    private var sessionId = 42
    private lateinit var listener: Player.Listener
    private val player = newPlayer()
    private fun newPlayer() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
        when (method.name) {
            "getAudioSessionId" -> sessionId
            "addListener" -> {
                listener = args!![0] as Player.Listener
                null
            }
            "removeListener" -> null
            else -> error(method.name)
        }
    } as ExoPlayer

    private var attempts = 0
    private var failures = 0
    private var initialControl = true
    private lateinit var effect: TestEqualizer
    private val controller = AndroidEqualizerController(preferences, NoopDiagnosticLogger) { id ->
        attempts++
        if (attempts <= failures) throw UnsupportedOperationException("Effect library not loaded")
        TestEqualizer(id, initialControl).also { effect = it }
    }

    private suspend fun start() {
        preferences.setEqualizerBandLevels(mapOf(1000 to 300))
        switchEnabled(true)
        controller.attachPlayer(player)
    }

    private suspend fun switchEnabled(enabled: Boolean) {
        ui.setEnabled(enabled)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(enabled, preferences.equalizerEnabled.value)
    }

    @AfterTest
    fun close() {
        controller.release()
        services.close()
        preferences.close()
    }

    @Test
    fun firstTrackAndResumeSkipWritesButRebuildRestoresCurve() = runTest {
        start()
        controller.ensureSessionBeforePlayback()
        controller.onAudioTrackInitialized(player, sessionId)
        listener.onIsPlayingChanged(true)
        listener.onIsPlayingChanged(false)
        listener.onIsPlayingChanged(true)
        assertEquals(1, effect.curveWrites)
        assertEquals(300, effect.level)

        effect.level = 0
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(300, effect.level)
        assertEquals(2, effect.curveWrites)
        assertEquals(1, effect.enableWrites)
        assertEquals(1, attempts)
    }

    @Test
    fun repeatedDisableNotificationsStopButControlReturnAndUserToggleStillWork() = runTest {
        start()
        effect.signalEnabled(false)
        assertTrue(effect.enabled)
        effect.signalEnabled(true)
        effect.signalEnabled(false)
        assertFalse(effect.enabled)
        assertEquals(2, effect.enableWrites)

        effect.signalControl(false)
        preferences.setEqualizerBandLevels(mapOf(1000 to 500))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(300, effect.level)
        effect.signalControl(true)
        assertTrue(effect.enabled)
        assertEquals(500, effect.level)
        switchEnabled(false)
        effect.signalEnabled(false)
        listener.onIsPlayingChanged(true)
        assertFalse(effect.enabled)
        switchEnabled(true)
        effect.signalEnabled(false)
        assertTrue(effect.enabled)
    }

    @Test
    fun noControlAtCreationWaitsForGrantAndHonorsLatestPreference() = runTest {
        initialControl = false
        start()
        effect.signalEnabled(false)
        assertEquals(0, effect.enableWrites)
        assertEquals(0, effect.curveWrites)
        switchEnabled(false)
        effect.signalControl(true)
        assertFalse(effect.enabled)
        assertEquals(0, effect.enableWrites)
        switchEnabled(true)
        assertTrue(effect.enabled)
    }

    @Test
    fun failedCreationRetriesOnceThenManualSwitchCanBindAgain() = runTest {
        failures = 3
        start()
        controller.ensureSessionBeforePlayback()
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(1, attempts)
        repeat(3) {
            listener.onIsPlayingChanged(true)
            listener.onIsPlayingChanged(false)
        }
        assertEquals(2, attempts)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(ui.state.value.supported)
        assertFalse(ui.state.value.active)
        assertNotNull(ui.state.value.errorMessage)

        switchEnabled(false)
        listener.onIsPlayingChanged(true)
        assertEquals(2, attempts)
        switchEnabled(true)
        assertEquals(3, attempts)
        assertTrue(ui.state.value.supported)
        switchEnabled(false)
        switchEnabled(true)
        assertEquals(4, attempts)
        assertTrue(ui.state.value.active)
        assertNull(ui.state.value.errorMessage)
        assertEquals(300, effect.level)
    }

    @Test
    fun nextStartRecoversCreationFailureAndDisabledEffect() = runTest {
        failures = 1
        start()
        listener.onIsPlayingChanged(true)
        assertTrue(effect.enabled)
        effect.setEnabled(false)
        listener.onIsPlayingChanged(true)
        assertTrue(effect.enabled)
        assertEquals(2, attempts)
    }

    @Test
    fun failedCurveWriteRetriesOnPlaybackWithoutRecreatingEffect() = runTest {
        start()
        effect.rejectCurve = true
        preferences.setEqualizerBandLevels(mapOf(1000 to 600))
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(ui.state.value.errorMessage)
        assertEquals(300, effect.level)

        effect.rejectCurve = false
        listener.onIsPlayingChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(ui.state.value.errorMessage)
        assertEquals(600, effect.level)
        assertEquals(1, attempts)
    }

    @Test
    fun replacedPlayerCannotTriggerRecoveryOrConsumeFirstTrackEvent() = runTest {
        start()
        controller.onAudioTrackInitialized(player, sessionId)
        val replacement = newPlayer()
        controller.attachPlayer(replacement)
        controller.onAudioTrackInitialized(player, sessionId)
        controller.onAudioTrackInitialized(replacement, sessionId)
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(1, effect.curveWrites)
        controller.onAudioTrackInitialized(replacement, sessionId)
        assertEquals(2, effect.curveWrites)
    }

    @Test
    fun newOutputBeforeSessionChangeKeepsFirstRebuildAndLeavesOldEffectAlone() = runTest {
        start()
        controller.onAudioTrackInitialized(player, sessionId)
        val old = effect
        controller.onAudioTrackInitialized(player, 43)
        assertEquals(1, old.curveWrites)
        assertEquals(1, attempts)

        sessionId = 43
        listener.onAudioSessionIdChanged(sessionId)
        assertEquals(1, effect.curveWrites)
        effect.level = 0
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(300, effect.level)
        assertEquals(2, effect.curveWrites)
        assertEquals(2, attempts)
    }

    @Test
    fun lateSessionAndReplacedEffectIgnoreStaleNotifications() = runTest {
        sessionId = 0
        start()
        controller.onAudioTrackInitialized(player, 43)
        assertEquals(0, attempts)
        sessionId = 43
        listener.onAudioSessionIdChanged(sessionId)
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(2, effect.curveWrites)
        val old = effect
        val late = assertNotNull(old.controlListener)
        sessionId = 44
        listener.onAudioSessionIdChanged(sessionId)
        assertNull(old.controlListener)
        assertNull(old.enableListener)
        late.onControlStatusChange(old, true)
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(1, effect.curveWrites)
        effect.level = 0
        controller.onAudioTrackInitialized(player, sessionId)
        assertEquals(300, effect.level)
        assertEquals(2, effect.curveWrites)
        controller.release()
        assertNull(effect.controlListener)
        assertNull(effect.enableListener)
    }

    private class TestEqualizer(id: Int, var control: Boolean) : Equalizer(0, id) {
        var controlListener: AudioEffect.OnControlStatusChangeListener? = null
        var enableListener: AudioEffect.OnEnableStatusChangeListener? = null
        var curveWrites = 0
        var rejectCurve = false
        var enableWrites = 0
        var level = 0
        private var active = false

        override fun hasControl() = control
        override fun getEnabled() = active
        override fun setEnabled(enabled: Boolean): Int {
            enableWrites++
            active = enabled
            return AudioEffect.SUCCESS
        }
        override fun setControlStatusListener(listener: AudioEffect.OnControlStatusChangeListener?) {
            controlListener = listener
        }
        override fun setEnableStatusListener(listener: AudioEffect.OnEnableStatusChangeListener?) {
            enableListener = listener
        }
        override fun getNumberOfBands(): Short = 1
        override fun getNumberOfPresets(): Short = 0
        override fun getCenterFreq(band: Short) = 1_000_000
        override fun getBandLevelRange() = shortArrayOf(-1500, 1500)
        override fun getBandLevel(band: Short) = level.toShort()
        override fun setProperties(settings: Settings) {
            check(!rejectCurve)
            curveWrites++
            level = settings.bandLevels.single().toInt()
        }

        fun signalEnabled(value: Boolean) {
            active = value
            enableListener!!.onEnableStatusChange(this, value)
        }

        fun signalControl(value: Boolean) {
            control = value
            controlListener!!.onControlStatusChange(this, value)
        }
    }
}
