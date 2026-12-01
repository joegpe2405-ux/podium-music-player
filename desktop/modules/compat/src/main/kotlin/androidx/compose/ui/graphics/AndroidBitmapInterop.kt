package androidx.compose.ui.graphics

import android.graphics.Bitmap
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

// Desktop versions of Compose's Android-only Bitmap interop, over the stand-in [Bitmap].

// Values held weakly too: the Bitmap keeps its drawn copy, which is the key here.
private val fromAndroid: MutableMap<ImageBitmap, WeakReference<Bitmap>> = Collections.synchronizedMap(WeakHashMap())

/**
 * The pixels as a premultiplied Skia bitmap; `asAndroidBitmap` on the result gives back this
 * [Bitmap]. Made once per change to the pixels: Compose calls this while composing (artwork,
 * covers), and converting every pixel on each call made scrolling and screen changes stutter.
 */
fun Bitmap.asImageBitmap(): ImageBitmap {
    val generation = generation
    drawn?.let { (made, image) -> if (made == generation) return image as ImageBitmap }
    val skia = toSkiaPremul()
    skia.setImmutable()
    return skia.asComposeImageBitmap().also {
        fromAndroid[it] = WeakReference(this)
        drawn = generation to it
    }
}

/** The ARGB pixels of an [ImageBitmap], as the stand-in [Bitmap]. */
fun ImageBitmap.asAndroidBitmap(): Bitmap {
    fromAndroid[this]?.get()?.let { return it }
    val pixels = IntArray(width * height)
    readPixels(pixels)
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).also { fromAndroid[this] = WeakReference(it) }
}
