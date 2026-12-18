package top.iwesley.lyn.music.platform

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.UiText
import top.iwesley.lyn.music.core.model.uiText
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import top.iwesley.lyn.music.core.model.AppDisplayScalePreset
import top.iwesley.lyn.music.core.model.AppThemeId
import top.iwesley.lyn.music.core.model.AppThemeTextPalettePreferences
import top.iwesley.lyn.music.core.model.AppThemeTokens
import top.iwesley.lyn.music.core.model.DiagnosticLogger
import top.iwesley.lyn.music.core.model.EqualizerPlatformService
import top.iwesley.lyn.music.core.model.clampEqualizerLevel
import top.iwesley.lyn.music.core.model.error
import top.iwesley.lyn.music.core.model.info
import top.iwesley.lyn.music.core.model.warn
import kotlin.math.roundToInt

data class AndroidEqualizerBand(
    val index: Int,
    val centerFrequencyHz: Int,
    val levelMb: Int,
)

data class AndroidEqualizerPreset(
    val name: String,
)

data class AndroidEqualizerState(
    val supported: Boolean = true,
    val active: Boolean = false,
    val enabled: Boolean = false,
    val minLevelMb: Int = DEFAULT_EQUALIZER_MIN_LEVEL_MB,
    val maxLevelMb: Int = DEFAULT_EQUALIZER_MAX_LEVEL_MB,
    val bands: List<AndroidEqualizerBand> = emptyList(),
    val presets: List<AndroidEqualizerPreset> = emptyList(),
    val selectedPresetName: String? = null,
    val errorMessage: UiText? = null,
)

interface AndroidEqualizerUiService {
    val state: StateFlow<AndroidEqualizerState>

    suspend fun setEnabled(enabled: Boolean)
    suspend fun selectPreset(name: String?)
    suspend fun setBandLevel(centerFrequencyHz: Int, levelMb: Int)
    suspend fun reset()
    fun close()
}

class AndroidEqualizerActivityServices internal constructor(
    val equalizerService: AndroidEqualizerUiService,
    val appDisplayScalePreset: StateFlow<AppDisplayScalePreset>,
    val selectedTheme: StateFlow<AppThemeId>,
    val customThemeTokens: StateFlow<AppThemeTokens>,
    val textPalettePreferences: StateFlow<AppThemeTextPalettePreferences>,
    private val preferencesStore: AndroidAppPreferencesStore,
) {
    fun close() {
        equalizerService.close()
        preferencesStore.close()
    }
}

fun createAndroidEqualizerActivityServices(context: Context): AndroidEqualizerActivityServices {
    val preferencesStore = AndroidAppPreferencesStore(context.applicationContext)
    return AndroidEqualizerActivityServices(
        equalizerService = AndroidEqualizerUiServiceImpl(preferencesStore),
        appDisplayScalePreset = preferencesStore.appDisplayScalePreset,
        selectedTheme = preferencesStore.selectedTheme,
        customThemeTokens = preferencesStore.customThemeTokens,
        textPalettePreferences = preferencesStore.textPalettePreferences,
        preferencesStore = preferencesStore,
    )
}

class AndroidEqualizerPlatformService(
    private val context: Context,
    private val platformName: String,
) : EqualizerPlatformService {
    override val isSupported: Boolean = true

    override fun openEqualizer() {
        val appContext = context.applicationContext
        val intent = Intent(appContext, AndroidEqualizerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_EQUALIZER_LOCK_PORTRAIT, platformName == ANDROID_EQUALIZER_PHONE_PLATFORM_NAME)
        appContext.startActivity(intent)
    }
}

internal interface AndroidEqualizerPreferencesStore {
    val equalizerEnabled: StateFlow<Boolean>
    val equalizerPresetName: StateFlow<String?>
    val equalizerBandLevels: StateFlow<Map<Int, Int>>

    suspend fun setEqualizerEnabled(enabled: Boolean)
    suspend fun setEqualizerPresetName(name: String?)
    suspend fun setEqualizerBandLevels(levels: Map<Int, Int>)
}

internal data class AndroidEqualizerPreferencesSnapshot(
    val enabled: Boolean,
    val presetName: String?,
    val bandLevels: Map<Int, Int>,
)

