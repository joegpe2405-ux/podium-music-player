package android.graphics

import java.io.InputStream

/** Desktop stand-in for Android's BitmapFactory: Skia decodes (PNG, JPEG, WebP, GIF, BMP). */
object BitmapFactory {
    class Options {
        @JvmField var inJustDecodeBounds = false
        @JvmField var inSampleSize = 1
        @JvmField var inPreferredConfig: Bitmap.Config = Bitmap.Config.ARGB_8888
        @JvmField var outWidth = -1
        @JvmField var outHeight = -1
        @JvmField var outMimeType: String? = null
    }

    @JvmStatic
    fun decodeByteArray(data: ByteArray, offset: Int, length: Int, opts: Options? = null): Bitmap? {
        val bytes = if (offset == 0 && length == data.size) data else data.copyOfRange(offset, offset + length)
        val image = try {
            org.jetbrains.skia.Image.makeFromEncoded(bytes)
        } catch (_: Exception) {
            return null
        }
        opts?.outWidth = image.width
        opts?.outHeight = image.height
        if (opts?.inJustDecodeBounds == true) return null
        val skia = org.jetbrains.skia.Bitmap()
        skia.allocPixels(org.jetbrains.skia.ImageInfo.makeN32(image.width, image.height, org.jetbrains.skia.ColorAlphaType.PREMUL))
        if (!image.readPixels(skia, 0, 0)) return null
        val full = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        full.loadFromSkiaPremul(skia)
        val sample = (opts?.inSampleSize ?: 1).coerceAtLeast(1)
        if (sample == 1) return full
        return Bitmap.createScaledBitmap(full, (image.width / sample).coerceAtLeast(1), (image.height / sample).coerceAtLeast(1), true)
    }

    @JvmStatic
    fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? = decodeByteArray(data, offset, length, null)

    @JvmStatic
    fun decodeStream(stream: InputStream?, outPadding: Rect? = null, opts: Options? = null): Bitmap? {
        val bytes = stream?.readBytes() ?: return null
        return decodeByteArray(bytes, 0, bytes.size, opts)
    }

    @JvmStatic
    fun decodeStream(stream: InputStream?): Bitmap? = decodeStream(stream, null, null)

    @JvmStatic
    fun decodeFile(path: String, opts: Options? = null): Bitmap? =
        runCatching { java.io.File(path).readBytes() }.getOrNull()?.let { decodeByteArray(it, 0, it.size, opts) }

    @JvmStatic
    fun decodeFile(path: String): Bitmap? = decodeFile(path, null)
}

/** Desktop stand-in for Android's integer Rect (only passed through here). */
class Rect(@JvmField var left: Int = 0, @JvmField var top: Int = 0, @JvmField var right: Int = 0, @JvmField var bottom: Int = 0)
