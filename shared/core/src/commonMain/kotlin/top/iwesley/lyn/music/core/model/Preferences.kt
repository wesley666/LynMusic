package top.iwesley.lyn.music.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class AppDisplayScalePreset(
    val scale: Float,
) {
    ExtraCompact(0.8f),
    Compact(0.9f),
    Default(1.0f),
    Large(1.1f),
    ExtraLarge(1.2f),
}

enum class NavidromeAudioQuality(
    val maxBitRateKbps: Int?,
) {
    Original(null),
    Kbps320(320),
    Kbps192(192),
    Kbps128(128),
}

enum class PlayerToolbarMode { SIMPLE, DOUBLE }

enum class PlayerToolbarAction(val id: String) {
    DOWNLOAD("download"),
    ADD_TO_PLAYLIST("add_to_playlist"),
    SPEED("speed"),
    SLEEP_TIMER("sleep_timer"),
    CAST("cast"),
    LYRICS_STYLE("lyrics_style"),
    EQUALIZER("equalizer"),
    ARTIST("artist"),
    ALBUM("album"),
}

const val MAX_PLAYER_TOOLBAR_ACTIONS = 5

data class PlayerToolbarPreferences(
    val mode: PlayerToolbarMode = PlayerToolbarMode.SIMPLE,
    val actions: List<PlayerToolbarAction> = DEFAULT_ACTIONS,
) {
    companion object {
        val DEFAULT_ACTIONS = listOf(
            PlayerToolbarAction.DOWNLOAD,
            PlayerToolbarAction.ADD_TO_PLAYLIST,
            PlayerToolbarAction.SPEED,
            PlayerToolbarAction.SLEEP_TIMER,
            PlayerToolbarAction.CAST,
        )

        fun parseActions(ids: String?): List<PlayerToolbarAction> =
            ids.orEmpty().split(',')
                .mapNotNull { id -> PlayerToolbarAction.entries.firstOrNull { it.id == id } }
                .distinct()
                .take(MAX_PLAYER_TOOLBAR_ACTIONS)
                .ifEmpty { DEFAULT_ACTIONS }
    }
}

interface PlayerToolbarPreferencesStore {
    val playerToolbar: StateFlow<PlayerToolbarPreferences>
    suspend fun setPlayerToolbar(preferences: PlayerToolbarPreferences)
}

object UnsupportedPlayerToolbarPreferencesStore : PlayerToolbarPreferencesStore {
    override val playerToolbar: StateFlow<PlayerToolbarPreferences> = MutableStateFlow(PlayerToolbarPreferences())
    override suspend fun setPlayerToolbar(preferences: PlayerToolbarPreferences) = Unit
}

enum class PlayerArtworkStyle {
    VINYL,
    HALF_RECORD,
    MINIMAL_COVER,
}

val DEFAULT_NAVIDROME_WIFI_AUDIO_QUALITY: NavidromeAudioQuality = NavidromeAudioQuality.Original
val DEFAULT_NAVIDROME_MOBILE_AUDIO_QUALITY: NavidromeAudioQuality = NavidromeAudioQuality.Kbps192
const val DEFAULT_ANDROID_EXTENSION_DECODER_ENABLED: Boolean = false
const val DEFAULT_MINIMIZE_WINDOW_ON_CLOSE: Boolean = true
val DEFAULT_PLAYER_ARTWORK_STYLE: PlayerArtworkStyle = PlayerArtworkStyle.MINIMAL_COVER

fun appDisplayScalePresetOrDefault(name: String?): AppDisplayScalePreset {
    return AppDisplayScalePreset.entries.firstOrNull { it.name == name } ?: AppDisplayScalePreset.Default
}

fun navidromeAudioQualityOrDefault(
    name: String?,
    default: NavidromeAudioQuality,
): NavidromeAudioQuality {
    return NavidromeAudioQuality.entries.firstOrNull { it.name == name } ?: default
}

fun playerArtworkStyleOrDefault(name: String?): PlayerArtworkStyle {
    return PlayerArtworkStyle.entries.firstOrNull { it.name == name } ?: DEFAULT_PLAYER_ARTWORK_STYLE
}

