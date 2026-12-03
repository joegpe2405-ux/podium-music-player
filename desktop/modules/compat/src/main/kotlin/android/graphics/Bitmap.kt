package android.graphics

/**
 * Desktop stand-in for the subset of Android's Bitmap the shared code uses: an ARGB_8888 pixel
 * buffer that can be created, scaled, read and handed to Compose (`asImageBitmap`).
 */
class Bitmap internal constructor(
    private val w: Int,
    private val h: Int,
    internal val pixels: IntArray,
    /** Made by [extractAlpha]: only the alpha counts, drawn in the paint's colour. */
    internal val alphaOnly: Boolean = false,
) {
    enum class CompressFormat { JPEG, PNG, WEBP, WEBP_LOSSY, WEBP_LOSSLESS }

    /** Bumped by every write to [pixels], so a drawn copy knows when it is stale. */
    @Volatile internal var generation = 0

    /** The last drawn copy (an ImageBitmap) and the [generation] it was made from. */
    @Volatile internal var drawn: Pair<Int, Any>? = null

    val byteCount: Int get() = w * h * 4
    val allocationByteCount: Int get() = byteCount
    val isMutable: Boolean get() = true

    fun extractAlpha(): Bitmap = Bitmap(w, h, IntArray(w * h) { pixels[it] and 0xFF000000.toInt() }, alphaOnly = true)

    /** Encodes through Skia (PNG keeps alpha; JPEG and WebP at [quality]). */
    fun compress(format: CompressFormat, quality: Int, stream: java.io.OutputStream): Boolean {
        val image = org.jetbrains.skia.Image.makeFromBitmap(toSkiaPremul().apply { setImmutable() })
        val skiaFormat = when (format) {
            CompressFormat.JPEG -> org.jetbrains.skia.EncodedImageFormat.JPEG
            CompressFormat.PNG -> org.jetbrains.skia.EncodedImageFormat.PNG
            else -> org.jetbrains.skia.EncodedImageFormat.WEBP
        }
        val data = image.encodeToData(skiaFormat, quality) ?: return false
        stream.write(data.bytes)
        return true
    }

    /** A premultiplied Skia copy of these pixels, for drawing. */
    internal fun toSkiaPremul(): org.jetbrains.skia.Bitmap {
        val skia = org.jetbrains.skia.Bitmap()
        skia.allocPixels(org.jetbrains.skia.ImageInfo.makeN32(w, h, org.jetbrains.skia.ColorAlphaType.PREMUL))
        val bytes = ByteArray(w * h * 4)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            bytes[i * 4] = ((c and 0xFF) * a / 255).toByte()
            bytes[i * 4 + 1] = (((c shr 8) and 0xFF) * a / 255).toByte()
            bytes[i * 4 + 2] = (((c shr 16) and 0xFF) * a / 255).toByte()
            bytes[i * 4 + 3] = a.toByte()
        }
        skia.installPixels(bytes)
        return skia
    }

    /** Takes the pixels back from a premultiplied Skia bitmap of the same size. */
    internal fun loadFromSkiaPremul(skia: org.jetbrains.skia.Bitmap) {
        val bytes = skia.readPixels() ?: return
        generation++
        for (i in pixels.indices) {
            val a = bytes[i * 4 + 3].toInt() and 0xFF
            if (a == 0) {
                pixels[i] = 0
                continue
            }
            val b = ((bytes[i * 4].toInt() and 0xFF) * 255 / a).coerceAtMost(255)
            val g = ((bytes[i * 4 + 1].toInt() and 0xFF) * 255 / a).coerceAtMost(255)
            val r = ((bytes[i * 4 + 2].toInt() and 0xFF) * 255 / a).coerceAtMost(255)
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    enum class Config { ARGB_8888, RGB_565, ALPHA_8, HARDWARE, RGBA_F16 }

    val width: Int get() = w
    val height: Int get() = h
    val config: Config get() = Config.ARGB_8888
    var isRecycled: Boolean = false
        private set

    fun getPixel(x: Int, y: Int): Int = pixels[y * w + x]

    fun setPixel(x: Int, y: Int, color: Int) {
        pixels[y * w + x] = color
        generation++
    }

    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        for (row in 0 until height) {
            System.arraycopy(pixels, (y + row) * w + x, out, offset + row * stride, width)
        }
    }

    fun setPixels(src: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        for (row in 0 until height) {
            System.arraycopy(src, offset + row * stride, pixels, (y + row) * w + x, width)
        }
        generation++
    }

    fun copy(config: Config, isMutable: Boolean): Bitmap = Bitmap(w, h, pixels.copyOf())

    fun recycle() {
        isRecycled = true
    }

    companion object {
        @JvmStatic
        fun createBitmap(width: Int, height: Int, config: Config): Bitmap = Bitmap(width, height, IntArray(width * height))

        @JvmStatic
        fun createBitmap(colors: IntArray, width: Int, height: Int, config: Config): Bitmap =
            Bitmap(width, height, colors.copyOf(width * height))

        @JvmStatic
        fun createBitmap(src: Bitmap, x: Int, y: Int, width: Int, height: Int): Bitmap {
            val out = IntArray(width * height)
            src.getPixels(out, 0, width, x, y, width, height)
            return Bitmap(width, height, out)
        }

        /** [src]'s region turned by [matrix] (rotations, flips, scales), as Android's. */
        @JvmStatic
        fun createBitmap(src: Bitmap, x: Int, y: Int, width: Int, height: Int, matrix: Matrix?, filter: Boolean): Bitmap {
            val region = if (x == 0 && y == 0 && width == src.w && height == src.h) src else createBitmap(src, x, y, width, height)
            if (matrix == null || matrix.isIdentity) return region
            val bounds = matrix.mapRect(0f, 0f, width.toFloat(), height.toFloat())
            val outW = kotlin.math.round(bounds[2] - bounds[0]).toInt().coerceAtLeast(1)
            val outH = kotlin.math.round(bounds[3] - bounds[1]).toInt().coerceAtLeast(1)
            val out = createBitmap(outW, outH, Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.translate(-bounds[0], -bounds[1])
            canvas.concat(matrix)
            canvas.drawBitmap(region, 0f, 0f, Paint(if (filter) Paint.FILTER_BITMAP_FLAG else 0))
            return out
        }

        /** Box-filtered (when shrinking) or nearest (when growing) resample. */
        @JvmStatic
        fun createScaledBitmap(src: Bitmap, dstWidth: Int, dstHeight: Int, filter: Boolean): Bitmap {
            if (dstWidth == src.w && dstHeight == src.h) return src
            val out = IntArray(dstWidth * dstHeight)
            for (dy in 0 until dstHeight) {
                val y0 = dy * src.h / dstHeight
                val y1 = maxOf(y0 + 1, (dy + 1) * src.h / dstHeight)
                for (dx in 0 until dstWidth) {
                    val x0 = dx * src.w / dstWidth
                    val x1 = maxOf(x0 + 1, (dx + 1) * src.w / dstWidth)
                    if (!filter || (x1 - x0 == 1 && y1 - y0 == 1)) {
                        out[dy * dstWidth + dx] = src.pixels[y0 * src.w + x0]
                        continue
                    }
                    var a = 0L; var r = 0L; var g = 0L; var b = 0L
                    for (y in y0 until y1) for (x in x0 until x1) {
                        val c = src.pixels[y * src.w + x]
                        a += (c ushr 24) and 0xFF; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                    }
                    val n = (x1 - x0) * (y1 - y0)
                    out[dy * dstWidth + dx] = ((a / n).toInt() shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
                }
            }
            return Bitmap(dstWidth, dstHeight, out)
        }
    }
}
