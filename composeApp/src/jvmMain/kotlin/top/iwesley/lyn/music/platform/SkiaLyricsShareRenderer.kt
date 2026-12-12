package top.iwesley.lyn.music.platform

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Point
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Typeface
import top.iwesley.lyn.music.core.model.DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION
import top.iwesley.lyn.music.core.model.LyricsShareArtworkTintSpec
import top.iwesley.lyn.music.core.model.LyricsShareCardModel
import top.iwesley.lyn.music.core.model.LyricsShareCardSpec
import top.iwesley.lyn.music.core.model.LyricsShareTemplate
import top.iwesley.lyn.music.core.model.PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.UiTextException
import top.iwesley.lyn.music.core.model.argbWithAlpha
import top.iwesley.lyn.music.core.model.blurArgbPixelsClampToEdge
import top.iwesley.lyn.music.core.model.buildLyricsShareTitleArtistLine
import top.iwesley.lyn.music.core.model.deriveLyricsShareArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.generatePlaybackBackgroundDitherTilePixels
import top.iwesley.lyn.music.core.model.resolveArtworkBlurRadius
import top.iwesley.lyn.music.core.model.resolveUiText
import top.iwesley.lyn.music.core.model.AppLanguageRuntime
import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.resources.*

internal object SkiaLyricsShareRenderer {
    suspend fun render(
        model: LyricsShareCardModel,
        artworkImage: Image?,
        importedFontPath: String? = null,
    ): ByteArray {
        return when (model.template) {
            LyricsShareTemplate.NOTE -> renderNoteLyricsShareImage(model, artworkImage, importedFontPath)
            LyricsShareTemplate.ARTWORK_TINT -> renderArtworkTintLyricsShareImage(model, artworkImage, importedFontPath)
        }
    }

