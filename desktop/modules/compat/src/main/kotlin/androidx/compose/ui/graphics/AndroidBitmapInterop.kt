package androidx.compose.ui.graphics

import android.graphics.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ImageInfo
import java.util.Collections
import java.util.WeakHashMap

// Desktop versions of Compose's Android-only Bitmap interop, over the stand-in [Bitmap].

private val fromAndroid: MutableMap<ImageBitmap, Bitmap> = Collections.synchronizedMap(WeakHashMap())

/** Wraps the pixels in a Skia bitmap; `asAndroidBitmap` on the result gives back this [Bitmap]. */
fun Bitmap.asImageBitmap(): ImageBitmap {
    val skia = org.jetbrains.skia.Bitmap()
    skia.allocPixels(ImageInfo.makeN32(width, height, ColorAlphaType.UNPREMUL))
    val bytes = ByteArray(width * height * 4)
    val px = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    // N32 is BGRA on every desktop Skia build.
    for (i in px.indices) {
        val c = px[i]
        bytes[i * 4] = (c and 0xFF).toByte()
        bytes[i * 4 + 1] = ((c shr 8) and 0xFF).toByte()
        bytes[i * 4 + 2] = ((c shr 16) and 0xFF).toByte()
        bytes[i * 4 + 3] = ((c ushr 24) and 0xFF).toByte()
    }
    skia.installPixels(bytes)
    skia.setImmutable()
    return skia.asComposeImageBitmap().also { fromAndroid[it] = this }
}

/** The ARGB pixels of an [ImageBitmap], as the stand-in [Bitmap]. */
fun ImageBitmap.asAndroidBitmap(): Bitmap {
    fromAndroid[this]?.let { return it }
    val pixels = IntArray(width * height)
    readPixels(pixels)
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).also { fromAndroid[this] = it }
}