fun effectiveAppDisplayDensity(
    baseDensity: Float,
    preset: AppDisplayScalePreset,
): Float {
    if (!baseDensity.isFinite() || baseDensity <= 0f) return baseDensity
    return baseDensity * preset.scale
}

interface SambaCachePreferencesStore {
    val useSambaCache: StateFlow<Boolean>

    suspend fun setUseSambaCache(enabled: Boolean)
}

interface ThemePreferencesStore {
    val selectedTheme: StateFlow<AppThemeId>
    val customThemeTokens: StateFlow<AppThemeTokens>
    val textPalettePreferences: StateFlow<AppThemeTextPalettePreferences>

    suspend fun setSelectedTheme(themeId: AppThemeId)
    suspend fun setCustomThemeTokens(tokens: AppThemeTokens)
    suspend fun setTextPalette(themeId: AppThemeId, palette: AppThemeTextPalette)
}

interface CompactPlayerLyricsPreferencesStore {
    val showCompactPlayerLyrics: StateFlow<Boolean>

    suspend fun setShowCompactPlayerLyrics(enabled: Boolean)
}

interface DesktopLyricsPreferencesStore {
    val showDesktopLyrics: StateFlow<Boolean>

    suspend fun setShowDesktopLyrics(enabled: Boolean)
}

interface NotificationLyricsPreferencesStore {
    val showNotificationLyrics: StateFlow<Boolean>

    suspend fun setShowNotificationLyrics(enabled: Boolean)
}

interface DesktopLyricsPositionPreferencesStore {
    val desktopLyricsPosition: StateFlow<DesktopLyricsPosition?>

    suspend fun setDesktopLyricsPosition(position: DesktopLyricsPosition)
}

interface MenuBarLyricsControlsPreferencesStore {
    val showMenuBarLyricsControls: StateFlow<Boolean>

    suspend fun setShowMenuBarLyricsControls(enabled: Boolean)
}

interface AutoPlayOnStartupPreferencesStore {
    val autoPlayOnStartup: StateFlow<Boolean>

    suspend fun setAutoPlayOnStartup(enabled: Boolean)
}

interface VolumeNormalizationPreferencesStore {
    val volumeNormalization: StateFlow<Boolean>

    suspend fun setVolumeNormalization(enabled: Boolean)
}

interface AutoOpenPlayerOnStartupPreferencesStore {
    val autoOpenPlayerOnStartup: StateFlow<Boolean>

    suspend fun setAutoOpenPlayerOnStartup(enabled: Boolean)
}

interface KeepScreenOnInPlayerPreferencesStore {
    val keepScreenOnInPlayer: StateFlow<Boolean>

    suspend fun setKeepScreenOnInPlayer(enabled: Boolean)
}

interface WindowClosePreferencesStore {
    val minimizeWindowOnClose: StateFlow<Boolean>

    suspend fun setMinimizeWindowOnClose(enabled: Boolean)
}

interface AppDisplayPreferencesStore {
    val appDisplayScalePreset: StateFlow<AppDisplayScalePreset>

    suspend fun setAppDisplayScalePreset(preset: AppDisplayScalePreset)
}

interface NavidromeAudioQualityPreferencesStore {
    val navidromeWifiAudioQuality: StateFlow<NavidromeAudioQuality>
    val navidromeMobileAudioQuality: StateFlow<NavidromeAudioQuality>

    suspend fun setNavidromeWifiAudioQuality(quality: NavidromeAudioQuality)
    suspend fun setNavidromeMobileAudioQuality(quality: NavidromeAudioQuality)
}

interface PlaybackDecoderPreferencesStore {
    val useAndroidExtensionDecoder: StateFlow<Boolean>

    suspend fun setUseAndroidExtensionDecoder(enabled: Boolean)
}

interface PlayerArtworkStylePreferencesStore {
    val playerArtworkStyle: StateFlow<PlayerArtworkStyle>

    suspend fun setPlayerArtworkStyle(style: PlayerArtworkStyle)
}

interface LyricsShareFontPreferencesStore {
    val selectedLyricsShareFontKey: StateFlow<String?>