    private suspend fun renderNoteLyricsShareImage(
        model: LyricsShareCardModel,
        artworkImage: Image?,
        importedFontPath: String?,
    ): ByteArray {
        val width = LyricsShareCardSpec.LAYOUT_WIDTH_PX.toFloat()
        val contentWidth = width - LyricsShareCardSpec.OUTER_PADDING_PX * 2f - LyricsShareCardSpec.PAPER_PADDING_HORIZONTAL_PX * 2f
        val footerText = resolveUiText(buildLyricsShareTitleArtistLine(model.title, model.artistName), AppLanguageRuntime.effectiveLanguage.value)

        val lyricsTypeface = resolveSkiaLyricsShareTypeface(
            text = model.lyricsLines.joinToString(separator = "\n"),
            style = FontStyle.BOLD,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val footerTypeface = resolveSkiaLyricsShareTypeface(
            text = footerText,
            style = FontStyle.BOLD,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val brandTypeface = resolveSkiaLyricsShareTypeface(
            text = LyricsShareCardSpec.BRAND_TEXT,
            style = FontStyle.NORMAL,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val titleFont = Font(footerTypeface, LyricsShareCardSpec.TITLE_FONT_SIZE_PX)
        val brandFont = Font(brandTypeface, LyricsShareCardSpec.BRAND_FONT_SIZE_PX)
        val footerLine = fitSkiaSingleLineWithEllipsis(
            text = footerText,
            font = titleFont,
            maxWidth = contentWidth,
        )
        val titleLineHeight = LyricsShareCardSpec.TITLE_FONT_SIZE_PX + 12f
        val fixedHeight =
            LyricsShareCardSpec.OUTER_PADDING_PX * 2 +
                LyricsShareCardSpec.SHADOW_OFFSET_PX +
                LyricsShareCardSpec.PAPER_PADDING_TOP_PX +
                LyricsShareCardSpec.ARTWORK_SIZE_PX +
                LyricsShareCardSpec.LYRICS_TOP_GAP_PX +
                LyricsShareCardSpec.FOOTER_TOP_GAP_PX +
                titleLineHeight +
                LyricsShareCardSpec.BRAND_TOP_GAP_PX +
                LyricsShareCardSpec.BRAND_FONT_SIZE_PX +
                LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX
        val fittedLyrics = fitSkiaLyricsLayout(
            lines = model.lyricsLines,
            baseFontSizePx = LyricsShareCardSpec.LYRICS_FONT_SIZE_PX,
            baseLineGapPx = LyricsShareCardSpec.LYRICS_IOS_LINE_GAP_PX,
            maxWidth = contentWidth,
            maxBlockHeight = LyricsShareCardSpec.LAYOUT_MAX_HEIGHT_PX - fixedHeight,
            fixedHeight = fixedHeight,
            minFontScale = LyricsShareCardSpec.LYRICS_MIN_FONT_SCALE,
            shrinkStep = LyricsShareCardSpec.LYRICS_FONT_SHRINK_STEP,
            typeface = lyricsTypeface,
        )
        val contentHeight =
            LyricsShareCardSpec.PAPER_PADDING_TOP_PX +
                LyricsShareCardSpec.ARTWORK_SIZE_PX +
                LyricsShareCardSpec.LYRICS_TOP_GAP_PX +
                fittedLyrics.blockHeight +
                LyricsShareCardSpec.FOOTER_TOP_GAP_PX +
                titleLineHeight +
                LyricsShareCardSpec.BRAND_TOP_GAP_PX +
                LyricsShareCardSpec.BRAND_FONT_SIZE_PX +
                LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX
        val height = (contentHeight + LyricsShareCardSpec.OUTER_PADDING_PX * 2 + LyricsShareCardSpec.SHADOW_OFFSET_PX)
            .toInt()
            .coerceIn(LyricsShareCardSpec.LAYOUT_MIN_HEIGHT_PX, LyricsShareCardSpec.LAYOUT_MAX_HEIGHT_PX)

        val surface = makeScaledSkiaLyricsShareSurface(
            width = width.toInt(),
            height = height,
            scale = LyricsShareCardSpec.OUTPUT_SCALE,
        )
        val canvas = surface.canvas.apply {
            scale(LyricsShareCardSpec.OUTPUT_SCALE.toFloat(), LyricsShareCardSpec.OUTPUT_SCALE.toFloat())
        }
        val backgroundPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.CANVAS_BACKGROUND_ARGB
        }
        val paperPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.PAPER_BACKGROUND_ARGB
        }
        val shadowPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.PAPER_SHADOW_ARGB
        }
        val tapePaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.TAPE_ARGB
        }
        val placeholderPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.PLACEHOLDER_ARGB
        }
        val textPrimaryPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.TEXT_PRIMARY_ARGB
        }
        val textFooterPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.TEXT_FOOTER_ARGB
        }
        val textSecondaryPaint = Paint().apply {
            isAntiAlias = true
            color = LyricsShareCardSpec.TEXT_SECONDARY_ARGB
        }

        canvas.drawRect(Rect.makeWH(width, height.toFloat()), backgroundPaint)

        val paperX = LyricsShareCardSpec.OUTER_PADDING_PX.toFloat()
        val paperY = LyricsShareCardSpec.OUTER_PADDING_PX.toFloat()
        val paperWidth = width - LyricsShareCardSpec.OUTER_PADDING_PX * 2f
        val paperHeight = height.toFloat() - LyricsShareCardSpec.OUTER_PADDING_PX * 2f - LyricsShareCardSpec.SHADOW_OFFSET_PX
        val radius = LyricsShareCardSpec.PAPER_RADIUS_PX.toFloat()
        canvas.drawRRect(
            RRect.makeXYWH(
                paperX,
                paperY + LyricsShareCardSpec.SHADOW_OFFSET_PX,
                paperWidth,
                paperHeight,
                radius,
                radius,
            ),
            shadowPaint,
        )
        canvas.drawRRect(
            RRect.makeXYWH(
                paperX,
                paperY,
                paperWidth,
                paperHeight,
                radius,
                radius,
            ),
            paperPaint,
        )
        canvas.drawRRect(
            RRect.makeXYWH(
                paperX + 40f,
                paperY - 8f,
                LyricsShareCardSpec.TAPE_WIDTH_PX.toFloat(),
                LyricsShareCardSpec.TAPE_HEIGHT_PX.toFloat(),
                10f,
                10f,
            ),
            tapePaint,
        )

        val artworkX = paperX + LyricsShareCardSpec.PAPER_PADDING_HORIZONTAL_PX
        val artworkY = paperY + LyricsShareCardSpec.PAPER_PADDING_TOP_PX
        val artworkRect = Rect.makeXYWH(
            artworkX,
            artworkY,
            LyricsShareCardSpec.ARTWORK_SIZE_PX.toFloat(),
            LyricsShareCardSpec.ARTWORK_SIZE_PX.toFloat(),
        )
        if (artworkImage != null) {
            canvas.drawImageRect(artworkImage, artworkRect)
        } else {
            canvas.drawRRect(
                RRect.makeXYWH(
                    artworkX,
                    artworkY,
                    LyricsShareCardSpec.ARTWORK_SIZE_PX.toFloat(),
                    LyricsShareCardSpec.ARTWORK_SIZE_PX.toFloat(),
                    24f,
                    24f,
                ),
                placeholderPaint,
            )
        }

        val textX = artworkX
        var cursorY = artworkY + LyricsShareCardSpec.ARTWORK_SIZE_PX + LyricsShareCardSpec.LYRICS_TOP_GAP_PX + fittedLyrics.fontSizePx
        fittedLyrics.lines.forEach { line ->
            canvas.drawString(line, textX, cursorY, fittedLyrics.font, textPrimaryPaint)
            cursorY += fittedLyrics.lineHeight
        }
        cursorY += LyricsShareCardSpec.FOOTER_TOP_GAP_PX - fittedLyrics.fontSizePx
        canvas.drawString(footerLine, textX, cursorY + LyricsShareCardSpec.TITLE_FONT_SIZE_PX, titleFont, textFooterPaint)
        cursorY += titleLineHeight

        val brandText = LyricsShareCardSpec.BRAND_TEXT
        val brandBounds = brandFont.measureText(brandText)
        val brandWidth = brandBounds.right - brandBounds.left
        val brandX = paperX + (paperWidth - brandWidth) / 2f
        val brandY = paperY + paperHeight - LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX.toFloat()
        canvas.drawString(brandText, brandX, brandY, brandFont, textSecondaryPaint)

        return encodeSkiaSurface(surface)
    }

    private suspend fun renderArtworkTintLyricsShareImage(
        model: LyricsShareCardModel,
        artworkImage: Image?,
        importedFontPath: String?,
    ): ByteArray {
        val width = LyricsShareArtworkTintSpec.LAYOUT_WIDTH_PX.toFloat()
        val contentWidth = width - LyricsShareArtworkTintSpec.OUTER_PADDING_PX * 2f
        val footerText = resolveUiText(buildLyricsShareTitleArtistLine(model.title, model.artistName), AppLanguageRuntime.effectiveLanguage.value)

        val lyricsTypeface = resolveSkiaLyricsShareTypeface(
            text = model.lyricsLines.joinToString(separator = "\n"),
            style = FontStyle.BOLD,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val footerTypeface = resolveSkiaLyricsShareTypeface(
            text = footerText,
            style = FontStyle.BOLD,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val brandTypeface = resolveSkiaLyricsShareTypeface(
            text = LyricsShareCardSpec.BRAND_TEXT,
            style = FontStyle.NORMAL,
            requestedFontKey = model.fontKey,
            importedFontPath = importedFontPath,
        )
        val titleFont = Font(footerTypeface, LyricsShareArtworkTintSpec.TITLE_FONT_SIZE_PX)
        val brandFont = Font(brandTypeface, LyricsShareArtworkTintSpec.BRAND_FONT_SIZE_PX)
        val footerLine = fitSkiaSingleLineWithEllipsis(
            text = footerText,
            font = titleFont,
            maxWidth = contentWidth,
        )
        val titleLineHeight = LyricsShareArtworkTintSpec.TITLE_FONT_SIZE_PX + 12f
        val fixedHeight =
            LyricsShareArtworkTintSpec.OUTER_PADDING_PX +
                LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX +
                LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX +
                titleLineHeight +
                LyricsShareArtworkTintSpec.BRAND_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.BRAND_FONT_SIZE_PX +
                LyricsShareArtworkTintSpec.OUTER_PADDING_PX
        val fittedLyrics = fitSkiaLyricsLayout(
            lines = model.lyricsLines,
            baseFontSizePx = LyricsShareArtworkTintSpec.LYRICS_FONT_SIZE_PX,
            baseLineGapPx = LyricsShareArtworkTintSpec.LYRICS_IOS_LINE_GAP_PX,
            maxWidth = contentWidth,
            maxBlockHeight = LyricsShareArtworkTintSpec.LAYOUT_MAX_HEIGHT_PX - fixedHeight,
            fixedHeight = fixedHeight,
            minFontScale = LyricsShareArtworkTintSpec.LYRICS_MIN_FONT_SCALE,
            shrinkStep = LyricsShareArtworkTintSpec.LYRICS_FONT_SHRINK_STEP,
            typeface = lyricsTypeface,
        )
        val contentHeight =
            LyricsShareArtworkTintSpec.OUTER_PADDING_PX +
                LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX +
            LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX +
                LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX +
                fittedLyrics.blockHeight +
                LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX +
                titleLineHeight +
                LyricsShareArtworkTintSpec.BRAND_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.BRAND_FONT_SIZE_PX +
                LyricsShareArtworkTintSpec.OUTER_PADDING_PX
        val height = contentHeight
            .toInt()
            .coerceIn(LyricsShareArtworkTintSpec.LAYOUT_MIN_HEIGHT_PX, LyricsShareArtworkTintSpec.LAYOUT_MAX_HEIGHT_PX)

        return prepareSkiaLyricsShareBackground(
            artworkImage = artworkImage,
            overrideBaseColorArgb = model.artworkBackgroundPalette?.baseColorArgb,
        ).use { preparedBackground ->
            makeScaledSkiaLyricsShareSurface(
                width = width.toInt(),
                height = height,
                scale = LyricsShareArtworkTintSpec.OUTPUT_SCALE,
            ).use { surface ->
                val canvas = surface.canvas
                val outputScale = LyricsShareArtworkTintSpec.OUTPUT_SCALE.toFloat()
                // Draw background in unscaled 1:1 physical output pixels so SkSL/tile dithering stays 1:1.
                drawSkiaLyricsShareBlurredBackground(
                    canvas = canvas,
                    outputWidth = width * outputScale,
                    outputHeight = height * outputScale,
                    prepared = preparedBackground,
                )

                canvas.save()
                canvas.scale(outputScale, outputScale)
                try {
                    Paint().apply {
                        isAntiAlias = true
                        color = LyricsShareArtworkTintSpec.PLACEHOLDER_ARGB
                    }.use { placeholderPaint ->
                        Paint().apply {
                            isAntiAlias = true
                            color = LyricsShareArtworkTintSpec.TEXT_PRIMARY_ARGB
                        }.use { textPrimaryPaint ->
                            Paint().apply {
                                isAntiAlias = true
                                color = LyricsShareArtworkTintSpec.TEXT_FOOTER_ARGB
                            }.use { textFooterPaint ->
                                Paint().apply {
                                    isAntiAlias = true
                                    color = LyricsShareArtworkTintSpec.TEXT_SECONDARY_ARGB
                                }.use { textSecondaryPaint ->
                                    val artworkX = LyricsShareArtworkTintSpec.OUTER_PADDING_PX.toFloat()
                                    val artworkY = LyricsShareArtworkTintSpec.OUTER_PADDING_PX + LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX.toFloat()
                                    val artworkRect = Rect.makeXYWH(
                                        artworkX,
                                        artworkY,
                                        LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX.toFloat(),
                                        LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX.toFloat(),
                                    )
                                    if (artworkImage != null) {
                                        canvas.drawImageRect(artworkImage, artworkRect)
                                    } else {
                                        canvas.drawRRect(
                                            RRect.makeXYWH(
                                                artworkX,
                                                artworkY,
                                                LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX.toFloat(),
                                                LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX.toFloat(),
                                                LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                                                LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                                            ),
                                            placeholderPaint,
                                        )
                                    }

                                    val textX = artworkX
                                    var cursorY = artworkY + LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX + LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX + fittedLyrics.fontSizePx
                                    fittedLyrics.lines.forEach { line ->
                                        canvas.drawString(line, textX, cursorY, fittedLyrics.font, textPrimaryPaint)
                                        cursorY += fittedLyrics.lineHeight
                                    }
                                    cursorY += LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX - fittedLyrics.fontSizePx
                                    canvas.drawString(footerLine, textX, cursorY + LyricsShareArtworkTintSpec.TITLE_FONT_SIZE_PX, titleFont, textFooterPaint)
                                    cursorY += titleLineHeight

                                    val brandText = LyricsShareCardSpec.BRAND_TEXT
                                    val brandBounds = brandFont.measureText(brandText)
                                    val brandWidth = brandBounds.right - brandBounds.left
                                    val brandX = (width - brandWidth) / 2f
                                    val brandY = height - LyricsShareArtworkTintSpec.OUTER_PADDING_PX.toFloat()
                                    canvas.drawString(brandText, brandX, brandY, brandFont, textSecondaryPaint)
                                }
                            }
                        }
                    }
                } finally {
                    canvas.restore()
                }
                encodeSkiaSurface(surface)
            }
        }
    }
}

internal fun listSkiaLyricsShareFontFamilyNames(
    fontMgr: FontMgr = FontMgr.default,
): List<String> {
    return (0 until fontMgr.familiesCount)
        .mapNotNull { index -> fontMgr.getFamilyName(index).trim().takeIf { it.isNotEmpty() } }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }
}

