package top.iwesley.lyn.music.core.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Computes an offline blur radius proportional to the artwork's longest edge,
 * matching a gentle atmospheric blur (~5% of image size) that keeps the cover's
 * silhouette and color zones recognizable without harsh typography or borders.
 */
fun resolveArtworkBlurRadius(
    width: Int,
    height: Int,
    radiusFraction: Float = DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION,
): Int {
    if (width <= 1 || height <= 1 || !radiusFraction.isFinite() || radiusFraction <= 0f) {
        return 0
    }
    val longestEdge = max(width, height)
    return (longestEdge * radiusFraction).roundToInt().coerceIn(MIN_ARTWORK_BLUR_RADIUS, MAX_ARTWORK_BLUR_RADIUS)
}

/**
 * Fast O(width * height) 3-pass separable box blur approximating a Gaussian kernel
 * with clamp-to-edge boundary handling (no dark or transparent border bleeding).
 *
 * All intermediate horizontal and vertical passes run in floating-point precision
 * (with Double sliding-window accumulators) to avoid 6x 8-bit integer truncation
 * banding, and quantize cleanly without baking high-frequency noise into the low-res
 * texture (dithering is applied at 1:1 physical screen pixels during compositing).
 */
fun blurArgbPixelsClampToEdge(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
): IntArray {
    val expectedSize = width * height
    if (width <= 0 || height <= 0 || pixels.size < expectedSize) return IntArray(0)
    if (radius <= 0 || (width == 1 && height == 1)) return pixels.copyOf(expectedSize)

    val floatRgba = blurArgbPixelsClampToEdgeFloat(pixels, width, height, radius)
    return premultipliedFloatRgbaToStraightArgb(floatRgba, expectedSize)
}

/**
 * Converts premultiplied normalized RGBA floats (`[rPre, gPre, bPre, a]` in `0f..1f`)
 * to straight (unpremultiplied) 8-bit ARGB integers.
 */
