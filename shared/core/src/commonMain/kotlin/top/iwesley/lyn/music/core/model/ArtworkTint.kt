package top.iwesley.lyn.music.core.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class ArtworkTintTheme(
    val rimColorArgb: Int,
    val glowColorArgb: Int,
    val innerGlowColorArgb: Int,
)

data class PlaybackArtworkBackgroundPalette(
    val baseColorArgb: Int,
    val primaryColorArgb: Int,
    val secondaryColorArgb: Int,
    val tertiaryColorArgb: Int,
)

/**
 * Full-screen player background color and readability scrim specification.
 * Separate from [PlaybackArtworkBackgroundPalette] so lyrics share cards keep
 * their existing palette behavior untouched.
 */
data class PlayerArtworkBackgroundSpec(
    val baseColorArgb: Int,
    val fallbackPrimaryArgb: Int,
    val fallbackSecondaryArgb: Int,
    val coverAlpha: Float = PLAYER_BACKGROUND_DEFAULT_COVER_ALPHA,
    val uniformScrimAlpha: Float = PLAYER_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA,
    val topScrimAlpha: Float = PLAYER_BACKGROUND_BASE_TOP_SCRIM_ALPHA,
    val middleScrimAlpha: Float = PLAYER_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA,
    val bottomScrimAlpha: Float = PLAYER_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA,
)

val DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC = PlayerArtworkBackgroundSpec(
    baseColorArgb = 0xFF141416.toInt(),
    fallbackPrimaryArgb = 0xFF222328.toInt(),
    fallbackSecondaryArgb = 0xFF1B1C20.toInt(),
)

val DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC = PlayerArtworkBackgroundSpec(
    baseColorArgb = 0xFF141416.toInt(),
    fallbackPrimaryArgb = 0xFF222328.toInt(),
    fallbackSecondaryArgb = 0xFF1B1C20.toInt(),
    uniformScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA,
    topScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_TOP_SCRIM_ALPHA,
    middleScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA,
    bottomScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA,
)

/**
 * Derives a player background base color and monotonic readability scrim from
 * the cover artwork. Hue/saturation favor vivid pixels and the lower half while
 * overall brightness stays decoupled so dark covers remain deep. Scrim alphas
 * are computed directly on per-pixel composited colors so primary readable text
 * (white at >= 0.88 alpha) achieves WCAG AA (>= 4.5:1) across every vertical
 * position even on pure-white or split light/dark covers.
 */
fun derivePlayerArtworkBackgroundSpec(
    sourcePixels: IntArray,
    sourceWidth: Int,
    sourceHeight: Int,
    blurredPixels: IntArray = sourcePixels,
    blurredWidth: Int = sourceWidth,
    blurredHeight: Int = sourceHeight,
): PlayerArtworkBackgroundSpec {
    return deriveArtworkBackgroundSpecInternal(
        sourcePixels = sourcePixels,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        blurredPixels = blurredPixels,
        blurredWidth = blurredWidth,
        blurredHeight = blurredHeight,
        overrideBaseColorArgb = null,
        primaryTextAlpha = PLAYER_BACKGROUND_PRIMARY_TEXT_ALPHA,
        minUniformScrimAlpha = PLAYER_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA,
        minTopScrimAlpha = PLAYER_BACKGROUND_BASE_TOP_SCRIM_ALPHA,
        minMiddleScrimAlpha = PLAYER_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA,
        minBottomScrimAlpha = PLAYER_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA,
        defaultSpec = DEFAULT_PLAYER_ARTWORK_BACKGROUND_SPEC,
    )
}

/**
 * Derives a lyrics-share card background specification using the same cover color
 * extraction and blurred-pixel contrast solver, resolving the final [baseColorArgb]
 * (honoring an optional [overrideBaseColorArgb]) BEFORE computing monotonic scrims
 * for the card's 0xD9 (0.85) footer text and pure-white lyrics body.
 */