internal fun resolveSkiaLyricsShareTypeface(
    text: String,
    style: FontStyle,
    requestedFontKey: String?,
    importedFontPath: String? = null,
    fontMgr: FontMgr = FontMgr.default,
): Typeface? {
    val importedTypeface = importedFontPath
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { path -> fontMgr.makeFromFile(path) }
    val requestedFamily = requestedFontKey?.trim()?.takeIf { it.isNotEmpty() }
    val codePoint = preferredSkiaLyricsShareCodePoint(text)

    val requestedTypeface = when {
        requestedFamily == null -> null
        codePoint != null ->
            fontMgr.matchFamilyStyleCharacter(
                familyName = requestedFamily,
                style = style,
                bcp47 = skiaLyricsShareLanguageHints,
                character = codePoint,
            ) ?: fontMgr.matchFamilyStyle(requestedFamily, style)

        else -> fontMgr.matchFamilyStyle(requestedFamily, style)
    }

    val fallbackTypeface = when {
        codePoint != null ->
            fontMgr.matchFamiliesStyleCharacter(
                families = skiaLyricsShareFallbackFontFamilies,
                style = style,
                bcp47 = skiaLyricsShareLanguageHints,
                character = codePoint,
            ) ?: fontMgr.matchFamiliesStyle(skiaLyricsShareFallbackFontFamilies, style)

        else -> fontMgr.matchFamiliesStyle(skiaLyricsShareFallbackFontFamilies, style)
    }

    val defaultTypeface = when {
        codePoint != null ->
            fontMgr.matchFamilyStyleCharacter(
                familyName = null,
                style = style,
                bcp47 = skiaLyricsShareLanguageHints,
                character = codePoint,
            ) ?: fontMgr.matchFamilyStyle(null, style)

        else -> fontMgr.matchFamilyStyle(null, style)
    }

    return importedTypeface ?: requestedTypeface ?: fallbackTypeface ?: defaultTypeface
}

