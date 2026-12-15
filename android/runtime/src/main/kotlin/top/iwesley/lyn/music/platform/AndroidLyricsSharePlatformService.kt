package top.iwesley.lyn.music.platform

import top.iwesley.lyn.music.resources.*

import top.iwesley.lyn.music.core.model.uiText
import top.iwesley.lyn.music.core.model.UiTextException
import top.iwesley.lyn.music.core.model.UiTextArgumentException
import top.iwesley.lyn.music.core.model.UiTextUnsupportedException
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.ClipData
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Half
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import top.iwesley.lyn.music.core.model.DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT
import top.iwesley.lyn.music.core.model.PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
import top.iwesley.lyn.music.core.model.PlayerArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.androidLyricsShareBuiltInFontNameText
import top.iwesley.lyn.music.core.model.LyricsShareCardModel
import top.iwesley.lyn.music.core.model.GlobalDiagnosticLogger
import top.iwesley.lyn.music.core.model.LyricsShareArtworkTintSpec
import top.iwesley.lyn.music.core.model.LyricsShareCardSpec
import top.iwesley.lyn.music.core.model.LyricsShareFontKind
import top.iwesley.lyn.music.core.model.LyricsShareFontLibraryPlatformService
import top.iwesley.lyn.music.core.model.LyricsShareFontOption
import top.iwesley.lyn.music.core.model.LyricsSharePlatformService
import top.iwesley.lyn.music.core.model.resolveUiString
import top.iwesley.lyn.music.core.model.LyricsShareSaveResult
import top.iwesley.lyn.music.core.model.LyricsShareTemplate
import top.iwesley.lyn.music.core.model.UnsupportedLyricsShareFontLibraryPlatformService
import top.iwesley.lyn.music.core.model.argbWithAlpha
import top.iwesley.lyn.music.core.model.blurArgbPixelsClampToEdgeFloat
import top.iwesley.lyn.music.core.model.buildLyricsShareTitleArtistLine
import top.iwesley.lyn.music.core.model.deriveLyricsShareArtworkBackgroundSpec
import top.iwesley.lyn.music.core.model.generatePlaybackBackgroundDitherTilePixels
import top.iwesley.lyn.music.core.model.isCompleteArtworkPayload
import top.iwesley.lyn.music.core.model.premultipliedFloatRgbaToStraightArgb
import top.iwesley.lyn.music.core.model.resolveArtworkBlurRadius
import top.iwesley.lyn.music.core.model.resolveUiText
import top.iwesley.lyn.music.core.model.AppLanguageRuntime
import top.iwesley.lyn.music.core.model.normalizedArtworkCacheLocator
import top.iwesley.lyn.music.core.model.parseEmbyCoverLocator
import top.iwesley.lyn.music.core.model.parseFnMusicCoverLocator
import top.iwesley.lyn.music.core.model.parseSubsonicCompatibleCoverLocator
import top.iwesley.lyn.music.core.model.resolveArtworkCacheTarget