fun deriveLyricsShareArtworkBackgroundSpec(
    sourcePixels: IntArray,
    sourceWidth: Int,
    sourceHeight: Int,
    blurredPixels: IntArray = sourcePixels,
    blurredWidth: Int = sourceWidth,
    blurredHeight: Int = sourceHeight,
    overrideBaseColorArgb: Int? = null,
): PlayerArtworkBackgroundSpec {
    return deriveArtworkBackgroundSpecInternal(
        sourcePixels = sourcePixels,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        blurredPixels = blurredPixels,
        blurredWidth = blurredWidth,
        blurredHeight = blurredHeight,
        overrideBaseColorArgb = overrideBaseColorArgb,
        primaryTextAlpha = LYRICS_SHARE_BACKGROUND_PRIMARY_TEXT_ALPHA,
        minUniformScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA,
        minTopScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_TOP_SCRIM_ALPHA,
        minMiddleScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA,
        minBottomScrimAlpha = LYRICS_SHARE_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA,
        defaultSpec = DEFAULT_LYRICS_SHARE_ARTWORK_BACKGROUND_SPEC,
    )
}

private fun deriveArtworkBackgroundSpecInternal(
    sourcePixels: IntArray,
    sourceWidth: Int,
    sourceHeight: Int,
    blurredPixels: IntArray,
    blurredWidth: Int,
    blurredHeight: Int,
    overrideBaseColorArgb: Int?,
    primaryTextAlpha: Float,
    minUniformScrimAlpha: Float,
    minTopScrimAlpha: Float,
    minMiddleScrimAlpha: Float,
    minBottomScrimAlpha: Float,
    defaultSpec: PlayerArtworkBackgroundSpec,
): PlayerArtworkBackgroundSpec {
    val opaqueOverrideBase = overrideBaseColorArgb?.let { (0xFF shl 24) or (it and 0x00FFFFFF) }
    if (sourceWidth <= 0 || sourceHeight <= 0 || sourcePixels.size < sourceWidth * sourceHeight) {
        if (opaqueOverrideBase == null) return defaultSpec
        val scrim = solveAdaptiveMonotonicScrim(
            pixels = intArrayOf(opaqueOverrideBase),
            width = 1,
            height = 1,
            baseColorArgb = opaqueOverrideBase,
            coverAlpha = 0f,
            primaryTextAlpha = primaryTextAlpha,
            minUniformScrimAlpha = minUniformScrimAlpha,
            minTopScrimAlpha = minTopScrimAlpha,
            minMiddleScrimAlpha = minMiddleScrimAlpha,
            minBottomScrimAlpha = minBottomScrimAlpha,
        )
        return defaultSpec.copy(
            baseColorArgb = opaqueOverrideBase,
            uniformScrimAlpha = scrim.uniform,
            topScrimAlpha = scrim.top,
            middleScrimAlpha = scrim.middle,
            bottomScrimAlpha = scrim.bottom,
        )
    }
    val sampleGrid = if (sourceWidth == DEFAULT_ARTWORK_SAMPLE_GRID_SIZE &&
        sourceHeight == DEFAULT_ARTWORK_SAMPLE_GRID_SIZE &&
        sourcePixels.size == DEFAULT_ARTWORK_SAMPLE_GRID_SIZE * DEFAULT_ARTWORK_SAMPLE_GRID_SIZE
    ) {
        sourcePixels
    } else {
        downsampleArgbPixels(sourcePixels, sourceWidth, sourceHeight, DEFAULT_ARTWORK_SAMPLE_GRID_SIZE)
    }
    if (sampleGrid.isEmpty()) return defaultSpec

    val side = DEFAULT_ARTWORK_SAMPLE_GRID_SIZE
    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    var totalWeight = 0.0
    var brightnessSum = 0.0
    var brightnessWeight = 0.0
    var vividWeightSum = 0.0

    for (row in 0 until side) {
        val rowWeight = if (row >= side / 2) 1.8 else 1.0
        val rowOffset = row * side
        for (col in 0 until side) {
            val argb = sampleGrid[rowOffset + col]
            val alpha = argbAlpha(argb)
            if (alpha < 0.35f) continue
            val red = ((argb ushr 16) and 0xFF) / 255.0
            val green = ((argb ushr 8) and 0xFF) / 255.0
            val blue = (argb and 0xFF) / 255.0
            val maxChannel = max(red, max(green, blue))
            val minChannel = min(red, min(green, blue))
            val saturation = if (maxChannel > 0.0) (maxChannel - minChannel) / maxChannel else 0.0
            val brightness = maxChannel
            val colorWeight = (saturation * brightness + 0.05) * rowWeight
            sumR += red * colorWeight
            sumG += green * colorWeight
            sumB += blue * colorWeight
            totalWeight += colorWeight
            if (saturation >= 0.12) {
                vividWeightSum += saturation * rowWeight
            }
            brightnessSum += brightness * rowWeight
            brightnessWeight += rowWeight
        }
    }
    if (totalWeight <= 0.0 || brightnessWeight <= 0.0) {
        if (opaqueOverrideBase == null) return defaultSpec
        val scrim = solveAdaptiveMonotonicScrim(
            pixels = intArrayOf(opaqueOverrideBase),
            width = 1,
            height = 1,
            baseColorArgb = opaqueOverrideBase,
            coverAlpha = 0f,
            primaryTextAlpha = primaryTextAlpha,
            minUniformScrimAlpha = minUniformScrimAlpha,
            minTopScrimAlpha = minTopScrimAlpha,
            minMiddleScrimAlpha = minMiddleScrimAlpha,
            minBottomScrimAlpha = minBottomScrimAlpha,
        )
        return defaultSpec.copy(
            baseColorArgb = opaqueOverrideBase,
            uniformScrimAlpha = scrim.uniform,
            topScrimAlpha = scrim.top,
            middleScrimAlpha = scrim.middle,
            bottomScrimAlpha = scrim.bottom,
        )
    }

    val avgR = (sumR / totalWeight).toFloat().coerceIn(0f, 1f)
    val avgG = (sumG / totalWeight).toFloat().coerceIn(0f, 1f)
    val avgB = (sumB / totalWeight).toFloat().coerceIn(0f, 1f)
    val avgArgb = (0xFF shl 24) or
        ((avgR * 255f).roundToInt().coerceIn(0, 255) shl 16) or
        ((avgG * 255f).roundToInt().coerceIn(0, 255) shl 8) or
        (avgB * 255f).roundToInt().coerceIn(0, 255)
    val avgHsl = argbToHsl(avgArgb)
    val avgBrightness = (brightnessSum / brightnessWeight).toFloat().coerceIn(0f, 1f)

    // Keep grayscale / near-monochrome covers genuinely neutral instead of tinting them blue.
    val isNeutral = avgHsl[1] < 0.09f || (vividWeightSum / brightnessWeight) < 0.04
    val baseSaturation = if (isNeutral) {
        min(avgHsl[1] * 0.35f, 0.04f)
    } else {
        avgHsl[1].coerceIn(0.16f, 0.56f)
    }
    // Overall lightness ignores vividness so dark covers with a small bright logo stay dark.
    val rawBaseLightness = (0.10f + avgBrightness * 0.16f).coerceIn(0.10f, 0.24f)
    val derivedBaseColorArgb = clampArgbRelativeLuminance(
        argb = hslToArgb(avgHsl[0], baseSaturation, rawBaseLightness),
        maxLuminance = PLAYER_BACKGROUND_BASE_MAX_LUMINANCE,
    )
    val baseColorArgb = opaqueOverrideBase ?: derivedBaseColorArgb
    val fallbackPrimaryArgb = clampArgbRelativeLuminance(
        argb = hslToArgb(
            hue = avgHsl[0],
            saturation = if (isNeutral) baseSaturation else (baseSaturation * 0.92f).coerceIn(0.18f, 0.50f),
            lightness = (rawBaseLightness + 0.12f).coerceIn(0.18f, 0.32f),
        ),
        maxLuminance = 0.16f,
    )
    val fallbackSecondaryArgb = clampArgbRelativeLuminance(
        argb = hslToArgb(
            hue = if (isNeutral) avgHsl[0] else avgHsl[0] + 32f,
            saturation = if (isNeutral) baseSaturation * 0.7f else (baseSaturation * 0.78f).coerceIn(0.14f, 0.42f),
            lightness = (rawBaseLightness + 0.06f).coerceIn(0.14f, 0.26f),
        ),
        maxLuminance = 0.12f,
    )

    val evalPixels = if (blurredWidth > 0 && blurredHeight > 0 && blurredPixels.size >= blurredWidth * blurredHeight) {
        blurredPixels
    } else {
        sampleGrid
    }
    val evalWidth = if (evalPixels === blurredPixels) blurredWidth else side
    val evalHeight = if (evalPixels === blurredPixels) blurredHeight else side

    val (uniformScrim, topScrim, middleScrim, bottomScrim) = solveAdaptiveMonotonicScrim(
        pixels = evalPixels,
        width = evalWidth,
        height = evalHeight,
        baseColorArgb = baseColorArgb,
        coverAlpha = PLAYER_BACKGROUND_DEFAULT_COVER_ALPHA,
        primaryTextAlpha = primaryTextAlpha,
        minUniformScrimAlpha = minUniformScrimAlpha,
        minTopScrimAlpha = minTopScrimAlpha,
        minMiddleScrimAlpha = minMiddleScrimAlpha,
        minBottomScrimAlpha = minBottomScrimAlpha,
    )

    return PlayerArtworkBackgroundSpec(
        baseColorArgb = baseColorArgb,
        fallbackPrimaryArgb = fallbackPrimaryArgb,
        fallbackSecondaryArgb = fallbackSecondaryArgb,
        coverAlpha = PLAYER_BACKGROUND_DEFAULT_COVER_ALPHA,
        uniformScrimAlpha = uniformScrim,
        topScrimAlpha = topScrim,
        middleScrimAlpha = middleScrim,
        bottomScrimAlpha = bottomScrim,
    )
}