private data class SkiaFittedLyricsLayout(
    val font: Font,
    val fontSizePx: Float,
    val lineHeight: Float,
    val lines: List<String>,
    val blockHeight: Float,
)

private fun fitSkiaLyricsLayout(
    lines: List<String>,
    baseFontSizePx: Float,
    baseLineGapPx: Float,
    maxWidth: Float,
    maxBlockHeight: Float,
    fixedHeight: Float,
    minFontScale: Float,
    shrinkStep: Float,
    typeface: Typeface?,
): SkiaFittedLyricsLayout {
    var fontSizePx = baseFontSizePx
    var lineGapPx = baseLineGapPx
    val minFontSizePx = (baseFontSizePx * minFontScale).coerceAtLeast(1f)
    while (true) {
        val font = Font(typeface, fontSizePx)
        val wrappedLines = wrapSkiaLyricsShareLines(
            lines = lines,
            font = font,
            maxWidth = maxWidth,
        )
        val lineHeight = fontSizePx + lineGapPx
        val blockHeight = max(1, wrappedLines.size) * lineHeight
        if (blockHeight <= maxBlockHeight || fixedHeight + blockHeight <= fixedHeight || fontSizePx <= minFontSizePx) {
            return SkiaFittedLyricsLayout(
                font = font,
                fontSizePx = fontSizePx,
                lineHeight = lineHeight,
                lines = wrappedLines,
                blockHeight = blockHeight,
            )
        }
        val nextFontSizePx = (fontSizePx * shrinkStep).coerceAtLeast(minFontSizePx)
        if (nextFontSizePx == fontSizePx) {
            return SkiaFittedLyricsLayout(
                font = font,
                fontSizePx = fontSizePx,
                lineHeight = lineHeight,
                lines = wrappedLines,
                blockHeight = blockHeight,
            )
        }
        fontSizePx = nextFontSizePx
        lineGapPx = (lineGapPx * shrinkStep).coerceAtLeast(0f)
    }
}

internal fun wrapSkiaLyricsShareLines(
    lines: List<String>,
    font: Font,
    maxWidth: Float,
): List<String> {
    return lines.flatMap { line ->
        wrapSingleSkiaLyricsShareLine(
            text = line,
            font = font,
            maxWidth = maxWidth,
        )
    }
}

internal fun fitSkiaSingleLineWithEllipsis(
    text: String,
    font: Font,
    maxWidth: Float,
): String {
    val normalized = text.trim().ifBlank { " " }
    if (measureSkiaTextWidth(font, normalized) <= maxWidth) return normalized
    val ellipsis = "…"
    if (measureSkiaTextWidth(font, ellipsis) >= maxWidth) return ellipsis

    val tokens = tokenizeSkiaLyricsShareLine(normalized)
    val builder = StringBuilder()
    var best = ellipsis
    for (token in tokens) {
        builder.append(token.text)
        val candidate = builder.toString().trimEnd()
        if (candidate.isEmpty()) continue
        val candidateWithEllipsis = candidate + ellipsis
        if (measureSkiaTextWidth(font, candidateWithEllipsis) <= maxWidth) {
            best = candidateWithEllipsis
            continue
        }
        if (token.kind == SkiaLyricsShareTokenKind.WORD) {
            val fallback = fitSkiaWordTokenWithEllipsis(candidate, font, maxWidth)
            if (fallback != null) best = fallback
        }
        break
    }
    return best
}

internal fun tokenizeSkiaLyricsShareLine(
    text: String,
): List<SkiaLyricsShareToken> {
    if (text.isEmpty()) return emptyList()
    val result = mutableListOf<SkiaLyricsShareToken>()
    val buffer = StringBuilder()
    var bufferKind: SkiaLyricsShareTokenKind? = null

    fun flushBuffer() {
        if (buffer.isEmpty()) return
        result += SkiaLyricsShareToken(buffer.toString(), checkNotNull(bufferKind))
        buffer.setLength(0)
        bufferKind = null
    }

    text.forEach { char ->
        val kind = classifySkiaLyricsShareChar(char)
        when (kind) {
            SkiaLyricsShareTokenKind.WORD -> {
                if (bufferKind == SkiaLyricsShareTokenKind.WORD) {
                    buffer.append(char)
                } else {
                    flushBuffer()
                    bufferKind = SkiaLyricsShareTokenKind.WORD
                    buffer.append(char)
                }
            }

            SkiaLyricsShareTokenKind.WHITESPACE,
            SkiaLyricsShareTokenKind.CJK,
            SkiaLyricsShareTokenKind.OTHER -> {
                flushBuffer()
                result += SkiaLyricsShareToken(char.toString(), kind)
            }
        }
    }
    flushBuffer()
    return result
}