class AndroidLyricsSharePlatformService(
    context: Context,
    private val activityActions: AndroidActivityActions,
    private val fontLibraryPlatformService: LyricsShareFontLibraryPlatformService =
        UnsupportedLyricsShareFontLibraryPlatformService,
) : LyricsSharePlatformService {
    constructor(
        activity: ComponentActivity,
        fontLibraryPlatformService: LyricsShareFontLibraryPlatformService =
            UnsupportedLyricsShareFontLibraryPlatformService,
    ) : this(
        context = activity.applicationContext,
        activityActions = FixedAndroidActivityActions(activity, GlobalDiagnosticLogger),
        fontLibraryPlatformService = fontLibraryPlatformService,
    )

    private val context = context.applicationContext
    private val artworkCacheStore = createAndroidArtworkCacheStore(context)

    override suspend fun buildPreview(model: LyricsShareCardModel): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val artwork = loadArtworkBitmap(model.artworkLocator, model.artworkCacheKey, model.template)
            try {
                val importedTypeface = resolveAndroidLyricsShareTypeface(fontLibraryPlatformService, model.fontKey)
                renderLyricsShareBitmap(model, artwork, importedTypeface)
            } finally {
                artwork?.recycle()
            }
        }
    }

    override suspend fun saveImage(
        pngBytes: ByteArray,
        suggestedName: String,
    ): Result<LyricsShareSaveResult> {
        return runCatching {
            if (!ensureWritePermissionIfNeeded()) {
                throw UiTextException(uiText(Res.string.photo_library_write_permission_missing))
            }
            withContext(Dispatchers.IO) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveImageToMediaStore(pngBytes, suggestedName)
                } else {
                    saveImageLegacy(pngBytes, suggestedName)
                }
            }
            LyricsShareSaveResult(message = uiText(Res.string.lyrics_image_saved_photos))
        }
    }

    override suspend fun copyImage(pngBytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(File(context.cacheDir, "lyrics-share").apply { mkdirs() }, "lyrics-share-copy.png")
            file.writeBytes(pngBytes)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.lyricsshare.fileprovider",
                file,
            )
            val clipboard = ContextCompat.getSystemService(context, android.content.ClipboardManager::class.java)
                ?: throw UiTextException(uiText(Res.string.system_clipboard_unavailable))
            clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, resolveUiString(Res.string.lyrics_image_clipboard), uri))
        }
    }

    override suspend fun copyText(text: String): Result<Unit> = withContext(Dispatchers.Main) {
        runCatching {
            val clipboard = ContextCompat.getSystemService(context, android.content.ClipboardManager::class.java)
                ?: throw UiTextException(uiText(Res.string.system_clipboard_unavailable))
            clipboard.setPrimaryClip(ClipData.newPlainText(resolveUiString(Res.string.lyrics_text_clipboard), text))
        }
    }

    override suspend fun listAvailableFontFamilies(): Result<List<LyricsShareFontOption>> {
        return withContext(Dispatchers.IO) {
            runCatching {
                val importedFonts = fontLibraryPlatformService.listImportedFonts().getOrDefault(emptyList())
                    .filter { it.kind == LyricsShareFontKind.IMPORTED }
                importedFonts + listOf(
                    LyricsShareFontOption(
                        fontKey = "sans-serif",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("sans-serif"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        isPrioritized = true,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "sans-serif-medium",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("sans-serif-medium"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        isPrioritized = true,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "sans-serif-black",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("sans-serif-black"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "serif",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("serif"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "monospace",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("monospace"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "serif-monospace",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("serif-monospace"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "sans-serif-condensed",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("sans-serif-condensed"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "sans-serif-condensed-medium",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("sans-serif-condensed-medium"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "cursive",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("cursive"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                    LyricsShareFontOption(
                        fontKey = "casual",
                        displayName = "",
                        displayNameText = androidLyricsShareBuiltInFontNameText("casual"),
                        previewText = DEFAULT_LYRICS_SHARE_FONT_PREVIEW_TEXT,
                        kind = LyricsShareFontKind.SYSTEM,
                    ),
                )
            }
        }
    }

    private suspend fun ensureWritePermissionIfNeeded(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        return activityActions.requestPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun saveImageToMediaStore(pngBytes: ByteArray, suggestedName: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, ensurePngFileName(suggestedName))
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LynMusic")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw UiTextException(uiText(Res.string.lyrics_image_file_creation_failed))
        try {
            resolver.openOutputStream(uri)?.use { output -> output.write(pngBytes) }
                ?: throw UiTextException(uiText(Res.string.lyrics_image_file_write_failed))
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (throwable: Throwable) {
            resolver.delete(uri, null, null)
            throw throwable
        }
    }

    @Suppress("DEPRECATION")
    private fun saveImageLegacy(pngBytes: ByteArray, suggestedName: String) {
        val directory = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "LynMusic",
        ).apply { mkdirs() }
        val output = File(directory, ensurePngFileName(suggestedName))
        output.writeBytes(pngBytes)
        MediaScannerConnection.scanFile(
            context,
            arrayOf(output.absolutePath),
            arrayOf("image/png"),
            null,
        )
    }

    private suspend fun loadArtworkBitmap(
        locator: String?,
        artworkCacheKey: String?,
        template: LyricsShareTemplate,
    ): Bitmap? {
        if (template == LyricsShareTemplate.ARTWORK_TINT) {
            val decoded = runCatching {
                val normalized = normalizedArtworkCacheLocator(locator) ?: return@runCatching null
                val target = resolveAndroidLyricsShareArtworkTarget(normalized, artworkCacheKey).orEmpty()
                if (target.isBlank()) return@runCatching null
                decodeStrictAndroidLyricsShareArtwork(target)
            }.getOrNull()
            return decoded ?: loadBundledDefaultCoverBitmap()
        }
        val artworkBitmap = runCatching {
            val normalized = normalizedArtworkCacheLocator(locator) ?: return@runCatching null
            val target = resolveAndroidLyricsShareArtworkTarget(normalized, artworkCacheKey).orEmpty()
            if (target.isBlank()) return@runCatching null
            when {
                target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true) ->
                    URL(target).openStream().use(BitmapFactory::decodeStream)

                target.startsWith("file://", ignoreCase = true) ->
                    BitmapFactory.decodeFile(runCatching { File(URI(target)).absolutePath }.getOrElse { target.removePrefix("file://") })

                else -> BitmapFactory.decodeFile(target)
            }
        }.getOrNull()
        return artworkBitmap ?: BitmapFactory.decodeResource(context.resources, android.R.drawable.ic_menu_gallery)
    }

    private fun decodeStrictAndroidLyricsShareArtwork(target: String): Bitmap? {
        val bytes = when {
            target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true) ->
                URL(target).openStream().use { it.readBytes() }

            target.startsWith("file://", ignoreCase = true) -> {
                val path = runCatching { File(URI(target)).absolutePath }.getOrElse { target.removePrefix("file://") }
                File(path).takeIf { it.isFile }?.readBytes()
            }

            else -> File(target).takeIf { it.isFile }?.readBytes()
        } ?: return null
        if (bytes.isEmpty()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeStrictAndroidBitmapApi28(bytes)
        } else {
            if (!isCompleteArtworkPayload(bytes)) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeStrictAndroidBitmapApi28(bytes: ByteArray): Bitmap? {
        // ImageDecoder rejects kIncompleteInput partial images by default unless an OnPartialImageListener overrides it.
        return runCatching {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        }.getOrNull()
    }

    private suspend fun loadBundledDefaultCoverBitmap(): Bitmap? {
        val bytes = runCatching {
            getDrawableResourceBytes(
                environment = getSystemResourceEnvironment(),
                resource = Res.drawable.default_cover,
            )
        }.getOrNull() ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private suspend fun resolveAndroidLyricsShareArtworkTarget(
        normalizedLocator: String,
        artworkCacheKey: String?,
    ): String? {
        if (shouldCacheLyricsShareArtwork(normalizedLocator)) {
            val cacheKey = artworkCacheKey?.trim()?.takeIf { it.isNotEmpty() } ?: normalizedLocator
            return artworkCacheStore.cache(normalizedLocator, cacheKey)?.locator
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
        return resolveArtworkCacheTarget(normalizedLocator)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun shouldCacheLyricsShareArtwork(normalizedLocator: String): Boolean {
        return normalizedLocator.startsWith("content://media/") ||
            parseSubsonicCompatibleCoverLocator(normalizedLocator) != null ||
            parseEmbyCoverLocator(normalizedLocator) != null ||
            parseFnMusicCoverLocator(normalizedLocator) != null ||
            normalizedLocator.startsWith("http://", ignoreCase = true) ||
            normalizedLocator.startsWith("https://", ignoreCase = true)
    }

    private suspend fun renderLyricsShareBitmap(
        model: LyricsShareCardModel,
        artworkBitmap: Bitmap?,
        importedTypeface: Typeface?,
    ): ByteArray {
        return when (model.template) {
            LyricsShareTemplate.NOTE -> renderNoteLyricsShareBitmap(model, artworkBitmap, importedTypeface)
            LyricsShareTemplate.ARTWORK_TINT -> renderArtworkTintLyricsShareBitmap(model, artworkBitmap, importedTypeface)
        }
    }

    private suspend fun renderNoteLyricsShareBitmap(
        model: LyricsShareCardModel,
        artworkBitmap: Bitmap?,
        importedTypeface: Typeface?,
    ): ByteArray {
        val width = LyricsShareCardSpec.LAYOUT_WIDTH_PX
        val canvasPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.CANVAS_BACKGROUND_ARGB
        }
        val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.PAPER_BACKGROUND_ARGB
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.PAPER_SHADOW_ARGB
        }
        val tapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.TAPE_ARGB
        }
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.PLACEHOLDER_ARGB
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.TEXT_FOOTER_ARGB
            textSize = LyricsShareCardSpec.TITLE_FONT_SIZE_PX
            isFakeBoldText = false
            typeface = importedTypeface
        }
        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareCardSpec.TEXT_SECONDARY_ARGB
            textSize = LyricsShareCardSpec.BRAND_FONT_SIZE_PX
            textAlign = Paint.Align.LEFT
            typeface = importedTypeface
        }

        val availableWidth = width - LyricsShareCardSpec.OUTER_PADDING_PX * 2 - LyricsShareCardSpec.PAPER_PADDING_HORIZONTAL_PX * 2
        val titleLayout = createTextLayout(
            text = resolveUiText(buildLyricsShareTitleArtistLine(model.title, model.artistName), AppLanguageRuntime.effectiveLanguage.value),
            paint = titlePaint,
            widthPx = availableWidth,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            lineSpacingExtraPx = 0f,
        )
        val fixedHeight =
            LyricsShareCardSpec.OUTER_PADDING_PX * 2 +
                LyricsShareCardSpec.SHADOW_OFFSET_PX +
                LyricsShareCardSpec.PAPER_PADDING_TOP_PX +
                LyricsShareCardSpec.ARTWORK_SIZE_PX +
                LyricsShareCardSpec.LYRICS_TOP_GAP_PX +
                LyricsShareCardSpec.FOOTER_TOP_GAP_PX +
                titleLayout.height +
                LyricsShareCardSpec.BRAND_TOP_GAP_PX +
                brandPaint.textSize.toInt() +
                LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX
        val fittedLyrics = fitAndroidLyricsLayout(
            text = model.lyricsLines.joinToString("\n"),
            widthPx = availableWidth,
            textColor = LyricsShareCardSpec.TEXT_PRIMARY_ARGB,
            baseFontSizePx = LyricsShareCardSpec.LYRICS_FONT_SIZE_PX,
            baseLineSpacingExtraPx = LyricsShareCardSpec.LYRICS_ANDROID_LINE_GAP_PX,
            maxTotalHeight = LyricsShareCardSpec.LAYOUT_MAX_HEIGHT_PX,
            fixedHeight = fixedHeight,
            minFontScale = LyricsShareCardSpec.LYRICS_MIN_FONT_SCALE,
            shrinkStep = LyricsShareCardSpec.LYRICS_FONT_SHRINK_STEP,
            typeface = importedTypeface,
        )

        val contentHeight =
            LyricsShareCardSpec.PAPER_PADDING_TOP_PX +
                LyricsShareCardSpec.ARTWORK_SIZE_PX +
                LyricsShareCardSpec.LYRICS_TOP_GAP_PX +
                fittedLyrics.layout.height +
                LyricsShareCardSpec.FOOTER_TOP_GAP_PX +
                titleLayout.height +
                LyricsShareCardSpec.BRAND_TOP_GAP_PX +
                brandPaint.textSize.toInt() +
                LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX
        val height = (contentHeight + LyricsShareCardSpec.OUTER_PADDING_PX * 2 + LyricsShareCardSpec.SHADOW_OFFSET_PX)
            .coerceIn(LyricsShareCardSpec.LAYOUT_MIN_HEIGHT_PX, LyricsShareCardSpec.LAYOUT_MAX_HEIGHT_PX)

        val bitmap = Bitmap.createBitmap(
            LyricsShareCardSpec.IMAGE_WIDTH_PX,
            height * LyricsShareCardSpec.OUTPUT_SCALE,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap).apply {
            scale(LyricsShareCardSpec.OUTPUT_SCALE.toFloat(), LyricsShareCardSpec.OUTPUT_SCALE.toFloat())
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), canvasPaint)

        val paperLeft = LyricsShareCardSpec.OUTER_PADDING_PX.toFloat()
        val paperTop = LyricsShareCardSpec.OUTER_PADDING_PX.toFloat()
        val paperRight = (width - LyricsShareCardSpec.OUTER_PADDING_PX).toFloat()
        val paperBottom = (height - LyricsShareCardSpec.OUTER_PADDING_PX - LyricsShareCardSpec.SHADOW_OFFSET_PX).toFloat()
        val paperRect = RectF(paperLeft, paperTop, paperRight, paperBottom)
        val shadowRect = RectF(
            paperRect.left,
            paperRect.top + LyricsShareCardSpec.SHADOW_OFFSET_PX,
            paperRect.right,
            paperRect.bottom + LyricsShareCardSpec.SHADOW_OFFSET_PX,
        )

        canvas.drawRoundRect(
            shadowRect,
            LyricsShareCardSpec.PAPER_RADIUS_PX.toFloat(),
            LyricsShareCardSpec.PAPER_RADIUS_PX.toFloat(),
            shadowPaint,
        )
        canvas.drawRoundRect(
            paperRect,
            LyricsShareCardSpec.PAPER_RADIUS_PX.toFloat(),
            LyricsShareCardSpec.PAPER_RADIUS_PX.toFloat(),
            paperPaint,
        )

        val tapeLeft = paperRect.left + 40f
        val tapeTop = paperRect.top - 10f
        canvas.save()
        canvas.rotate(-8f, tapeLeft + LyricsShareCardSpec.TAPE_WIDTH_PX / 2f, tapeTop + LyricsShareCardSpec.TAPE_HEIGHT_PX / 2f)
        canvas.drawRoundRect(
            RectF(
                tapeLeft,
                tapeTop,
                tapeLeft + LyricsShareCardSpec.TAPE_WIDTH_PX,
                tapeTop + LyricsShareCardSpec.TAPE_HEIGHT_PX,
            ),
            12f,
            12f,
            tapePaint,
        )
        canvas.restore()

        val artworkLeft = paperRect.left + LyricsShareCardSpec.PAPER_PADDING_HORIZONTAL_PX
        val artworkTop = paperRect.top + LyricsShareCardSpec.PAPER_PADDING_TOP_PX
        val artworkRect = RectF(
            artworkLeft,
            artworkTop,
            artworkLeft + LyricsShareCardSpec.ARTWORK_SIZE_PX,
            artworkTop + LyricsShareCardSpec.ARTWORK_SIZE_PX,
        )
        val artworkPath = Path().apply {
            addRoundRect(artworkRect, 32f, 32f, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(artworkPath)
        if (artworkBitmap != null) {
            canvas.drawBitmap(artworkBitmap, null, artworkRect, Paint(Paint.ANTI_ALIAS_FLAG))
        } else {
            canvas.drawRoundRect(artworkRect, 32f, 32f, placeholderPaint)
        }
        canvas.restore()

        var cursorY = artworkRect.bottom + LyricsShareCardSpec.LYRICS_TOP_GAP_PX
        canvas.save()
        canvas.translate(artworkLeft, cursorY)
        fittedLyrics.layout.draw(canvas)
        canvas.restore()
        cursorY += fittedLyrics.layout.height + LyricsShareCardSpec.FOOTER_TOP_GAP_PX

        canvas.save()
        canvas.translate(artworkLeft, cursorY)
        titleLayout.draw(canvas)
        canvas.restore()

        val brandText = LyricsShareCardSpec.BRAND_TEXT
        val brandBaseline = paperRect.bottom - LyricsShareCardSpec.PAPER_PADDING_BOTTOM_PX - brandPaint.fontMetrics.descent
        val brandX = paperRect.centerX() - brandPaint.measureText(brandText) / 2f
        canvas.drawText(brandText, brandX, brandBaseline, brandPaint)

        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            output.toByteArray()
        }
    }

    private suspend fun renderArtworkTintLyricsShareBitmap(
        model: LyricsShareCardModel,
        artworkBitmap: Bitmap?,
        importedTypeface: Typeface?,
    ): ByteArray {
        val width = LyricsShareArtworkTintSpec.LAYOUT_WIDTH_PX
        val preparedBackground = prepareAndroidLyricsShareBackground(
            artworkBitmap = artworkBitmap,
            overrideBaseColorArgb = model.artworkBackgroundPalette?.baseColorArgb,
        )
        return try {
            val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareArtworkTintSpec.PLACEHOLDER_ARGB
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareArtworkTintSpec.TEXT_FOOTER_ARGB
            textSize = LyricsShareArtworkTintSpec.TITLE_FONT_SIZE_PX
            isFakeBoldText = false
            typeface = importedTypeface
        }
        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LyricsShareArtworkTintSpec.TEXT_SECONDARY_ARGB
            textSize = LyricsShareArtworkTintSpec.BRAND_FONT_SIZE_PX
            textAlign = Paint.Align.LEFT
            typeface = importedTypeface
        }

        val availableWidth = width - LyricsShareArtworkTintSpec.OUTER_PADDING_PX * 2
        val titleLayout = createTextLayout(
            text = resolveUiText(buildLyricsShareTitleArtistLine(model.title, model.artistName), AppLanguageRuntime.effectiveLanguage.value),
            paint = titlePaint,
            widthPx = availableWidth,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            lineSpacingExtraPx = 0f,
        )
        val fixedHeight =
            LyricsShareArtworkTintSpec.OUTER_PADDING_PX +
                LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX +
                LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX +
                titleLayout.height +
                LyricsShareArtworkTintSpec.BRAND_TOP_GAP_PX +
                brandPaint.textSize.toInt() +
                LyricsShareArtworkTintSpec.OUTER_PADDING_PX
        val fittedLyrics = fitAndroidLyricsLayout(
            text = model.lyricsLines.joinToString("\n"),
            widthPx = availableWidth,
            textColor = LyricsShareArtworkTintSpec.TEXT_PRIMARY_ARGB,
            baseFontSizePx = LyricsShareArtworkTintSpec.LYRICS_FONT_SIZE_PX,
            baseLineSpacingExtraPx = LyricsShareArtworkTintSpec.LYRICS_ANDROID_LINE_GAP_PX,
            maxTotalHeight = LyricsShareArtworkTintSpec.LAYOUT_MAX_HEIGHT_PX,
            fixedHeight = fixedHeight,
            minFontScale = LyricsShareArtworkTintSpec.LYRICS_MIN_FONT_SCALE,
            shrinkStep = LyricsShareArtworkTintSpec.LYRICS_FONT_SHRINK_STEP,
            typeface = importedTypeface,
        )
        val contentHeight =
            LyricsShareArtworkTintSpec.OUTER_PADDING_PX +
                LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX +
                LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX +
                LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX +
                fittedLyrics.layout.height +
                LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX +
                titleLayout.height +
                LyricsShareArtworkTintSpec.BRAND_TOP_GAP_PX +
                brandPaint.textSize.toInt() +
                LyricsShareArtworkTintSpec.OUTER_PADDING_PX
        val height = contentHeight
            .coerceIn(LyricsShareArtworkTintSpec.LAYOUT_MIN_HEIGHT_PX, LyricsShareArtworkTintSpec.LAYOUT_MAX_HEIGHT_PX)

            val outputWidthPx = LyricsShareArtworkTintSpec.IMAGE_WIDTH_PX
            val outputHeightPx = height * LyricsShareArtworkTintSpec.OUTPUT_SCALE
            val bitmap = Bitmap.createBitmap(
                outputWidthPx,
                outputHeightPx,
                Bitmap.Config.ARGB_8888,
            )
            try {
                val canvas = Canvas(bitmap)
                // Draw background in native 1:1 output pixels BEFORE applying OUTPUT_SCALE so
                // AGSL fragCoord and the 128x128 dither tile stay 1:1 instead of being scaled 2x.
                drawAndroidLyricsShareBlurredBackground(
                    canvas = canvas,
                    outputWidth = outputWidthPx.toFloat(),
                    outputHeight = outputHeightPx.toFloat(),
                    prepared = preparedBackground,
                )

                canvas.save()
                canvas.scale(
                    LyricsShareArtworkTintSpec.OUTPUT_SCALE.toFloat(),
                    LyricsShareArtworkTintSpec.OUTPUT_SCALE.toFloat(),
                )
                val artworkLeft = LyricsShareArtworkTintSpec.OUTER_PADDING_PX.toFloat()
                val artworkTop = (LyricsShareArtworkTintSpec.OUTER_PADDING_PX + LyricsShareArtworkTintSpec.ARTWORK_TOP_GAP_PX).toFloat()
                val artworkRect = RectF(
                    artworkLeft,
                    artworkTop,
                    artworkLeft + LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX,
                    artworkTop + LyricsShareArtworkTintSpec.ARTWORK_SIZE_PX,
                )
                val artworkPath = Path().apply {
                    addRoundRect(
                        artworkRect,
                        LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                        LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                        Path.Direction.CW,
                    )
                }
                canvas.save()
                canvas.clipPath(artworkPath)
                if (artworkBitmap != null) {
                    canvas.drawBitmap(
                        artworkBitmap,
                        null,
                        artworkRect,
                        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                    )
                } else {
                    canvas.drawRoundRect(
                        artworkRect,
                        LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                        LyricsShareArtworkTintSpec.ARTWORK_RADIUS_PX.toFloat(),
                        placeholderPaint,
                    )
                }
                canvas.restore()

                var cursorY = artworkRect.bottom + LyricsShareArtworkTintSpec.LYRICS_TOP_GAP_PX
                canvas.save()
                canvas.translate(artworkLeft, cursorY)
                fittedLyrics.layout.draw(canvas)
                canvas.restore()
                cursorY += fittedLyrics.layout.height + LyricsShareArtworkTintSpec.FOOTER_TOP_GAP_PX

                canvas.save()
                canvas.translate(artworkLeft, cursorY)
                titleLayout.draw(canvas)
                canvas.restore()

                val brandText = LyricsShareCardSpec.BRAND_TEXT
                val brandBaseline = height - LyricsShareArtworkTintSpec.OUTER_PADDING_PX.toFloat()
                val brandX = width / 2f - brandPaint.measureText(brandText) / 2f
                canvas.drawText(brandText, brandX, brandBaseline, brandPaint)
                canvas.restore()

                ByteArrayOutputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                    output.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        } finally {
            preparedBackground.recycle()
        }
    }
}

private class PreparedAndroidLyricsShareBackground(
    val spec: PlayerArtworkBackgroundSpec,
    val blurredArgbBitmap: Bitmap?,
    val blurredF16Bitmap: Bitmap?,
) {
    fun recycle() {
        blurredArgbBitmap?.recycle()
        blurredF16Bitmap?.recycle()
    }
}

private fun prepareAndroidLyricsShareBackground(
    artworkBitmap: Bitmap?,
    overrideBaseColorArgb: Int?,
): PreparedAndroidLyricsShareBackground {
    if (artworkBitmap == null || artworkBitmap.width <= 0 || artworkBitmap.height <= 0) {
        val spec = deriveLyricsShareArtworkBackgroundSpec(
            sourcePixels = IntArray(0),
            sourceWidth = 0,
            sourceHeight = 0,
            overrideBaseColorArgb = overrideBaseColorArgb,
        )
        return PreparedAndroidLyricsShareBackground(
            spec = spec,
            blurredArgbBitmap = null,
            blurredF16Bitmap = null,
        )
    }

    val longest = max(artworkBitmap.width, artworkBitmap.height)
    val scale = if (longest <= ANDROID_LYRICS_SHARE_BLUR_SIZE_PX) {
        1f
    } else {
        ANDROID_LYRICS_SHARE_BLUR_SIZE_PX.toFloat() / longest.toFloat()
    }
    val targetWidth = (artworkBitmap.width * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (artworkBitmap.height * scale).roundToInt().coerceAtLeast(1)
    val scaledBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
    return try {
        val scaleCanvas = Canvas(scaledBitmap)
        scaleCanvas.drawBitmap(
            artworkBitmap,
            null,
            RectF(0f, 0f, targetWidth.toFloat(), targetHeight.toFloat()),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        val pixelCount = targetWidth * targetHeight
        val sourcePixels = IntArray(pixelCount)
        scaledBitmap.getPixels(sourcePixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)

        val radius = resolveArtworkBlurRadius(targetWidth, targetHeight)
        val blurredFloatRgba = blurArgbPixelsClampToEdgeFloat(sourcePixels, targetWidth, targetHeight, radius)
        val blurredArgbPixels = premultipliedFloatRgbaToStraightArgb(blurredFloatRgba, pixelCount)
        val spec = deriveLyricsShareArtworkBackgroundSpec(
            sourcePixels = sourcePixels,
            sourceWidth = targetWidth,
            sourceHeight = targetHeight,
            blurredPixels = blurredArgbPixels,
            blurredWidth = targetWidth,
            blurredHeight = targetHeight,
            overrideBaseColorArgb = overrideBaseColorArgb,
        )
        val f16Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createAndroidLyricsShareRgbaF16BitmapOrNull(blurredFloatRgba, targetWidth, targetHeight)
        } else {
            null
        }
        val argbBitmap = Bitmap.createBitmap(
            blurredArgbPixels,
            targetWidth,
            targetHeight,
            Bitmap.Config.ARGB_8888,
        )
        PreparedAndroidLyricsShareBackground(
            spec = spec,
            blurredArgbBitmap = argbBitmap,
            blurredF16Bitmap = f16Bitmap,
        )
    } finally {
        scaledBitmap.recycle()
    }
}

@RequiresApi(Build.VERSION_CODES.O)
@SuppressLint("HalfFloat")
private fun createAndroidLyricsShareRgbaF16BitmapOrNull(
    premultipliedRgba: FloatArray,
    width: Int,
    height: Int,
): Bitmap? {
    return runCatching {
        val pixelCount = width * height
        val buffer = ByteBuffer.allocateDirect(pixelCount * 8).order(ByteOrder.nativeOrder())
        var fIdx = 0
        for (i in 0 until pixelCount) {
            val a = premultipliedRgba[fIdx + 3].coerceIn(0f, 1f)
            val r = premultipliedRgba[fIdx].coerceIn(0f, a)
            val g = premultipliedRgba[fIdx + 1].coerceIn(0f, a)
            val b = premultipliedRgba[fIdx + 2].coerceIn(0f, a)
            buffer.putShort(Half.toHalf(r))
            buffer.putShort(Half.toHalf(g))
            buffer.putShort(Half.toHalf(b))
            buffer.putShort(Half.toHalf(a))
            fIdx += 4
        }
        buffer.rewind()
        val bitmap = Bitmap.createBitmap(
            width,
            height,
            Bitmap.Config.RGBA_F16,
            true,
            ColorSpace.get(ColorSpace.Named.SRGB),
        )
        bitmap.copyPixelsFromBuffer(buffer)
        bitmap
    }.getOrNull()
}

private fun drawAndroidLyricsShareBlurredBackground(
    canvas: Canvas,
    outputWidth: Float,
    outputHeight: Float,
    prepared: PreparedAndroidLyricsShareBackground,
) {
    val spec = prepared.spec
    val agslBitmap = prepared.blurredF16Bitmap ?: prepared.blurredArgbBitmap
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslBitmap != null) {
        if (drawAndroidLyricsShareAgslSinglePass(canvas, outputWidth, outputHeight, agslBitmap, spec)) {
            return
        }
    }

    canvas.drawRect(
        0f,
        0f,
        outputWidth,
        outputHeight,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = spec.baseColorArgb },
    )
    val blurredBitmap = prepared.blurredArgbBitmap
    if (blurredBitmap != null) {
        val imgW = blurredBitmap.width.toFloat()
        val imgH = blurredBitmap.height.toFloat()
        if (imgW > 0f && imgH > 0f) {
            val totalScale = max(outputWidth / imgW, outputHeight / imgH) * ANDROID_LYRICS_SHARE_ARTWORK_SCALE
            val scaledW = imgW * totalScale
            val scaledH = imgH * totalScale
            val left = (outputWidth - scaledW) * 0.5f
            val top = (outputHeight - scaledH) * 0.5f
            canvas.drawBitmap(
                blurredBitmap,
                null,
                RectF(left, top, left + scaledW, top + scaledH),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
                    alpha = (spec.coverAlpha * 255f).roundToInt().coerceIn(0, 255)
                },
            )
        }
    } else {
        val radius = max(outputWidth, outputHeight)
        canvas.drawRect(
            0f,
            0f,
            outputWidth,
            outputHeight,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    outputWidth * 0.16f,
                    outputHeight * 0.70f,
                    radius * 0.80f,
                    intArrayOf(argbWithAlpha(spec.fallbackPrimaryArgb, 0.42f), 0x00000000),
                    null,
                    Shader.TileMode.CLAMP,
                )
            },
        )
        canvas.drawRect(
            0f,
            0f,
            outputWidth,
            outputHeight,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    outputWidth * 0.88f,
                    outputHeight * 0.22f,
                    radius * 0.72f,
                    intArrayOf(argbWithAlpha(spec.fallbackSecondaryArgb, 0.34f), 0x00000000),
                    null,
                    Shader.TileMode.CLAMP,
                )
            },
        )
    }

    canvas.drawRect(
        0f,
        0f,
        outputWidth,
        outputHeight,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = argbWithAlpha(0xFF000000.toInt(), spec.uniformScrimAlpha)
        },
    )
    val upperMid = spec.topScrimAlpha + (spec.middleScrimAlpha - spec.topScrimAlpha) * 0.56f
    val smoothMid = spec.middleScrimAlpha + (spec.bottomScrimAlpha - spec.middleScrimAlpha) * 0.06f
    val lowerMid = spec.middleScrimAlpha + (spec.bottomScrimAlpha - spec.middleScrimAlpha) * 0.52f
    canvas.drawRect(
        0f,
        0f,
        outputWidth,
        outputHeight,
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            isDither = true
            shader = LinearGradient(
                0f,
                0f,
                0f,
                outputHeight,
                intArrayOf(
                    argbWithAlpha(0xFF000000.toInt(), spec.topScrimAlpha),
                    argbWithAlpha(0xFF000000.toInt(), upperMid),
                    argbWithAlpha(0xFF000000.toInt(), smoothMid),
                    argbWithAlpha(0xFF000000.toInt(), lowerMid),
                    argbWithAlpha(0xFF000000.toInt(), spec.bottomScrimAlpha),
                ),
                floatArrayOf(0.0f, 0.28f, 0.52f, 0.76f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        },
    )

    // Apply 1:1 physical-pixel micro-dither tile on the unscaled output bitmap.
    val tileSize = PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
    val ditherTile = Bitmap.createBitmap(
        generatePlaybackBackgroundDitherTilePixels(tileSize),
        tileSize,
        tileSize,
        Bitmap.Config.ARGB_8888,
    )
    try {
        canvas.drawRect(
            0f,
            0f,
            outputWidth,
            outputHeight,
            Paint().apply {
                shader = BitmapShader(ditherTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            },
        )
    } finally {
        ditherTile.recycle()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun drawAndroidLyricsShareAgslSinglePass(
    canvas: Canvas,
    outputWidth: Float,
    outputHeight: Float,
    sourceBitmap: Bitmap,
    spec: PlayerArtworkBackgroundSpec,
): Boolean {
    return runCatching {
        val imgW = sourceBitmap.width.toFloat()
        val imgH = sourceBitmap.height.toFloat()
        if (imgW <= 0f || imgH <= 0f || outputWidth <= 0f || outputHeight <= 0f) return@runCatching false

        val totalScale = max(outputWidth / imgW, outputHeight / imgH) * ANDROID_LYRICS_SHARE_ARTWORK_SCALE
        val tx = (outputWidth - imgW * totalScale) * 0.5f
        val ty = (outputHeight - imgH * totalScale) * 0.5f
        val matrix = Matrix().apply {
            setScale(totalScale, totalScale)
            postTranslate(tx, ty)
        }
        val coverShader = BitmapShader(sourceBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
            setLocalMatrix(matrix)
        }
        val shader = RuntimeShader(ANDROID_LYRICS_SHARE_SINGLE_PASS_AGSL)
        shader.setInputShader("cover", coverShader)
        shader.setFloatUniform("uHeight", outputHeight)
        shader.setFloatUniform("uBaseR", ((spec.baseColorArgb ushr 16) and 0xFF) / 255f)
        shader.setFloatUniform("uBaseG", ((spec.baseColorArgb ushr 8) and 0xFF) / 255f)
        shader.setFloatUniform("uBaseB", (spec.baseColorArgb and 0xFF) / 255f)
        shader.setFloatUniform("uCoverAlpha", spec.coverAlpha)
        shader.setFloatUniform("uUniformScrim", spec.uniformScrimAlpha)
        shader.setFloatUniform("uTopScrim", spec.topScrimAlpha)
        shader.setFloatUniform("uMiddleScrim", spec.middleScrimAlpha)
        shader.setFloatUniform("uBottomScrim", spec.bottomScrimAlpha)

        canvas.drawRect(
            0f,
            0f,
            outputWidth,
            outputHeight,
            Paint().apply { this.shader = shader },
        )
        true
    }.getOrDefault(false)
}

private const val ANDROID_LYRICS_SHARE_BLUR_SIZE_PX = 192
private const val ANDROID_LYRICS_SHARE_ARTWORK_SCALE = 1.08f
private const val ANDROID_LYRICS_SHARE_SINGLE_PASS_AGSL = """
uniform shader cover;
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

private data class AndroidFittedLyricsLayout(
    val layout: StaticLayout,
)

private fun fitAndroidLyricsLayout(
    text: String,
    widthPx: Int,
    textColor: Int,
    baseFontSizePx: Float,
    baseLineSpacingExtraPx: Float,
    maxTotalHeight: Int,
    fixedHeight: Int,
    minFontScale: Float,
    shrinkStep: Float,
    typeface: Typeface?,
): AndroidFittedLyricsLayout {
    var fontSizePx = baseFontSizePx
    var lineSpacingExtraPx = baseLineSpacingExtraPx
    val minFontSizePx = (baseFontSizePx * minFontScale).coerceAtLeast(1f)
    while (true) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = fontSizePx
            isFakeBoldText = false
            this.typeface = typeface
        }
        val layout = createTextLayout(
            text = text,
            paint = paint,
            widthPx = widthPx,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            lineSpacingExtraPx = lineSpacingExtraPx,
        )
        if (fixedHeight + layout.height <= maxTotalHeight || fontSizePx <= minFontSizePx) {
            return AndroidFittedLyricsLayout(layout = layout)
        }
        val nextFontSizePx = (fontSizePx * shrinkStep).coerceAtLeast(minFontSizePx)
        if (nextFontSizePx == fontSizePx) {
            return AndroidFittedLyricsLayout(layout = layout)
        }
        fontSizePx = nextFontSizePx
        lineSpacingExtraPx = (lineSpacingExtraPx * shrinkStep).coerceAtLeast(0f)
    }
}

private suspend fun resolveAndroidLyricsShareTypeface(
    fontLibraryPlatformService: LyricsShareFontLibraryPlatformService,
    fontKey: String?,
): Typeface? {
    val normalizedFontKey = fontKey?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val fontPath = fontLibraryPlatformService.resolveImportedFontPath(normalizedFontKey).getOrNull()
    if (!fontPath.isNullOrBlank()) {
        return runCatching { Typeface.createFromFile(fontPath) }.getOrNull()
    }

    return runCatching { Typeface.create(normalizedFontKey, Typeface.NORMAL) }.getOrNull()
}

private fun createTextLayout(
    text: String,
    paint: TextPaint,
    widthPx: Int,
    alignment: Layout.Alignment,
    lineSpacingExtraPx: Float,
): StaticLayout {
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx)
        .setAlignment(alignment)
        .setIncludePad(false)
        .setLineSpacing(lineSpacingExtraPx, 1f)
        .build()
}

private fun ensurePngFileName(name: String): String {
    val normalized = name.trim().ifBlank { "lynmusic-lyrics-share.png" }
    return if (normalized.endsWith(".png", ignoreCase = true)) normalized else "$normalized.png"
}