internal const val KEY_EQUALIZER_ENABLED = "equalizer_enabled"
internal const val KEY_EQUALIZER_PRESET_NAME = "equalizer_preset_name"
internal const val KEY_EQUALIZER_BAND_LEVELS = "equalizer_band_levels"
internal const val EXTRA_EQUALIZER_LOCK_PORTRAIT = "top.iwesley.lyn.music.extra.EQUALIZER_LOCK_PORTRAIT"
internal const val ANDROID_EQUALIZER_PHONE_PLATFORM_NAME = "Android"
internal const val ANDROID_EQUALIZER_AUTOMOTIVE_PLATFORM_NAME = "Android Automotive"

internal fun encodeAndroidEqualizerBandLevels(levels: Map<Int, Int>): String {
    return levels.toSortedMap()
        .entries
        .joinToString(",") { (frequency, level) -> "$frequency:$level" }
}

internal fun decodeAndroidEqualizerBandLevels(raw: String?): Map<Int, Int> {
    if (raw.isNullOrBlank()) return emptyMap()
    return raw.split(',')
        .mapNotNull { entry ->
            val frequency = entry.substringBefore(':', missingDelimiterValue = "").toIntOrNull()
                ?: return@mapNotNull null
            val level = entry.substringAfter(':', missingDelimiterValue = "").toIntOrNull()
                ?: return@mapNotNull null
            frequency.takeIf { it > 0 }?.let { it to level }
        }
        .toMap()
}