internal fun wrapSingleSkiaLyricsShareLine(
    text: String,
    font: Font,
    maxWidth: Float,
): List<String> {
    val normalized = text.trim().ifBlank { " " }
    if (measureSkiaTextWidth(font, normalized) <= maxWidth) return listOf(normalized)

    val tokens = tokenizeSkiaLyricsShareLine(normalized)
    val lines = mutableListOf<String>()
    val current = StringBuilder()

    fun appendCurrentLine() {
        if (current.isEmpty()) return
        lines += current.toString().trimEnd()
        current.setLength(0)
    }

    fun appendToken(tokenText: String) {
        current.append(tokenText)
    }

    fun canAppend(tokenText: String): Boolean {
        val candidate = current.toString() + tokenText
        return measureSkiaTextWidth(font, candidate) <= maxWidth
    }

    tokens.forEach { token ->
        when (token.kind) {
            SkiaLyricsShareTokenKind.WHITESPACE -> {
                if (current.isNotEmpty() && canAppend(token.text)) {
                    appendToken(token.text)
                } else if (current.isNotEmpty()) {
                    appendCurrentLine()
                }
            }

            SkiaLyricsShareTokenKind.WORD -> {
                when {
                    current.isEmpty() && measureSkiaTextWidth(font, token.text) <= maxWidth -> appendToken(token.text)
                    current.isNotEmpty() && canAppend(token.text) -> appendToken(token.text)
                    measureSkiaTextWidth(font, token.text) <= maxWidth -> {
                        appendCurrentLine()
                        appendToken(token.text)
                    }

                    else -> {
                        appendCurrentLine()
                        val splitWordLines = wrapOversizedSkiaWordToken(token.text, font, maxWidth)
                        if (splitWordLines.isNotEmpty()) {
                            lines += splitWordLines.dropLast(1)
                            current.append(splitWordLines.last())
                        }
                    }
                }
            }

            SkiaLyricsShareTokenKind.CJK,
            SkiaLyricsShareTokenKind.OTHER -> {
                when {
                    current.isEmpty() -> appendToken(token.text)
                    canAppend(token.text) -> appendToken(token.text)
                    else -> {
                        appendCurrentLine()
                        appendToken(token.text)
                    }
                }
            }
        }
    }

    appendCurrentLine()
    return lines.ifEmpty { listOf(" ") }
}

private fun wrapOversizedSkiaWordToken(
    word: String,
    font: Font,
    maxWidth: Float,
): List<String> {
    val lines = mutableListOf<String>()
    val current = StringBuilder()
    word.forEach { char ->
        val candidate = current.toString() + char
        if (current.isNotEmpty() && measureSkiaTextWidth(font, candidate) > maxWidth) {
            lines += current.toString()
            current.setLength(0)
        }
        current.append(char)
    }
    if (current.isNotEmpty()) {
        lines += current.toString()
    }
    return lines.ifEmpty { listOf(word) }
}

private fun fitSkiaWordTokenWithEllipsis(
    text: String,
    font: Font,
    maxWidth: Float,
): String? {
    val ellipsis = "…"
    if (measureSkiaTextWidth(font, ellipsis) >= maxWidth) return ellipsis
    val chars = text.trimEnd().toCharArray()
    for (index in chars.indices.reversed()) {
        val candidate = chars.concatToString(0, index + 1).trimEnd() + ellipsis
        if (candidate != ellipsis && measureSkiaTextWidth(font, candidate) <= maxWidth) {
            return candidate
        }
    }
    return ellipsis
}

private fun measureSkiaTextWidth(
    font: Font,
    text: String,
): Float {
    val bounds = font.measureText(text)
    return bounds.right - bounds.left
}

private fun classifySkiaLyricsShareChar(
    char: Char,
): SkiaLyricsShareTokenKind {
    return when {
        char.isWhitespace() -> SkiaLyricsShareTokenKind.WHITESPACE
        char.isAsciiWordChar() -> SkiaLyricsShareTokenKind.WORD
        char.isCjkChar() -> SkiaLyricsShareTokenKind.CJK
        else -> SkiaLyricsShareTokenKind.OTHER
    }
}

private fun Char.isAsciiWordChar(): Boolean {
    return this.isLetterOrDigit() && this.code <= 0x7F || this == '\'' || this == '-'
}

private fun Char.isCjkChar(): Boolean {
    val code = this.code
    return code in 0x4E00..0x9FFF ||
        code in 0x3400..0x4DBF ||
        code in 0x3040..0x30FF ||
        code in 0xAC00..0xD7AF
}

internal data class SkiaLyricsShareToken(
    val text: String,
    val kind: SkiaLyricsShareTokenKind,
)

internal enum class SkiaLyricsShareTokenKind {
    WORD,
    WHITESPACE,
    CJK,
    OTHER,
}

private fun preferredSkiaLyricsShareCodePoint(text: String): Int? {
    val trimmed = text.trim()
    val nonAscii = trimmed.firstOrNull { !it.isWhitespace() && it.code > 0x7F }
    return nonAscii?.code ?: trimmed.firstOrNull { !it.isWhitespace() }?.code
}

private fun makeSkiaLyricsShareGradient(
    colors: IntArray,
    positions: FloatArray? = null,
): Gradient = Gradient(
    colors = Gradient.Colors(
        colors = Array(colors.size) { Color4f(colors[it]) },
        positions = positions,
        tileMode = FilterTileMode.CLAMP,
    ),
    // Preserve the premultiplied interpolation of the previous GradientStyle.DEFAULT.
    interpolation = Gradient.Interpolation(inPremul = Gradient.Interpolation.InPremul.YES),
)

private data class PreparedSkiaLyricsShareBackground(
    val spec: PlayerArtworkBackgroundSpec,
    val blurredF16Image: Image?,
    val blurredArgbImage: Image?,
) : AutoCloseable {
    override fun close() {
        blurredF16Image?.close()
        blurredArgbImage?.close()
    }
}

private object SharedSkiaLyricsShareBackgroundShaders {
    val compositeEffect: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(SKIA_LYRICS_SHARE_SINGLE_PASS_SKSL) }.getOrNull()
    }
    val ditherShader: Shader? by lazy {
        runCatching {
            RuntimeEffect.makeForShader(SKIA_LYRICS_SHARE_DITHER_SKSL).use { effect ->
                effect.makeShader(uniforms = null, children = null, localMatrix = null)
            }
        }.getOrNull()
    }
    val ditherTileImage: Image by lazy {
        val size = PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
        val pixels = generatePlaybackBackgroundDitherTilePixels(size)
        val rgbaBytes = ByteArray(size * size * 4)
        var byteIndex = 0
        for (i in 0 until size * size) {
            val argb = pixels[i]
            rgbaBytes[byteIndex] = ((argb ushr 16) and 0xFF).toByte()
            rgbaBytes[byteIndex + 1] = ((argb ushr 8) and 0xFF).toByte()
            rgbaBytes[byteIndex + 2] = (argb and 0xFF).toByte()
            rgbaBytes[byteIndex + 3] = ((argb ushr 24) and 0xFF).toByte()
            byteIndex += 4
        }
        val info = ImageInfo(size, size, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
        Image.makeRaster(info, rgbaBytes, size * 4)
    }
}

