package top.iwesley.lyn.music.platform

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.max
import top.iwesley.lyn.music.core.model.PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
import top.iwesley.lyn.music.core.model.generatePlaybackBackgroundDitherTilePixels

private object SharedAndroidPlaybackBackgroundDither {
    val brush: Brush by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createAgslDitherBrushOrNull()?.let { return@lazy it }
        }
        createTileFallbackDitherBrush()
    }

    val singlePassSupported: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && createAgslCompositeShaderOrNull() != null
    }
}

actual fun supportsSinglePassPlaybackBackgroundShader(nativeHandle: Any?): Boolean =
    SharedAndroidPlaybackBackgroundDither.singlePassSupported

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
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    if (size.width <= 0f || size.height <= 0f) return false
    return drawAgslSinglePassComposite(
        blurredBitmap = blurredBitmap,
        baseColor = baseColor,
        coverAlpha = coverAlpha,
        artworkScale = artworkScale,
        uniformScrimAlpha = uniformScrimAlpha,
        topScrimAlpha = topScrimAlpha,
        middleScrimAlpha = middleScrimAlpha,
        bottomScrimAlpha = bottomScrimAlpha,
    )
}

actual fun DrawScope.drawPlaybackBackgroundDither() {
    drawRect(brush = SharedAndroidPlaybackBackgroundDither.brush)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private val androidAgslCompositeShaderLocal = ThreadLocal<RuntimeShader>()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createAgslCompositeShaderOrNull(): RuntimeShader? {
    return runCatching { RuntimeShader(AGSL_SINGLE_PASS_COMPOSITE) }.getOrNull()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawAgslSinglePassComposite(
    blurredBitmap: ImageBitmap,
    baseColor: Color,
    coverAlpha: Float,
    artworkScale: Float,
    uniformScrimAlpha: Float,
    topScrimAlpha: Float,
    middleScrimAlpha: Float,
    bottomScrimAlpha: Float,
): Boolean {
    return runCatching {
        val shader = androidAgslCompositeShaderLocal.get()
            ?: RuntimeShader(AGSL_SINGLE_PASS_COMPOSITE).also { androidAgslCompositeShaderLocal.set(it) }
        val androidBitmap = blurredBitmap.asAndroidBitmap()
        val imgW = androidBitmap.width.toFloat()
        val imgH = androidBitmap.height.toFloat()
        if (imgW <= 0f || imgH <= 0f) return@runCatching false

        val totalScale = max(size.width / imgW, size.height / imgH) * artworkScale
        val tx = (size.width - imgW * totalScale) * 0.5f
        val ty = (size.height - imgH * totalScale) * 0.5f
        val matrix = Matrix().apply {
            setScale(totalScale, totalScale)
            postTranslate(tx, ty)
        }
        val coverShader = BitmapShader(androidBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
            setLocalMatrix(matrix)
        }
        shader.setInputShader("cover", coverShader)
        shader.setFloatUniform("uWidth", size.width)
        shader.setFloatUniform("uHeight", size.height)
        shader.setFloatUniform("uBaseR", baseColor.red)
        shader.setFloatUniform("uBaseG", baseColor.green)
        shader.setFloatUniform("uBaseB", baseColor.blue)
        shader.setFloatUniform("uCoverAlpha", coverAlpha)
        shader.setFloatUniform("uUniformScrim", uniformScrimAlpha)
        shader.setFloatUniform("uTopScrim", topScrimAlpha)
        shader.setFloatUniform("uMiddleScrim", middleScrimAlpha)
        shader.setFloatUniform("uBottomScrim", bottomScrimAlpha)

        drawRect(brush = ShaderBrush(shader))
        true
    }.getOrDefault(false)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createAgslDitherBrushOrNull(): Brush? {
    return runCatching {
        ShaderBrush(RuntimeShader(AGSL_SCREEN_SPACE_DITHER))
    }.getOrNull()
}

private fun createTileFallbackDitherBrush(): Brush {
    val size = PLAYBACK_BACKGROUND_DITHER_TILE_SIZE
    val pixels = generatePlaybackBackgroundDitherTilePixels(size)
    val tile = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    return ShaderBrush(
        ImageShader(
            image = tile,
            tileModeX = TileMode.Repeated,
            tileModeY = TileMode.Repeated,
        ),
    )
}

private const val AGSL_SINGLE_PASS_COMPOSITE = """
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

private const val AGSL_SCREEN_SPACE_DITHER = """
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