    suspend fun setSelectedLyricsShareFontKey(value: String?)
}

object UnsupportedCompactPlayerLyricsPreferencesStore : CompactPlayerLyricsPreferencesStore {
    private val mutableShowCompactPlayerLyrics = MutableStateFlow(false)

    override val showCompactPlayerLyrics: StateFlow<Boolean> = mutableShowCompactPlayerLyrics

    override suspend fun setShowCompactPlayerLyrics(enabled: Boolean) {
        mutableShowCompactPlayerLyrics.value = enabled
    }
}

object UnsupportedNotificationLyricsPreferencesStore : NotificationLyricsPreferencesStore {
    override val showNotificationLyrics: StateFlow<Boolean> = MutableStateFlow(false)
    override suspend fun setShowNotificationLyrics(enabled: Boolean) = Unit
}

object UnsupportedDesktopLyricsPreferencesStore : DesktopLyricsPreferencesStore {
    private val mutableShowDesktopLyrics = MutableStateFlow(false)

    override val showDesktopLyrics: StateFlow<Boolean> = mutableShowDesktopLyrics

    override suspend fun setShowDesktopLyrics(enabled: Boolean) {
        mutableShowDesktopLyrics.value = enabled
    }
}

object UnsupportedMenuBarLyricsControlsPreferencesStore : MenuBarLyricsControlsPreferencesStore {
    private val mutableShowMenuBarLyricsControls = MutableStateFlow(false)

    override val showMenuBarLyricsControls: StateFlow<Boolean> = mutableShowMenuBarLyricsControls

    override suspend fun setShowMenuBarLyricsControls(enabled: Boolean) {
        mutableShowMenuBarLyricsControls.value = enabled
    }
}

object UnsupportedAutoPlayOnStartupPreferencesStore : AutoPlayOnStartupPreferencesStore {
    private val mutableAutoPlayOnStartup = MutableStateFlow(false)

    override val autoPlayOnStartup: StateFlow<Boolean> = mutableAutoPlayOnStartup

    override suspend fun setAutoPlayOnStartup(enabled: Boolean) {
        mutableAutoPlayOnStartup.value = enabled
    }
}

object UnsupportedVolumeNormalizationPreferencesStore : VolumeNormalizationPreferencesStore {
    override val volumeNormalization: StateFlow<Boolean> = MutableStateFlow(false)
    override suspend fun setVolumeNormalization(enabled: Boolean) = Unit
}

object UnsupportedKeepScreenOnInPlayerPreferencesStore : KeepScreenOnInPlayerPreferencesStore {
    override val keepScreenOnInPlayer: StateFlow<Boolean> = MutableStateFlow(false)
    override suspend fun setKeepScreenOnInPlayer(enabled: Boolean) = Unit
}

object UnsupportedAutoOpenPlayerOnStartupPreferencesStore : AutoOpenPlayerOnStartupPreferencesStore {
    private val mutableAutoOpenPlayerOnStartup = MutableStateFlow(false)

    override val autoOpenPlayerOnStartup: StateFlow<Boolean> = mutableAutoOpenPlayerOnStartup

    override suspend fun setAutoOpenPlayerOnStartup(enabled: Boolean) {
        mutableAutoOpenPlayerOnStartup.value = enabled
    }
}

object UnsupportedWindowClosePreferencesStore : WindowClosePreferencesStore {
    private val mutableMinimizeWindowOnClose = MutableStateFlow(DEFAULT_MINIMIZE_WINDOW_ON_CLOSE)

    override val minimizeWindowOnClose: StateFlow<Boolean> = mutableMinimizeWindowOnClose

    override suspend fun setMinimizeWindowOnClose(enabled: Boolean) {
        mutableMinimizeWindowOnClose.value = enabled
    }
}

object UnsupportedAppDisplayPreferencesStore : AppDisplayPreferencesStore {
    private val mutableAppDisplayScalePreset = MutableStateFlow(AppDisplayScalePreset.Default)

    override val appDisplayScalePreset: StateFlow<AppDisplayScalePreset> = mutableAppDisplayScalePreset

    override suspend fun setAppDisplayScalePreset(preset: AppDisplayScalePreset) {
        mutableAppDisplayScalePreset.value = preset
    }
}