private fun prepareSkiaLyricsShareBackground(
    artworkImage: Image?,
    overrideBaseColorArgb: Int?,
): PreparedSkiaLyricsShareBackground {
    if (artworkImage == null || artworkImage.width <= 0 || artworkImage.height <= 0) {
        return PreparedSkiaLyricsShareBackground(
            spec = deriveLyricsShareArtworkBackgroundSpec(
                sourcePixels = IntArray(0),
                sourceWidth = 0,
                sourceHeight = 0,
                overrideBaseColorArgb = overrideBaseColorArgb,
            ),
            blurredF16Image = null,
            blurredArgbImage = null,
        )
    }

    runCatching {
        prepareSkiaLyricsShareF16Background(artworkImage, overrideBaseColorArgb)
    }.getOrNull()?.let { return it }

    runCatching {
        prepareSkiaLyricsShareCpuFallbackBackground(artworkImage, overrideBaseColorArgb)
    }.getOrNull()?.let { return it }

    return PreparedSkiaLyricsShareBackground(
        spec = deriveLyricsShareArtworkBackgroundSpec(
            sourcePixels = IntArray(0),
            sourceWidth = 0,
            sourceHeight = 0,
            overrideBaseColorArgb = overrideBaseColorArgb,
        ),
        blurredF16Image = null,
        blurredArgbImage = null,
    )
}

private fun prepareSkiaLyricsShareF16Background(
    artworkImage: Image,
    overrideBaseColorArgb: Int?,
): PreparedSkiaLyricsShareBackground? {
    val srcWidth = artworkImage.width
    val srcHeight = artworkImage.height
    if (srcWidth <= 0 || srcHeight <= 0) return null
    val longest = max(srcWidth, srcHeight)
    val scale = if (longest <= SKIA_LYRICS_SHARE_BLUR_SIZE_PX) {
        1f
    } else {
        SKIA_LYRICS_SHARE_BLUR_SIZE_PX.toFloat() / longest.toFloat()
    }
    val targetWidth = (srcWidth * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (srcHeight * scale).roundToInt().coerceAtLeast(1)

    return Bitmap().use { scaledBitmap ->
        if (!scaledBitmap.allocN32Pixels(targetWidth, targetHeight)) return null
        Canvas(scaledBitmap).use { canvas ->
            canvas.drawImageRect(
                image = artworkImage,
                src = Rect.makeWH(srcWidth.toFloat(), srcHeight.toFloat()),
                dst = Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
                samplingMode = SamplingMode.MITCHELL,
                paint = null,
                strict = true,
            )
        }
        scaledBitmap.setImmutable()
        Image.makeFromBitmap(scaledBitmap).use { scaledImage ->
            val sourcePixels = extractStraightArgbPixels(scaledImage, targetWidth, targetHeight) ?: return null
            val sigma = (max(targetWidth, targetHeight) * DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION)
                .coerceIn(4f, 32f)
            val f16Info = ImageInfo(targetWidth, targetHeight, ColorType.RGBA_F16, ColorAlphaType.PREMUL)
            val f16Image = Surface.makeRaster(f16Info).use { f16Surface ->
                ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blurFilter ->
                    Paint().use { paint ->
                        paint.imageFilter = blurFilter
                        f16Surface.canvas.drawImage(scaledImage, 0f, 0f, paint)
                    }
                }
                f16Surface.makeImageSnapshot()
            }
            val blurredPixels = extractStraightArgbPixels(f16Image, targetWidth, targetHeight)
            if (blurredPixels == null) {
                f16Image.close()
                return null
            }
            val spec = deriveLyricsShareArtworkBackgroundSpec(
                sourcePixels = sourcePixels,
                sourceWidth = targetWidth,
                sourceHeight = targetHeight,
                blurredPixels = blurredPixels,
                blurredWidth = targetWidth,
                blurredHeight = targetHeight,
                overrideBaseColorArgb = overrideBaseColorArgb,
            )
            PreparedSkiaLyricsShareBackground(
                spec = spec,
                blurredF16Image = f16Image,
                blurredArgbImage = null,
            )
        }
    }
}

