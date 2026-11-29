package android.graphics

/**
 * Desktop stand-in for the subset of Android's Bitmap the shared code uses: an ARGB_8888 pixel
 * buffer that can be created, scaled, read and handed to Compose (`asImageBitmap`).
 */
class Bitmap internal constructor(
    private val w: Int,
    private val h: Int,
    internal val pixels: IntArray,
) {
    enum class Config { ARGB_8888, RGB_565, ALPHA_8, HARDWARE, RGBA_F16 }

    val width: Int get() = w
    val height: Int get() = h
    val config: Config get() = Config.ARGB_8888
    var isRecycled: Boolean = false
        private set

    fun getPixel(x: Int, y: Int): Int = pixels[y * w + x]

    fun setPixel(x: Int, y: Int, color: Int) {
        pixels[y * w + x] = color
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