object UnsupportedNavidromeAudioQualityPreferencesStore : NavidromeAudioQualityPreferencesStore {
    private val mutableWifiAudioQuality = MutableStateFlow(DEFAULT_NAVIDROME_WIFI_AUDIO_QUALITY)
    private val mutableMobileAudioQuality = MutableStateFlow(DEFAULT_NAVIDROME_MOBILE_AUDIO_QUALITY)

    override val navidromeWifiAudioQuality: StateFlow<NavidromeAudioQuality> = mutableWifiAudioQuality
    override val navidromeMobileAudioQuality: StateFlow<NavidromeAudioQuality> = mutableMobileAudioQuality

    override suspend fun setNavidromeWifiAudioQuality(quality: NavidromeAudioQuality) {
        mutableWifiAudioQuality.value = quality
    }

    override suspend fun setNavidromeMobileAudioQuality(quality: NavidromeAudioQuality) {
        mutableMobileAudioQuality.value = quality
    }
}

object UnsupportedPlaybackDecoderPreferencesStore : PlaybackDecoderPreferencesStore {
    private val mutableUseAndroidExtensionDecoder =
        MutableStateFlow(DEFAULT_ANDROID_EXTENSION_DECODER_ENABLED)

    override val useAndroidExtensionDecoder: StateFlow<Boolean> = mutableUseAndroidExtensionDecoder

    override suspend fun setUseAndroidExtensionDecoder(enabled: Boolean) {
        mutableUseAndroidExtensionDecoder.value = enabled
    }
}

object UnsupportedPlayerArtworkStylePreferencesStore : PlayerArtworkStylePreferencesStore {
    private val mutablePlayerArtworkStyle = MutableStateFlow(DEFAULT_PLAYER_ARTWORK_STYLE)

    override val playerArtworkStyle: StateFlow<PlayerArtworkStyle> = mutablePlayerArtworkStyle

    override suspend fun setPlayerArtworkStyle(style: PlayerArtworkStyle) {
        mutablePlayerArtworkStyle.value = style
    }
}

object UnsupportedLyricsShareFontPreferencesStore : LyricsShareFontPreferencesStore {
    private val mutableSelectedLyricsShareFontKey = MutableStateFlow<String?>(null)

    override val selectedLyricsShareFontKey: StateFlow<String?> = mutableSelectedLyricsShareFontKey

    override suspend fun setSelectedLyricsShareFontKey(value: String?) {
        mutableSelectedLyricsShareFontKey.value = value?.trim()?.takeIf { it.isNotBlank() }
    }
}

interface DesktopVlcPreferencesStore {
    val desktopVlcManualPath: StateFlow<String?>
    val desktopVlcAutoDetectedPath: StateFlow<String?>
    val desktopVlcEffectivePath: StateFlow<String?>

    suspend fun setDesktopVlcManualPath(path: String?)
    suspend fun setDesktopVlcAutoDetectedPath(path: String?)
}

object UnsupportedDesktopVlcPreferencesStore : DesktopVlcPreferencesStore {
    private val mutableManualPath = MutableStateFlow<String?>(null)
    private val mutableAutoDetectedPath = MutableStateFlow<String?>(null)
    private val mutableEffectivePath = MutableStateFlow<String?>(null)

    override val desktopVlcManualPath: StateFlow<String?> = mutableManualPath
    override val desktopVlcAutoDetectedPath: StateFlow<String?> = mutableAutoDetectedPath
    override val desktopVlcEffectivePath: StateFlow<String?> = mutableEffectivePath

    override suspend fun setDesktopVlcManualPath(path: String?) {
        mutableManualPath.value = path?.takeIf { it.isNotBlank() }
        mutableEffectivePath.value = mutableManualPath.value ?: mutableAutoDetectedPath.value
    }

    override suspend fun setDesktopVlcAutoDetectedPath(path: String?) {
        mutableAutoDetectedPath.value = path?.takeIf { it.isNotBlank() }
        mutableEffectivePath.value = mutableManualPath.value ?: mutableAutoDetectedPath.value
    }
}