private fun prepareSkiaLyricsShareCpuFallbackBackground(
    artworkImage: Image,
    overrideBaseColorArgb: Int?,
): PreparedSkiaLyricsShareBackground? {
    val srcWidth = artworkImage.width
    val srcHeight = artworkImage.height
    if (srcWidth <= 0 || srcHeight <= 0) return null
    val longest = max(srcWidth, srcHeight)
    val scale = if (longest <= SKIA_LYRICS_SHARE_BLUR_SIZE_PX) {
        1f
    } else {
        SKIA_LYRICS_SHARE_BLUR_SIZE_PX.toFloat() / longest.toFloat()
    }
    val targetWidth = (srcWidth * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (srcHeight * scale).roundToInt().coerceAtLeast(1)

    val sourcePixels = Bitmap().use { scaledBitmap ->
        if (!scaledBitmap.allocN32Pixels(targetWidth, targetHeight)) return null
        Canvas(scaledBitmap).use { canvas ->
            canvas.drawImageRect(
                artworkImage,
                Rect.makeWH(srcWidth.toFloat(), srcHeight.toFloat()),
                Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
            )
        }
        scaledBitmap.setImmutable()
        Image.makeFromBitmap(scaledBitmap).use { scaledImage ->
            extractStraightArgbPixels(scaledImage, targetWidth, targetHeight)
        }
    } ?: return null

    val radius = resolveArtworkBlurRadius(targetWidth, targetHeight)
    val blurredPixels = blurArgbPixelsClampToEdge(sourcePixels, targetWidth, targetHeight, radius)
    val spec = deriveLyricsShareArtworkBackgroundSpec(
        sourcePixels = sourcePixels,
        sourceWidth = targetWidth,
        sourceHeight = targetHeight,
        blurredPixels = blurredPixels,
        blurredWidth = targetWidth,
        blurredHeight = targetHeight,
        overrideBaseColorArgb = overrideBaseColorArgb,
    )
    val rgbaBytes = ByteArray(targetWidth * targetHeight * 4)
    var byteIndex = 0
    for (i in blurredPixels.indices) {
        val argb = blurredPixels[i]
        rgbaBytes[byteIndex] = ((argb ushr 16) and 0xFF).toByte()
        rgbaBytes[byteIndex + 1] = ((argb ushr 8) and 0xFF).toByte()
        rgbaBytes[byteIndex + 2] = (argb and 0xFF).toByte()
        rgbaBytes[byteIndex + 3] = ((argb ushr 24) and 0xFF).toByte()
        byteIndex += 4
    }
    val blurredImage = Image.makeRaster(
        ImageInfo(targetWidth, targetHeight, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL),
        rgbaBytes,
        targetWidth * 4,
    )
    return PreparedSkiaLyricsShareBackground(
        spec = spec,
        blurredF16Image = null,
        blurredArgbImage = blurredImage,
    )
}

private fun extractStraightArgbPixels(
    image: Image,
    width: Int,
    height: Int,
): IntArray? {
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
    val bytes = Bitmap().use { bitmap ->
        if (!bitmap.allocPixels(info)) return null
        if (!image.readPixels(bitmap)) return null
        bitmap.readPixels(info, width * 4, 0, 0) ?: return null
    }
    val pixels = IntArray(width * height)
    var byteIndex = 0
    for (i in pixels.indices) {
        val r = bytes[byteIndex].toInt() and 0xFF
        val g = bytes[byteIndex + 1].toInt() and 0xFF
        val b = bytes[byteIndex + 2].toInt() and 0xFF
        val a = bytes[byteIndex + 3].toInt() and 0xFF
        pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        byteIndex += 4
    }
    return pixels
}

private fun drawSkiaLyricsShareBlurredBackground(
    canvas: Canvas,
    outputWidth: Float,
    outputHeight: Float,
    prepared: PreparedSkiaLyricsShareBackground,
) {
    val spec = prepared.spec
    val f16Image = prepared.blurredF16Image
    if (f16Image != null) {
        if (drawSkiaLyricsShareSinglePass(canvas, outputWidth, outputHeight, f16Image, spec)) {
            return
        }
    }

    val rect = Rect.makeWH(outputWidth, outputHeight)
    Paint().apply {
        isAntiAlias = true
        color = spec.baseColorArgb
    }.use { basePaint ->
        canvas.drawRect(rect, basePaint)
    }

    val fallbackImage = prepared.blurredF16Image ?: prepared.blurredArgbImage
    if (fallbackImage != null) {
        val imgWidth = fallbackImage.width.toFloat()
        val imgHeight = fallbackImage.height.toFloat()
        if (imgWidth > 0f && imgHeight > 0f) {
            val totalScale = max(outputWidth / imgWidth, outputHeight / imgHeight) * SKIA_LYRICS_SHARE_ARTWORK_SCALE
            val scaledW = imgWidth * totalScale
            val scaledH = imgHeight * totalScale
            val left = (outputWidth - scaledW) * 0.5f
            val top = (outputHeight - scaledH) * 0.5f
            Paint().apply {
                isAntiAlias = true
                alpha = (spec.coverAlpha * 255f).roundToInt().coerceIn(0, 255)
            }.use { coverPaint ->
                canvas.drawImageRect(
                    image = fallbackImage,
                    src = Rect.makeWH(imgWidth, imgHeight),
                    dst = Rect.makeXYWH(left, top, scaledW, scaledH),
                    samplingMode = SamplingMode.LINEAR,
                    paint = coverPaint,
                    strict = true,
                )
            }
        }
    } else {
        val radius = max(outputWidth, outputHeight)
        Shader.makeRadialGradient(
            Point(outputWidth * 0.16f, outputHeight * 0.70f),
            radius * 0.80f,
            makeSkiaLyricsShareGradient(
                colors = intArrayOf(argbWithAlpha(spec.fallbackPrimaryArgb, 0.42f), 0x00000000),
            ),
        ).use { primaryShader ->
            Paint().apply {
                isAntiAlias = true
                shader = primaryShader
            }.use { paint ->
                canvas.drawRect(rect, paint)
            }
        }
        Shader.makeRadialGradient(
            Point(outputWidth * 0.88f, outputHeight * 0.22f),
            radius * 0.72f,
            makeSkiaLyricsShareGradient(
                colors = intArrayOf(argbWithAlpha(spec.fallbackSecondaryArgb, 0.34f), 0x00000000),
            ),
        ).use { secondaryShader ->
            Paint().apply {
                isAntiAlias = true
                shader = secondaryShader
            }.use { paint ->
                canvas.drawRect(rect, paint)
            }
        }
    }

    Paint().apply {
        isAntiAlias = true
        color = argbWithAlpha(0xFF000000.toInt(), spec.uniformScrimAlpha)
    }.use { uniformScrimPaint ->
        canvas.drawRect(rect, uniformScrimPaint)
    }

    val upperMidScrim = spec.topScrimAlpha + (spec.middleScrimAlpha - spec.topScrimAlpha) * 0.56f
    val smoothMidScrim = spec.middleScrimAlpha + (spec.bottomScrimAlpha - spec.middleScrimAlpha) * 0.06f
    val lowerMidScrim = spec.middleScrimAlpha + (spec.bottomScrimAlpha - spec.middleScrimAlpha) * 0.52f
    Shader.makeLinearGradient(
        Point(0f, 0f),
        Point(0f, outputHeight),
        makeSkiaLyricsShareGradient(
            colors = intArrayOf(
                argbWithAlpha(0xFF000000.toInt(), spec.topScrimAlpha),
                argbWithAlpha(0xFF000000.toInt(), upperMidScrim),
                argbWithAlpha(0xFF000000.toInt(), smoothMidScrim),
                argbWithAlpha(0xFF000000.toInt(), lowerMidScrim),
                argbWithAlpha(0xFF000000.toInt(), spec.bottomScrimAlpha),
            ),
            positions = floatArrayOf(0f, 0.28f, 0.52f, 0.76f, 1f),
        ),
    ).use { verticalScrimShader ->
        Paint().apply {
            isAntiAlias = true
            isDither = true
            shader = verticalScrimShader
        }.use { verticalScrimPaint ->
            canvas.drawRect(rect, verticalScrimPaint)
        }
    }

    val ditherShader = SharedSkiaLyricsShareBackgroundShaders.ditherShader
    if (ditherShader != null) {
        Paint().apply {
            shader = ditherShader
        }.use { ditherPaint ->
            canvas.drawRect(rect, ditherPaint)
        }
    } else {
        SharedSkiaLyricsShareBackgroundShaders.ditherTileImage.makeShader(
            tmx = FilterTileMode.REPEAT,
            tmy = FilterTileMode.REPEAT,
            sampling = SamplingMode.DEFAULT,
            localMatrix = null,
        ).use { tileShader ->
            Paint().apply {
                shader = tileShader
            }.use { tilePaint ->
                canvas.drawRect(rect, tilePaint)
            }
        }
    }
}

private fun drawSkiaLyricsShareSinglePass(
    canvas: Canvas,
    outputWidth: Float,
    outputHeight: Float,
    f16Image: Image,
    spec: PlayerArtworkBackgroundSpec,
): Boolean {
    val effect = SharedSkiaLyricsShareBackgroundShaders.compositeEffect ?: return false
    val imgWidth = f16Image.width.toFloat()
    val imgHeight = f16Image.height.toFloat()
    if (outputWidth <= 0f || outputHeight <= 0f || imgWidth <= 0f || imgHeight <= 0f) return false

    return runCatching {
        val totalScale = max(outputWidth / imgWidth, outputHeight / imgHeight) * SKIA_LYRICS_SHARE_ARTWORK_SCALE
        val tx = (outputWidth - imgWidth * totalScale) * 0.5f
        val ty = (outputHeight - imgHeight * totalScale) * 0.5f
        val localMatrix = Matrix33.makeTranslate(tx, ty).makeConcat(Matrix33.makeScale(totalScale, totalScale))

        val baseR = ((spec.baseColorArgb ushr 16) and 0xFF) / 255f
        val baseG = ((spec.baseColorArgb ushr 8) and 0xFF) / 255f
        val baseB = (spec.baseColorArgb and 0xFF) / 255f
        val uniformBytes = ByteBuffer.allocate(10 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(outputWidth)
            putFloat(outputHeight)
            putFloat(baseR)
            putFloat(baseG)
            putFloat(baseB)
            putFloat(spec.coverAlpha)
            putFloat(spec.uniformScrimAlpha)
            putFloat(spec.topScrimAlpha)
            putFloat(spec.middleScrimAlpha)
            putFloat(spec.bottomScrimAlpha)
        }.array()

        Data.makeFromBytes(uniformBytes).use { uniformData ->
            f16Image.makeShader(
                tmx = FilterTileMode.CLAMP,
                tmy = FilterTileMode.CLAMP,
                sampling = SamplingMode.LINEAR,
                localMatrix = localMatrix,
            ).use { coverShader ->
                effect.makeShader(
                    uniforms = uniformData,
                    children = arrayOf(coverShader),
                    localMatrix = null,
                ).use { compositeShader ->
                    Paint().use { paint ->
                        paint.shader = compositeShader
                        canvas.drawRect(Rect.makeWH(outputWidth, outputHeight), paint)
                    }
                }
            }
        }
        true
    }.getOrDefault(false)
}

private const val SKIA_LYRICS_SHARE_BLUR_SIZE_PX: Int = 384
private const val SKIA_LYRICS_SHARE_ARTWORK_SCALE: Float = 1.08f

private const val SKIA_LYRICS_SHARE_SINGLE_PASS_SKSL = """
uniform shader cover;
uniform float uWidth;
uniform float uHeight;
uniform float uBaseR;
uniform float uBaseG;
uniform float uBaseB;
uniform float uCoverAlpha;
uniform float uUniformScrim;
uniform float uTopScrim;
uniform float uMiddleScrim;
uniform float uBottomScrim;

half4 main(float2 fragCoord) {
    half4 c = cover.eval(fragCoord);
    float3 baseRgb = float3(uBaseR, uBaseG, uBaseB);
    float effAlpha = clamp(uCoverAlpha * float(c.a), 0.0, 1.0);
    float3 rgb = baseRgb * (1.0 - effAlpha) + float3(c.rgb) * uCoverAlpha;

    rgb *= (1.0 - uUniformScrim);

    float y = clamp(fragCoord.y / max(uHeight, 1.0), 0.0, 1.0);
    float upperMid = uTopScrim + (uMiddleScrim - uTopScrim) * 0.56;
    float smoothMid = uMiddleScrim + (uBottomScrim - uMiddleScrim) * 0.06;
    float lowerMid = uMiddleScrim + (uBottomScrim - uMiddleScrim) * 0.52;
    float vScrim;
    if (y <= 0.28) {
        vScrim = mix(uTopScrim, upperMid, y / 0.28);
    } else if (y <= 0.52) {
        vScrim = mix(upperMid, smoothMid, (y - 0.28) / 0.24);
    } else if (y <= 0.76) {
        vScrim = mix(smoothMid, lowerMid, (y - 0.52) / 0.24);
    } else {
        vScrim = mix(lowerMid, uBottomScrim, (y - 0.76) / 0.24);
    }
    rgb *= (1.0 - vScrim);

    float n1 = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715))));
    float n2 = fract(52.9829189 * fract(dot(fragCoord.yx, float2(0.06711056, 0.00583715)) + 0.3719));
    float tri = (n1 - n2) / 255.0;
    rgb = clamp(rgb + float3(tri), 0.0, 1.0);
    return half4(half3(rgb), half(1.0));
}
"""

private const val SKIA_LYRICS_SHARE_DITHER_SKSL = """
half4 main(float2 fragCoord) {
    float n1 = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715))));
    float n2 = fract(52.9829189 * fract(dot(fragCoord.yx, float2(0.06711056, 0.00583715)) + 0.3719));
    float tri = n1 - n2;
    if (tri >= 0.0) {
        float a = tri * (1.8 / 255.0);
        return half4(a, a, a, a);
    } else {
        float a = (-tri) * (3.6 / 255.0);
        return half4(0.0, 0.0, 0.0, a);
    }
}
"""

private fun encodeSkiaSurface(surface: Surface): ByteArray {
    return surface.makeImageSnapshot().use { snapshot ->
        snapshot.encodeToData(EncodedImageFormat.PNG, 100)?.use { encoded ->
            encoded.bytes
        } ?: throw UiTextException(
            text = uiText(Res.string.lyrics_image_png_export_failed),
            diagnosticMessage = "无法导出 PNG 数据。",
        )
    }
}

private fun makeScaledSkiaLyricsShareSurface(
    width: Int,
    height: Int,
    scale: Int,
): Surface {
    return Surface.makeRasterN32Premul(width * scale, height * scale)
}