/**
 * WCAG 2.1 relative luminance in linear sRGB (0.0 = black, 1.0 = white).
 */
fun argbRelativeLuminance(argb: Int): Float {
    fun linearize(channel: Int): Double {
        val value = (channel and 0xFF) / 255.0
        return if (value <= 0.03928) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    val r = linearize(argb ushr 16)
    val g = linearize(argb ushr 8)
    val b = linearize(argb)
    return (0.2126 * r + 0.7152 * g + 0.0722 * b).toFloat()
}

/**
 * WCAG 2.1 contrast ratio between two opaque ARGB colors (1.0 .. 21.0).
 */
fun wcagContrastRatio(firstArgb: Int, secondArgb: Int): Float {
    val l1 = argbRelativeLuminance(firstArgb)
    val l2 = argbRelativeLuminance(secondArgb)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Composites [foregroundArgb] at [foregroundAlpha] over an opaque [backgroundArgb] in sRGB.
 */
fun compositeOverOpaque(
    foregroundArgb: Int,
    foregroundAlpha: Float,
    backgroundArgb: Int,
): Int {
    val alpha = foregroundAlpha.coerceIn(0f, 1f)
    val inv = 1f - alpha
    val fr = (foregroundArgb ushr 16) and 0xFF
    val fg = (foregroundArgb ushr 8) and 0xFF
    val fb = foregroundArgb and 0xFF
    val br = (backgroundArgb ushr 16) and 0xFF
    val bg = (backgroundArgb ushr 8) and 0xFF
    val bb = backgroundArgb and 0xFF
    val r = (fr * alpha + br * inv).roundToInt().coerceIn(0, 255)
    val g = (fg * alpha + bg * inv).roundToInt().coerceIn(0, 255)
    val b = (fb * alpha + bb * inv).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun clampArgbRelativeLuminance(argb: Int, maxLuminance: Float): Int {
    if (argbRelativeLuminance(argb) <= maxLuminance) return argb
    val hsl = argbToHsl(argb)
    var low = 0f
    var high = hsl[2]
    var best = hslToArgb(hsl[0], hsl[1], 0f)
    repeat(14) {
        val mid = (low + high) * 0.5f
        val candidate = hslToArgb(hsl[0], hsl[1], mid)
        if (argbRelativeLuminance(candidate) <= maxLuminance) {
            best = candidate
            low = mid
        } else {
            high = mid
        }
    }
    return best
}

private data class AdaptiveScrimAlphas(
    val uniform: Float,
    val top: Float,
    val middle: Float,
    val bottom: Float,
)

private fun solveAdaptiveMonotonicScrim(
    pixels: IntArray,
    width: Int,
    height: Int,
    baseColorArgb: Int,
    coverAlpha: Float,
    primaryTextAlpha: Float,
    minUniformScrimAlpha: Float,
    minTopScrimAlpha: Float,
    minMiddleScrimAlpha: Float,
    minBottomScrimAlpha: Float,
): AdaptiveScrimAlphas {
    // Evaluate over a compact grid of blurred pixels (<= 32x32) while inspecting
    // every sampled pixel AFTER compositing over baseColorArgb so hue-dependent
    // luminance shifts are accounted for accurately.
    val stepX = if (width * height <= 40_000) 1 else max(1, width / 48)
    val stepY = if (width * height <= 40_000) 1 else max(1, height / 48)

    // Account for centered scale crop while keeping conservative full-frame coverage
    // across both portrait and landscape aspect ratios.
    val midRow = (height * PLAYER_BACKGROUND_MIDDLE_STOP).roundToInt().coerceIn(1, height)
    var upperWorstAfterCover = baseColorArgb
    var upperWorstLum = argbRelativeLuminance(baseColorArgb)
    var lowerWorstAfterCover = baseColorArgb
    var lowerWorstLum = upperWorstLum

    var y = 0
    while (y < height) {
        val rowOffset = y * width
        val isUpper = y < midRow
        var x = 0
        while (x < width) {
            val pixel = pixels[rowOffset + x]
            val effectiveAlpha = coverAlpha * argbAlpha(pixel)
            val composited = compositeOverOpaque(pixel, effectiveAlpha, baseColorArgb)
            val lum = argbRelativeLuminance(composited)
            if (isUpper) {
                if (lum > upperWorstLum) {
                    upperWorstLum = lum
                    upperWorstAfterCover = composited
                }
            } else {
                if (lum > lowerWorstLum) {
                    lowerWorstLum = lum
                    lowerWorstAfterCover = composited
                }
            }
            x += stepX
        }
        y += stepY
    }

    val uniform = minUniformScrimAlpha
    val upperAfterUniform = compositeOverOpaque(OPAQUE_BLACK_ARGB, uniform, upperWorstAfterCover)
    val lowerAfterUniform = compositeOverOpaque(OPAQUE_BLACK_ARGB, uniform, lowerWorstAfterCover)

    val requiredTop = minBlackScrimForPrimaryTextContrast(
        backgroundAfterUniformArgb = upperAfterUniform,
        minAlpha = minTopScrimAlpha,
        primaryTextAlpha = primaryTextAlpha,
    )
    val requiredLower = minBlackScrimForPrimaryTextContrast(
        backgroundAfterUniformArgb = lowerAfterUniform,
        minAlpha = minMiddleScrimAlpha,
        primaryTextAlpha = primaryTextAlpha,
    )
    // Monotonic non-decreasing scrim guarantees that no linear interpolation point
    // between 0%..52% or 52%..100% can dip below the required darkening floor.
    val middle = max(requiredTop, requiredLower)
    val bottom = max(minBottomScrimAlpha, middle)
    return AdaptiveScrimAlphas(
        uniform = uniform,
        top = requiredTop,
        middle = middle,
        bottom = bottom,
    )
}

private fun minBlackScrimForPrimaryTextContrast(
    backgroundAfterUniformArgb: Int,
    minAlpha: Float,
    primaryTextAlpha: Float,
): Float {
    if (meetsPrimaryTextContrast(backgroundAfterUniformArgb, minAlpha, primaryTextAlpha)) {
        return minAlpha
    }
    var low = minAlpha
    var high = 0.88f
    repeat(14) {
        val mid = (low + high) * 0.5f
        if (meetsPrimaryTextContrast(backgroundAfterUniformArgb, mid, primaryTextAlpha)) {
            high = mid
        } else {
            low = mid
        }
    }
    return high.coerceIn(minAlpha, 0.88f)
}

private fun meetsPrimaryTextContrast(
    backgroundAfterUniformArgb: Int,
    blackScrimAlpha: Float,
    primaryTextAlpha: Float,
): Boolean {
    val finalBackground = compositeOverOpaque(OPAQUE_BLACK_ARGB, blackScrimAlpha, backgroundAfterUniformArgb)
    val foreground = compositeOverOpaque(
        foregroundArgb = OPAQUE_WHITE_ARGB,
        foregroundAlpha = primaryTextAlpha,
        backgroundArgb = finalBackground,
    )
    return wcagContrastRatio(foreground, finalBackground) >= PLAYER_BACKGROUND_MIN_PRIMARY_TEXT_CONTRAST
}

fun deriveArtworkTintTheme(sampledPixels: Iterable<Int>): ArtworkTintTheme? {
    val binCount = 18
    val bins = Array(binCount) { ArgbColorAccumulator() }
    sampledPixels.forEach { argb ->
        val alpha = argbAlpha(argb)
        if (alpha < 0.35f) return@forEach
        val hsl = argbToHsl(argb)
        val saturation = hsl[1]
        val lightness = hsl[2]
        if (saturation < 0.16f) return@forEach
        if (lightness < 0.12f || lightness > 0.84f) return@forEach
        val weight = saturation * (1f - abs(lightness - 0.52f)).coerceAtLeast(0.18f)
        if (weight <= 0f) return@forEach
        val binIndex = (((hsl[0] / 360f) * binCount).toInt()).coerceIn(0, binCount - 1)
        bins[binIndex].add(argb, weight)
    }
    val dominant = bins.maxByOrNull { it.weight }?.takeIf { it.weight > 0f }?.averageColorArgb() ?: return null
    val hsl = argbToHsl(dominant)
    val safeHue = hsl[0]
    val safeSaturation = min(max(hsl[1], 0.24f), 0.58f)
    return ArtworkTintTheme(
        rimColorArgb = hslToArgb(safeHue, safeSaturation, 0.64f),
        glowColorArgb = hslToArgb(safeHue, safeSaturation, 0.42f),
        innerGlowColorArgb = hslToArgb(safeHue, safeSaturation * 0.82f, 0.56f),
    )
}

fun derivePlaybackArtworkBackgroundPalette(sampledPixels: Iterable<Int>): PlaybackArtworkBackgroundPalette? {
    val binCount = 24
    val bins = Array(binCount) { ArgbColorAccumulator() }
    val neutralAccumulator = NeutralPlaybackColorAccumulator()
    sampledPixels.forEach { argb ->
        val alpha = argbAlpha(argb)
        if (alpha < 0.35f) return@forEach
        val hsl = argbToHsl(argb)
        val saturation = hsl[1]
        val lightness = hsl[2]
        if (saturation < 0.14f) {
            neutralAccumulator.add(lightness)
            return@forEach
        }
        if (lightness < 0.10f || lightness > 0.88f) return@forEach
        val lightnessWeight = (1f - abs(lightness - 0.50f)).coerceAtLeast(0.12f)
        val weight = saturation * saturation * lightnessWeight
        if (weight <= 0f) return@forEach
        val binIndex = (((hsl[0] / 360f) * binCount).toInt()).coerceIn(0, binCount - 1)
        bins[binIndex].add(argb, weight)
    }

    val rankedColors = bins
        .filter { it.weight > 0f }
        .sortedByDescending { it.weight }
        .map { it.averageColorArgb() }
    val selectedColors = mutableListOf<Int>()
    for (color in rankedColors) {
        val hue = argbToHsl(color)[0]
        val distinct = selectedColors.all { existing ->
            hueDistance(hue, argbToHsl(existing)[0]) >= PLAYBACK_BACKGROUND_MIN_HUE_DISTANCE
        }
        if (distinct) {
            selectedColors += color
            if (selectedColors.size == PLAYBACK_BACKGROUND_COLOR_COUNT) break
        }
    }
    if (selectedColors.isEmpty()) return neutralAccumulator.toPaletteOrNull()

    val seedColor = selectedColors.first()
    while (selectedColors.size < PLAYBACK_BACKGROUND_COLOR_COUNT) {
        val hueOffset = if (selectedColors.size == 1) 38f else -44f
        selectedColors += derivePlaybackNeighborColorArgb(seedColor, hueOffset)
    }

    return PlaybackArtworkBackgroundPalette(
        baseColorArgb = tonePlaybackBackgroundColor(
            argb = seedColor,
            saturationScale = 0.46f,
            minSaturation = 0.16f,
            maxSaturation = 0.30f,
            lightness = 0.17f,
        ),
        primaryColorArgb = tonePlaybackBackgroundColor(
            argb = selectedColors[0],
            saturationScale = 0.86f,
            minSaturation = 0.24f,
            maxSaturation = 0.58f,
            lightness = 0.36f,
        ),
        secondaryColorArgb = tonePlaybackBackgroundColor(
            argb = selectedColors[1],
            saturationScale = 0.78f,
            minSaturation = 0.22f,
            maxSaturation = 0.54f,
            lightness = 0.32f,
        ),
        tertiaryColorArgb = tonePlaybackBackgroundColor(
            argb = selectedColors[2],
            saturationScale = 0.72f,
            minSaturation = 0.18f,
            maxSaturation = 0.48f,
            lightness = 0.28f,
        ),
    )
}

fun argbWithAlpha(argb: Int, alpha: Float): Int {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    return ((clampedAlpha * 255f).roundToInt().coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)
}

private const val PLAYBACK_BACKGROUND_COLOR_COUNT = 3
private const val PLAYBACK_BACKGROUND_MIN_HUE_DISTANCE = 28f
private const val PLAYER_BACKGROUND_DEFAULT_COVER_ALPHA = 0.78f
private const val PLAYER_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA = 0.18f
private const val PLAYER_BACKGROUND_BASE_TOP_SCRIM_ALPHA = 0.08f
private const val PLAYER_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA = 0.18f
private const val PLAYER_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA = 0.52f
private const val LYRICS_SHARE_BACKGROUND_BASE_UNIFORM_SCRIM_ALPHA = 0.20f
private const val LYRICS_SHARE_BACKGROUND_BASE_TOP_SCRIM_ALPHA = 0.10f
private const val LYRICS_SHARE_BACKGROUND_BASE_MIDDLE_SCRIM_ALPHA = 0.20f
private const val LYRICS_SHARE_BACKGROUND_BASE_BOTTOM_SCRIM_ALPHA = 0.48f
private const val PLAYER_BACKGROUND_MIDDLE_STOP = 0.52f
private const val PLAYER_BACKGROUND_BASE_MAX_LUMINANCE = 0.10f
private const val PLAYER_BACKGROUND_PRIMARY_TEXT_ALPHA = 0.88f
private const val LYRICS_SHARE_BACKGROUND_PRIMARY_TEXT_ALPHA = 0.85f
private const val PLAYER_BACKGROUND_MIN_PRIMARY_TEXT_CONTRAST = 4.55f
private const val OPAQUE_BLACK_ARGB = 0xFF000000.toInt()
private const val OPAQUE_WHITE_ARGB = 0xFFFFFFFF.toInt()

private fun argbAlpha(argb: Int): Float = ((argb ushr 24) and 0xFF) / 255f

private class NeutralPlaybackColorAccumulator {
    private var weightedLightness = 0f
    private var weight = 0f

    fun add(lightness: Float) {
        if (lightness < 0.07f || lightness > 0.92f) return
        val itemWeight = (1f - abs(lightness - 0.48f)).coerceAtLeast(0.16f)
        weightedLightness += lightness * itemWeight
        weight += itemWeight
    }

    fun toPaletteOrNull(): PlaybackArtworkBackgroundPalette? {
        if (weight <= 0f) return null
        val averageLightness = (weightedLightness / weight).coerceIn(0.20f, 0.62f)
        val baseLightness = (averageLightness * 0.44f).coerceIn(0.16f, 0.22f)
        val primaryLightness = (averageLightness * 0.76f).coerceIn(0.30f, 0.42f)
        val secondaryLightness = (averageLightness * 0.68f).coerceIn(0.26f, 0.36f)
        val tertiaryLightness = (averageLightness * 0.58f).coerceIn(0.23f, 0.32f)
        return PlaybackArtworkBackgroundPalette(
            baseColorArgb = hslToArgb(214f, 0.16f, baseLightness),
            primaryColorArgb = hslToArgb(205f, 0.18f, primaryLightness),
            secondaryColorArgb = hslToArgb(168f, 0.12f, secondaryLightness),
            tertiaryColorArgb = hslToArgb(254f, 0.10f, tertiaryLightness),
        )
    }
}

private fun derivePlaybackNeighborColorArgb(seedArgb: Int, hueOffset: Float): Int {
    val hsl = argbToHsl(seedArgb)
    return hslToArgb(
        hue = hsl[0] + hueOffset,
        saturation = hsl[1].coerceIn(0.24f, 0.52f),
        lightness = hsl[2].coerceIn(0.30f, 0.58f),
    )
}

private fun tonePlaybackBackgroundColor(
    argb: Int,
    saturationScale: Float,
    minSaturation: Float,
    maxSaturation: Float,
    lightness: Float,
): Int {
    val hsl = argbToHsl(argb)
    return hslToArgb(
        hue = hsl[0],
        saturation = (hsl[1] * saturationScale).coerceIn(minSaturation, maxSaturation),
        lightness = lightness,
    )
}

private fun hueDistance(first: Float, second: Float): Float {
    val diff = abs(first - second) % 360f
    return min(diff, 360f - diff)
}

private fun argbToHsl(argb: Int): FloatArray {
    val red = ((argb ushr 16) and 0xFF) / 255f
    val green = ((argb ushr 8) and 0xFF) / 255f
    val blue = (argb and 0xFF) / 255f
    val max = max(red, max(green, blue))
    val min = min(red, min(green, blue))
    val delta = max - min
    val lightness = (max + min) / 2f
    if (delta == 0f) return floatArrayOf(0f, 0f, lightness)
    val saturation = delta / (1f - abs(2f * lightness - 1f)).coerceAtLeast(1e-6f)
    val hue = when (max) {
        red -> 60f * (((green - blue) / delta).modPositive(6f))
        green -> 60f * (((blue - red) / delta) + 2f)
        else -> 60f * (((red - green) / delta) + 4f)
    }
    return floatArrayOf(hue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
}

private fun hslToArgb(hue: Float, saturation: Float, lightness: Float): Int {
    val clampedHue = ((hue % 360f) + 360f) % 360f
    val clampedSaturation = saturation.coerceIn(0f, 1f)
    val clampedLightness = lightness.coerceIn(0f, 1f)
    if (clampedSaturation <= 0f) {
        val channel = (clampedLightness * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel shl 16) or (channel shl 8) or channel
    }
    val chroma = (1f - abs(2f * clampedLightness - 1f)) * clampedSaturation
    val huePrime = clampedHue / 60f
    val second = chroma * (1f - abs((huePrime % 2f) - 1f))
    val (redPrime, greenPrime, bluePrime) = when {
        huePrime < 1f -> Triple(chroma, second, 0f)
        huePrime < 2f -> Triple(second, chroma, 0f)
        huePrime < 3f -> Triple(0f, chroma, second)
        huePrime < 4f -> Triple(0f, second, chroma)
        huePrime < 5f -> Triple(second, 0f, chroma)
        else -> Triple(chroma, 0f, second)
    }
    val match = clampedLightness - chroma / 2f
    val red = ((redPrime + match) * 255f).roundToInt().coerceIn(0, 255)
    val green = ((greenPrime + match) * 255f).roundToInt().coerceIn(0, 255)
    val blue = ((bluePrime + match) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
}

private fun Float.modPositive(divisor: Float): Float {
    val remainder = this % divisor
    return if (remainder < 0f) remainder + divisor else remainder
}

private class ArgbColorAccumulator {
    var red = 0f
    var green = 0f
    var blue = 0f
    var weight = 0f

    fun add(argb: Int, itemWeight: Float) {
        red += ((argb ushr 16) and 0xFF) * itemWeight
        green += ((argb ushr 8) and 0xFF) * itemWeight
        blue += (argb and 0xFF) * itemWeight
        weight += itemWeight
    }

    fun averageColorArgb(): Int {
        if (weight <= 0f) return 0
        val avgRed = (red / weight).roundToInt().coerceIn(0, 255)
        val avgGreen = (green / weight).roundToInt().coerceIn(0, 255)
        val avgBlue = (blue / weight).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (avgRed shl 16) or (avgGreen shl 8) or avgBlue
    }
}