internal class AndroidEqualizerController(
    private val preferencesStore: AndroidEqualizerPreferencesStore,
    private val logger: DiagnosticLogger,
    private val createEffect: (Int) -> Equalizer = { Equalizer(0, it) },
) {
    private class EqualizerSession(val id: Int) {
        var effect: Equalizer? = null
        var creationAttempts = 0
        var autoReenableAttempted = false
        var appliedPreferences: AndroidEqualizerPreferencesSnapshot? = null
        var useIndividualBandUpdates = false
    }

    private enum class ApplyReason { BIND, SETTINGS, PLAYBACK, TRACK_REBUILT, CONTROL_GAINED, DISABLED }

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: ExoPlayer? = null
    private var equalizerSession: EqualizerSession? = null
    private var initializedAudioSessionId: Int? = null
    private var released = false
    private var currentPreferences = AndroidEqualizerPreferencesSnapshot(
        enabled = preferencesStore.equalizerEnabled.value,
        presetName = preferencesStore.equalizerPresetName.value,
        bandLevels = preferencesStore.equalizerBandLevels.value,
    )

    private val playerListener = @UnstableApi
    object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            runOnControllerThread {
                bindAudioSession(audioSessionId)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) return
            runOnControllerThread {
                if (!currentPreferences.enabled) return@runOnControllerThread
                val session = equalizerSession ?: return@runOnControllerThread
                if (session.effect != null) {
                    applyPreferences(ApplyReason.PLAYBACK)
                } else if (session.creationAttempts == 1) {
                    // Only the next start can retry a failed creation in this session.
                    createEqualizer(session)
                }
            }
        }
    }

    init {
        scope.launch {
            combine(
                preferencesStore.equalizerEnabled,
                preferencesStore.equalizerPresetName,
                preferencesStore.equalizerBandLevels,
            ) { enabled, presetName, bandLevels ->
                AndroidEqualizerPreferencesSnapshot(
                    enabled = enabled,
                    presetName = presetName,
                    bandLevels = bandLevels,
                )
            }.collect { preferences ->
                val switchedOn = !currentPreferences.enabled && preferences.enabled
                currentPreferences = preferences
                if (switchedOn) {
                    val session = equalizerSession
                    if (session == null) {
                        ensureSessionBeforePlayback()
                        return@collect
                    }
                    session.autoReenableAttempted = false
                    if (session.effect == null) {
                        session.creationAttempts = 0
                        createEqualizer(session)
                        return@collect
                    }
                }
                applyPreferences(ApplyReason.SETTINGS)
            }
        }
        publishInactive()
    }

    @OptIn(UnstableApi::class)
    fun attachPlayer(nextPlayer: ExoPlayer) {
        runOnControllerThread {
            if (released) return@runOnControllerThread
            player?.removeListener(playerListener)
            releaseEqualizer()
            initializedAudioSessionId = null
            player = nextPlayer
            nextPlayer.addListener(playerListener)
            bindAudioSession(nextPlayer.audioSessionId)
        }
    }

    @OptIn(UnstableApi::class)
    fun ensureSessionBeforePlayback() {
        runOnControllerThread {
            val id = player?.audioSessionId ?: return@runOnControllerThread
            // If Media3 is still allocating the session, the listener will bind it later.
            if (id != C.AUDIO_SESSION_ID_UNSET && id != 0) bindAudioSession(id)
        }
    }

    fun onAudioTrackInitialized(source: Player, audioSessionId: Int) {
        runOnControllerThread {
            if (released || player !== source) return@runOnControllerThread
            // The output can belong to the next session before the player reports the change.
            val rebuilt = initializedAudioSessionId == audioSessionId
            initializedAudioSessionId = audioSessionId
            val session = equalizerSession?.takeIf { it.id == audioSessionId } ?: return@runOnControllerThread
            session.autoReenableAttempted = false
            logger.info(ANDROID_EQUALIZER_LOG_TAG) { "audio-track sessionId=${session.id} rebuilt=$rebuilt" }
            if (rebuilt && currentPreferences.enabled && session.effect != null) {
                applyPreferences(ApplyReason.TRACK_REBUILT)
            }
        }
    }

    fun release() {
        runOnControllerThread {
            if (released) return@runOnControllerThread
            released = true
            player?.removeListener(playerListener)
            player = null
            releaseEqualizer()
            AndroidEqualizerRegistry.publish(AndroidEqualizerState(enabled = currentPreferences.enabled))
            scope.cancel()
        }
    }

    @OptIn(UnstableApi::class)
    private fun bindAudioSession(audioSessionId: Int) {
        if (released) return
        val previous = equalizerSession
        if (previous?.id == audioSessionId) {
            if (previous.effect != null) applyPreferences(ApplyReason.BIND)
            return
        }
        if (initializedAudioSessionId != audioSessionId) initializedAudioSessionId = null
        releaseEqualizer()
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) {
            publishInactive()
            return
        }
        val session = EqualizerSession(audioSessionId)
        equalizerSession = session
        createEqualizer(session)
    }

    private fun createEqualizer(session: EqualizerSession) {
        session.creationAttempts++
        runCatching {
            val eq = createEffect(session.id)
            session.effect = eq
            eq.setControlStatusListener { effect, granted ->
                runOnControllerThread {
                    if (equalizerSession?.effect !== effect) return@runOnControllerThread
                    logger.info(ANDROID_EQUALIZER_LOG_TAG) { "control sessionId=${session.id} granted=$granted" }
                    session.appliedPreferences = null
                    if (granted) applyPreferences(ApplyReason.CONTROL_GAINED) else publishInactive()
                }
            }
            eq.setEnableStatusListener { effect, enabled ->
                runOnControllerThread {
                    if (equalizerSession?.effect !== effect) return@runOnControllerThread
                    logger.info(ANDROID_EQUALIZER_LOG_TAG) { "enabled-change sessionId=${session.id} enabled=$enabled" }
                    if (!enabled && currentPreferences.enabled && !session.autoReenableAttempted) {
                        applyPreferences(ApplyReason.DISABLED)
                    }
                }
            }
        }.onFailure { throwable ->
            session.releaseEffect()
            logger.error(ANDROID_EQUALIZER_LOG_TAG, throwable) {
                "equalizer-create-failed sessionId=${session.id} attempt=${session.creationAttempts}"
            }
            publishUnavailable()
            return
        }
        applyPreferences(ApplyReason.BIND)
    }

    private fun applyPreferences(reason: ApplyReason) {
        val session = equalizerSession ?: return publishInactive()
        val eq = session.effect ?: return publishUnavailable()
        val preferences = currentPreferences
        runCatching {
            val hasControl = eq.hasControl()
            val enabled = eq.enabled
            if (!hasControl) {
                session.appliedPreferences = null
                logger.info(ANDROID_EQUALIZER_LOG_TAG) { "no-control sessionId=${session.id} reason=$reason enabled=$enabled" }
                publishInactive()
                return
            }
            if (reason == ApplyReason.DISABLED) {
                if (enabled) return
                // Mark before writing: a device may immediately disable the effect again.
                session.autoReenableAttempted = true
            }
            if (reason != ApplyReason.TRACK_REBUILT &&
                session.appliedPreferences == preferences && enabled == preferences.enabled
            ) return
            // Restore the curve before first enable and keep the effect running during live edits.
            if (preferences.enabled) {
                val presetName = preferences.presetName
                val presetIndex = if (presetName != null) findPresetIndex(eq, presetName) else null
                if (presetIndex != null) {
                    eq.usePreset(presetIndex.toShort())
                } else {
                    applyManualBandLevels(session, eq, preferences.bandLevels)
                }
            }
            if (enabled != preferences.enabled) {
                val status = eq.setEnabled(preferences.enabled)
                check(status == AudioEffect.SUCCESS) { "Equalizer.setEnabled failed with status $status" }
            }
            val state = readState(eq, preferences, errorMessage = null)
            session.appliedPreferences = preferences
            AndroidEqualizerRegistry.publish(state)
            if (reason != ApplyReason.SETTINGS) {
                logger.info(ANDROID_EQUALIZER_LOG_TAG) {
                    "equalizer-applied sessionId=${session.id} reason=$reason hasControl=$hasControl " +
                        "wasEnabled=$enabled requested=${preferences.enabled}"
                }
            }
        }.onFailure { throwable ->
            session.appliedPreferences = null
            logger.error(ANDROID_EQUALIZER_LOG_TAG, throwable) {
                "equalizer-apply-failed sessionId=${session.id} reason=$reason"
            }
            val error = uiText(Res.string.equalizer_apply_failed)
            val state = runCatching { readState(eq, preferences, errorMessage = error) }
                .getOrElse { AndroidEqualizerState(enabled = preferences.enabled, errorMessage = error) }
            AndroidEqualizerRegistry.publish(state)
        }
    }

    private fun applyManualBandLevels(session: EqualizerSession, eq: Equalizer, bandLevels: Map<Int, Int>) {
        val range = eq.bandLevelRange
        val minLevel = range.getOrNull(0)?.toInt() ?: DEFAULT_EQUALIZER_MIN_LEVEL_MB
        val maxLevel = range.getOrNull(1)?.toInt() ?: DEFAULT_EQUALIZER_MAX_LEVEL_MB
        val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
        if (bandCount == 0) return
        val levels = ShortArray(bandCount) { index ->
            val centerFrequencyHz = eq.getCenterFreq(index.toShort()).milliHzToHz()
            clampEqualizerLevel(bandLevels[centerFrequencyHz] ?: 0, minLevel, maxLevel).toShort()
        }
        if (!session.useIndividualBandUpdates) {
            val settings = Equalizer.Settings().apply {
                curPreset = -1 // A negative preset selects custom band levels.
                numBands = levels.size.toShort()
                this.bandLevels = levels
            }
            try {
                eq.setProperties(settings)
                return
            } catch (failure: IllegalStateException) {
                throw failure
            } catch (failure: RuntimeException) {
                logger.warn(ANDROID_EQUALIZER_LOG_TAG) {
                    "equalizer-batch-fallback sessionId=${session.id} cause=${failure.javaClass.simpleName}"
                }
            }
        }
        levels.forEachIndexed { index, level -> eq.setBandLevel(index.toShort(), level) }
        session.useIndividualBandUpdates = true
    }

    private fun readState(
        eq: Equalizer,
        preferences: AndroidEqualizerPreferencesSnapshot,
        errorMessage: UiText?,
    ): AndroidEqualizerState {
        val range = eq.bandLevelRange
        val minLevel = range.getOrNull(0)?.toInt() ?: DEFAULT_EQUALIZER_MIN_LEVEL_MB
        val maxLevel = range.getOrNull(1)?.toInt() ?: DEFAULT_EQUALIZER_MAX_LEVEL_MB
        val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
        val bands = (0 until bandCount).map { index ->
            val band = index.toShort()
            AndroidEqualizerBand(
                index = index,
                centerFrequencyHz = eq.getCenterFreq(band).milliHzToHz(),
                levelMb = runCatching { eq.getBandLevel(band).toInt() }.getOrDefault(0),
            )
        }
        val presets = (0 until eq.numberOfPresets.toInt().coerceAtLeast(0)).mapNotNull { index ->
            runCatching { AndroidEqualizerPreset(eq.getPresetName(index.toShort())) }.getOrNull()
        }
        val selectedPresetName = preferences.presetName?.takeIf { presetName ->
            presets.any { it.name == presetName }
        }
        return AndroidEqualizerState(
            supported = true,
            active = true,
            enabled = preferences.enabled,
            minLevelMb = minLevel,
            maxLevelMb = maxLevel,
            bands = bands,
            presets = presets,
            selectedPresetName = selectedPresetName,
            errorMessage = errorMessage,
        )
    }

    private fun publishInactive() {
        AndroidEqualizerRegistry.publish(
            AndroidEqualizerState(
                supported = true,
                active = false,
                enabled = currentPreferences.enabled,
                selectedPresetName = currentPreferences.presetName,
            ),
        )
    }

    private fun publishUnavailable() {
        AndroidEqualizerRegistry.publish(
            AndroidEqualizerState(
                // Keep the switch available for an explicit retry.
                supported = true,
                active = false,
                enabled = currentPreferences.enabled,
                selectedPresetName = currentPreferences.presetName,
                errorMessage = uiText(Res.string.equalizer_apply_failed),
            ),
        )
    }

    private fun releaseEqualizer() {
        equalizerSession?.releaseEffect()
        equalizerSession = null
    }

    private fun EqualizerSession.releaseEffect() {
        val eq = effect ?: return
        effect = null
        eq.setEnableStatusListener(null)
        eq.setControlStatusListener(null)
        eq.release()
    }

    private fun findPresetIndex(eq: Equalizer, name: String): Int? {
        val count = eq.numberOfPresets.toInt().coerceAtLeast(0)
        return (0 until count).firstOrNull { index ->
            runCatching { eq.getPresetName(index.toShort()) == name }.getOrDefault(false)
        }
    }

    private fun runOnControllerThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post(block)
        }
    }
}