fun premultipliedFloatRgbaToStraightArgb(
    premultipliedRgba: FloatArray,
    pixelCount: Int,
): IntArray {
    if (pixelCount <= 0 || premultipliedRgba.size < pixelCount * 4) return IntArray(0)
    val output = IntArray(pixelCount)
    var fIdx = 0
    for (i in 0 until pixelCount) {
        val aFloat = premultipliedRgba[fIdx + 3].coerceIn(0f, 1f)
        val a = (aFloat * 255f).roundToInt().coerceIn(0, 255)
        val r: Int
        val g: Int
        val b: Int
        if (aFloat >= 1f / 510f) {
            val invA = 255f / aFloat
            r = (premultipliedRgba[fIdx] * invA).roundToInt().coerceIn(0, 255)
            g = (premultipliedRgba[fIdx + 1] * invA).roundToInt().coerceIn(0, 255)
            b = (premultipliedRgba[fIdx + 2] * invA).roundToInt().coerceIn(0, 255)
        } else {
            r = 0
            g = 0
            b = 0
        }
        output[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        fIdx += 4
    }
    return output
}

/**
 * Unquantized floating-point 3-pass separable box blur with clamp-to-edge boundary
 * handling. Premultiplies RGB by alpha before blurring when transparent pixels exist
 * so translucent edges do not darken or bleed hidden RGB values, returning interleaved
 * premultiplied RGBA floats (`[rPre, gPre, bPre, a]` in `0f..1f`, length
 * `width * height * 4`) ready for packing directly into premultiplied `RGBA_F16`.
 */
fun blurArgbPixelsClampToEdgeFloat(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
): FloatArray {
    val expectedSize = width * height
    if (width <= 0 || height <= 0 || pixels.size < expectedSize) return FloatArray(0)
    val output = FloatArray(expectedSize * 4)
    if (radius <= 0 || (width == 1 && height == 1)) {
        var fIdx = 0
        for (i in 0 until expectedSize) {
            val argb = pixels[i]
            val a = ((argb ushr 24) and 0xFF) / 255f
            output[fIdx] = (((argb ushr 16) and 0xFF) / 255f) * a
            output[fIdx + 1] = (((argb ushr 8) and 0xFF) / 255f) * a
            output[fIdx + 2] = ((argb and 0xFF) / 255f) * a
            output[fIdx + 3] = a
            fIdx += 4
        }
        return output
    }

    var allOpaque = true
    for (i in 0 until expectedSize) {
        if ((pixels[i] ushr 24) != 0xFF) {
            allOpaque = false
            break
        }
    }

    val bufferA = FloatArray(expectedSize)
    val bufferB = FloatArray(expectedSize)

    blurSingleChannelFloatClampIntoRgba(
        sourcePixels = pixels,
        shift = 16,
        channelOffset = 0,
        width = width,
        height = height,
        radius = radius,
        premultiplyByAlpha = !allOpaque,
        primary = bufferA,
        scratch = bufferB,
        output = output,
    )
    blurSingleChannelFloatClampIntoRgba(
        sourcePixels = pixels,
        shift = 8,
        channelOffset = 1,
        width = width,
        height = height,
        radius = radius,
        premultiplyByAlpha = !allOpaque,
        primary = bufferA,
        scratch = bufferB,
        output = output,
    )
    blurSingleChannelFloatClampIntoRgba(
        sourcePixels = pixels,
        shift = 0,
        channelOffset = 2,
        width = width,
        height = height,
        radius = radius,
        premultiplyByAlpha = !allOpaque,
        primary = bufferA,
        scratch = bufferB,
        output = output,
    )
    if (allOpaque) {
        var fIdx = 3
        for (i in 0 until expectedSize) {
            output[fIdx] = 1f
            fIdx += 4
        }
    } else {
        blurSingleChannelFloatClampIntoRgba(
            sourcePixels = pixels,
            shift = 24,
            channelOffset = 3,
            width = width,
            height = height,
            radius = radius,
            premultiplyByAlpha = false,
            primary = bufferA,
            scratch = bufferB,
            output = output,
        )
    }
    return output
}

/**
 * Generates a tileable high-pass micro-dither ARGB tile (default 128x128) used as
 * the 1:1 screen-space anti-banding fallback on platforms without programmable
 * RuntimeShader support (Android 6-12). Uses subtle 1-LSB bipolar alpha values
 * (white alpha <= 1, black alpha <= 3) with non-positive net luminance shift so
 * 8-bit gradient banding is broken without degrading WCAG contrast or adding grain.
 */
fun generatePlaybackBackgroundDitherTilePixels(
    size: Int = PLAYBACK_BACKGROUND_DITHER_TILE_SIZE,
): IntArray {
    if (size <= 0) return IntArray(0)
    val count = size * size
    val raw = FloatArray(count)
    var state = 0x9E3779B9.toInt()
    for (i in 0 until count) {
        state = state xor (state shl 13)
        state = state xor (state ushr 17)
        state = state xor (state shl 5)
        val u = ((state ushr 8) and 0xFFFFFF).toFloat() / 8388608f - 1f
        raw[i] = u
    }

    val highPass = FloatArray(count)
    var maxAbs = 0.0001f
    for (y in 0 until size) {
        val ym = (y - 1 + size) % size
        val yp = (y + 1) % size
        val rowM = ym * size
        val rowC = y * size
        val rowP = yp * size
        for (x in 0 until size) {
            val xm = (x - 1 + size) % size
            val xp = (x + 1) % size
            val blur = (
                raw[rowM + xm] + raw[rowM + x] * 2f + raw[rowM + xp] +
                    raw[rowC + xm] * 2f + raw[rowC + x] * 4f + raw[rowC + xp] * 2f +
                    raw[rowP + xm] + raw[rowP + x] * 2f + raw[rowP + xp]
                ) / 16f
            val hp = raw[rowC + x] - blur
            highPass[rowC + x] = hp
            val absHp = if (hp < 0f) -hp else hp
            if (absHp > maxAbs) maxAbs = absHp
        }
    }

    val pixels = IntArray(count)
    for (i in 0 until count) {
        val normalized = (highPass[i] / maxAbs).coerceIn(-1f, 1f)
        pixels[i] = if (normalized >= 0f) {
            val alpha = (normalized * 1.4f).roundToInt().coerceIn(0, 1)
            (alpha shl 24) or 0x00FFFFFF
        } else {
            val alpha = (-normalized * 2.8f).roundToInt().coerceIn(0, 3)
            alpha shl 24
        }
    }
    return pixels
}

/**
 * Area-averaged box downsample to a small square grid (default 16x16) for stable,
 * noise-resistant artwork color and luminance analysis.
 */
fun downsampleArgbPixels(
    pixels: IntArray,
    sourceWidth: Int,
    sourceHeight: Int,
    targetSize: Int = DEFAULT_ARTWORK_SAMPLE_GRID_SIZE,
): IntArray {
    if (sourceWidth <= 0 || sourceHeight <= 0 || targetSize <= 0 || pixels.size < sourceWidth * sourceHeight) {
        return IntArray(0)
    }
    val output = IntArray(targetSize * targetSize)
    for (ty in 0 until targetSize) {
        val yStart = (ty * sourceHeight) / targetSize
        val yEnd = max(yStart + 1, ((ty + 1) * sourceHeight) / targetSize).coerceAtMost(sourceHeight)
        for (tx in 0 until targetSize) {
            val xStart = (tx * sourceWidth) / targetSize
            val xEnd = max(xStart + 1, ((tx + 1) * sourceWidth) / targetSize).coerceAtMost(sourceWidth)
            var sumA = 0L
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var count = 0L
            for (sy in yStart until yEnd) {
                val rowOffset = sy * sourceWidth
                for (sx in xStart until xEnd) {
                    val argb = pixels[rowOffset + sx]
                    sumA += (argb ushr 24) and 0xFF
                    sumR += (argb ushr 16) and 0xFF
                    sumG += (argb ushr 8) and 0xFF
                    sumB += argb and 0xFF
                    count += 1L
                }
            }
            if (count > 0L) {
                val half = count / 2L
                val a = ((sumA + half) / count).toInt().coerceIn(0, 255)
                val r = ((sumR + half) / count).toInt().coerceIn(0, 255)
                val g = ((sumG + half) / count).toInt().coerceIn(0, 255)
                val b = ((sumB + half) / count).toInt().coerceIn(0, 255)
                output[ty * targetSize + tx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
    return output
}

private fun blurSingleChannelFloatClampIntoRgba(
    sourcePixels: IntArray,
    shift: Int,
    channelOffset: Int,
    width: Int,
    height: Int,
    radius: Int,
    premultiplyByAlpha: Boolean,
    primary: FloatArray,
    scratch: FloatArray,
    output: FloatArray,
) {
    val size = width * height
    if (premultiplyByAlpha) {
        for (i in 0 until size) {
            val argb = sourcePixels[i]
            val alpha = ((argb ushr 24) and 0xFF) / 255f
            primary[i] = ((argb ushr shift) and 0xFF).toFloat() * alpha
        }
    } else {
        for (i in 0 until size) {
            primary[i] = ((sourcePixels[i] ushr shift) and 0xFF).toFloat()
        }
    }
    repeat(BLUR_PASS_COUNT) {
        boxBlurHorizontalFloatClamp(
            source = primary,
            destination = scratch,
            width = width,
            height = height,
            radius = radius,
        )
        boxBlurVerticalFloatClamp(
            source = scratch,
            destination = primary,
            width = width,
            height = height,
            radius = radius,
        )
    }

    var fIdx = channelOffset
    for (i in 0 until size) {
        output[fIdx] = (primary[i] / 255f).coerceIn(0f, 1f)
        fIdx += 4
    }
}

private fun boxBlurHorizontalFloatClamp(
    source: FloatArray,
    destination: FloatArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    val window = (radius * 2 + 1).toDouble()
    val lastX = width - 1
    for (y in 0 until height) {
        val rowOffset = y * width
        var sum = source[rowOffset].toDouble() * (radius + 1)
        for (i in 1..radius) {
            sum += source[rowOffset + min(i, lastX)].toDouble()
        }
        for (x in 0 until width) {
            destination[rowOffset + x] = (sum / window).toFloat()
            val outVal = source[rowOffset + max(0, x - radius)].toDouble()
            val inVal = source[rowOffset + min(lastX, x + radius + 1)].toDouble()
            sum += inVal - outVal
        }
    }
}

private fun boxBlurVerticalFloatClamp(
    source: FloatArray,
    destination: FloatArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    val window = (radius * 2 + 1).toDouble()
    val lastY = height - 1
    for (x in 0 until width) {
        var sum = source[x].toDouble() * (radius + 1)
        for (i in 1..radius) {
            sum += source[min(i, lastY) * width + x].toDouble()
        }
        for (y in 0 until height) {
            destination[y * width + x] = (sum / window).toFloat()
            val outVal = source[max(0, y - radius) * width + x].toDouble()
            val inVal = source[min(lastY, y + radius + 1) * width + x].toDouble()
            sum += inVal - outVal
        }
    }
}

const val DEFAULT_ARTWORK_BLUR_RADIUS_FRACTION: Float = 0.05f
const val DEFAULT_ARTWORK_SAMPLE_GRID_SIZE: Int = 16
const val PLAYBACK_BACKGROUND_DITHER_TILE_SIZE: Int = 128
private const val MIN_ARTWORK_BLUR_RADIUS: Int = 4
private const val MAX_ARTWORK_BLUR_RADIUS: Int = 28
private const val BLUR_PASS_COUNT: Int = 3
