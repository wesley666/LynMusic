package top.iwesley.lyn.music.platform

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import top.iwesley.lyn.music.core.model.PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
import top.iwesley.lyn.music.core.model.generatePlaybackBackgroundDitherTilePixels

private object SharedJvmPlaybackBackgroundDither {
    val compositeEffect: RuntimeEffect? by lazy {
        runCatching { RuntimeEffect.makeForShader(SKSL_SINGLE_PASS_COMPOSITE) }.getOrNull()
    }
    val skslShader: Shader? by lazy { createSkslDitherShaderOrNull() }
    val fallbackBrush: Brush by lazy { createTileFallbackDitherBrush() }
}

actual fun supportsSinglePassPlaybackBackgroundShader(nativeHandle: Any?): Boolean =
    SharedJvmPlaybackBackgroundDither.compositeEffect != null && nativeHandle is JvmFloatBlurredBackground

actual fun DrawScope.drawPreparedPlaybackBackgroundSinglePass(
    blurredBitmap: ImageBitmap,
    nativeHandle: Any?,
    baseColor: Color,
    coverAlpha: Float,
    artworkScale: Float,
    uniformScrimAlpha: Float,
    topScrimAlpha: Float,
    middleScrimAlpha: Float,
    bottomScrimAlpha: Float,
): Boolean {
    val f16Handle = nativeHandle as? JvmFloatBlurredBackground ?: return false
    if (size.width <= 0f || size.height <= 0f) return false
    return runCatching {
        var rendered = false
        drawIntoCanvas { canvas ->
            rendered = drawSkiaSinglePassComposite(
                canvas = canvas.skiaCanvas,
                width = size.width,
                height = size.height,
                f16Image = f16Handle.f16Image,
                imgWidth = f16Handle.width.toFloat(),
                imgHeight = f16Handle.height.toFloat(),
                baseColor = baseColor,
                coverAlpha = coverAlpha,
                artworkScale = artworkScale,
                uniformScrimAlpha = uniformScrimAlpha,
                topScrimAlpha = topScrimAlpha,
                middleScrimAlpha = middleScrimAlpha,
                bottomScrimAlpha = bottomScrimAlpha,
            )
        }
        rendered
    }.getOrDefault(false)
}

internal fun drawSkiaSinglePassComposite(
    canvas: SkiaCanvas,
    width: Float,
    height: Float,
    f16Image: Image,
    imgWidth: Float,
    imgHeight: Float,
    baseColor: Color,
    coverAlpha: Float,
    artworkScale: Float,
    uniformScrimAlpha: Float,
    topScrimAlpha: Float,
    middleScrimAlpha: Float,
    bottomScrimAlpha: Float,
): Boolean {
    val effect = SharedJvmPlaybackBackgroundDither.compositeEffect ?: return false
    if (width <= 0f || height <= 0f || imgWidth <= 0f || imgHeight <= 0f) return false

    val totalScale = max(width / imgWidth, height / imgHeight) * artworkScale
    val tx = (width - imgWidth * totalScale) * 0.5f
    val ty = (height - imgHeight * totalScale) * 0.5f
    val localMatrix = Matrix33.makeTranslate(tx, ty).makeConcat(Matrix33.makeScale(totalScale, totalScale))

    val uniformBytes = ByteBuffer.allocate(10 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        putFloat(width)
        putFloat(height)
        putFloat(baseColor.red)
        putFloat(baseColor.green)
        putFloat(baseColor.blue)
        putFloat(coverAlpha)
        putFloat(uniformScrimAlpha)
        putFloat(topScrimAlpha)
        putFloat(middleScrimAlpha)
        putFloat(bottomScrimAlpha)
    }.array()

    return Data.makeFromBytes(uniformBytes).use { uniformData ->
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
                    canvas.drawRect(Rect.makeWH(width, height), paint)
                }
            }
        }
        true
    }
}

actual fun DrawScope.drawPlaybackBackgroundDither() {
    val shader = SharedJvmPlaybackBackgroundDither.skslShader
    if (shader != null) {
        drawIntoCanvas { canvas ->
            Paint().use { paint ->
                paint.shader = shader
                canvas.skiaCanvas.drawRect(Rect.makeWH(size.width, size.height), paint)
            }
        }
    } else {
        drawRect(brush = SharedJvmPlaybackBackgroundDither.fallbackBrush)
    }
}

internal fun createSkslDitherShaderOrNull(): Shader? {
    return runCatching {
        RuntimeEffect.makeForShader(SKSL_SCREEN_SPACE_DITHER).use { effect ->
            effect.makeShader(
                uniforms = null,
                children = null,
                localMatrix = null,
            )
        }
    }.getOrNull()
}

private fun createTileFallbackDitherBrush(): Brush {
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
    val tile = Image.makeRaster(info, rgbaBytes, size * 4).use { it.toComposeImageBitmap() }
    return ShaderBrush(
        ImageShader(
            image = tile,
            tileModeX = TileMode.Repeated,
            tileModeY = TileMode.Repeated,
        ),
    )
}

private const val SKSL_SINGLE_PASS_COMPOSITE = """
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

private const val SKSL_SCREEN_SPACE_DITHER = """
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