private class AndroidEqualizerUiServiceImpl(
    private val preferencesStore: AndroidEqualizerPreferencesStore,
) : AndroidEqualizerUiService {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(
        AndroidEqualizerRegistry.state.value.copy(
            enabled = preferencesStore.equalizerEnabled.value,
            selectedPresetName = preferencesStore.equalizerPresetName.value,
        ),
    )

    override val state: StateFlow<AndroidEqualizerState> = mutableState.asStateFlow()

    init {
        scope.launch {
            combine(
                AndroidEqualizerRegistry.state,
                preferencesStore.equalizerEnabled,
                preferencesStore.equalizerPresetName,
            ) { runtimeState, enabled, presetName ->
                runtimeState.copy(
                    enabled = enabled,
                    selectedPresetName = presetName?.takeIf { name ->
                        runtimeState.presets.any { it.name == name }
                    },
                )
            }.collect { state ->
                mutableState.value = state
            }
        }
    }

    override suspend fun setEnabled(enabled: Boolean) {
        preferencesStore.setEqualizerEnabled(enabled)
    }

    override suspend fun selectPreset(name: String?) {
        preferencesStore.setEqualizerPresetName(name)
    }

    override suspend fun setBandLevel(centerFrequencyHz: Int, levelMb: Int) {
        val state = mutableState.value
        val clampedLevel = clampEqualizerLevel(levelMb, state.minLevelMb, state.maxLevelMb)
        val nextLevels = preferencesStore.equalizerBandLevels.value.toMutableMap().apply {
            put(centerFrequencyHz, clampedLevel)
        }
        preferencesStore.setEqualizerPresetName(null)
        preferencesStore.setEqualizerBandLevels(nextLevels)
    }

    override suspend fun reset() {
        preferencesStore.setEqualizerPresetName(null)
        preferencesStore.setEqualizerBandLevels(
            mutableState.value.bands.associate { band -> band.centerFrequencyHz to 0 },
        )
    }

    override fun close() {
        scope.cancel()
    }
}

private object AndroidEqualizerRegistry {
    private val mutableState = MutableStateFlow(AndroidEqualizerState())
    val state: StateFlow<AndroidEqualizerState> = mutableState.asStateFlow()

    fun publish(state: AndroidEqualizerState) {
        mutableState.value = state
    }
}

private fun Int.milliHzToHz(): Int {
    return (this / 1_000f).roundToInt()
}

private const val DEFAULT_EQUALIZER_MIN_LEVEL_MB = -1_500
private const val DEFAULT_EQUALIZER_MAX_LEVEL_MB = 1_500
private const val ANDROID_EQUALIZER_LOG_TAG = "AndroidEqualizer"
