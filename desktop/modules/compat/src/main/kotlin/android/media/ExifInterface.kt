package android.media

import java.io.InputStream

/**
 * Desktop stand-in for the bit of Android's ExifInterface Podium reads: a JPEG's orientation tag.
 * Anything else (or a picture without EXIF) reads as the default.
 */
class ExifInterface(stream: InputStream) {
    private val orientation: Int = runCatching { readOrientation(stream.readNBytes(256 * 1024)) }.getOrNull() ?: ORIENTATION_NORMAL

    fun getAttributeInt(tag: String, defaultValue: Int): Int = if (tag == TAG_ORIENTATION) orientation else defaultValue

    private fun readOrientation(b: ByteArray): Int? {
        fun u16(i: Int, le: Boolean) = if (le) (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        else ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        fun u32(i: Int, le: Boolean) = if (le) u16(i, true) or (u16(i + 2, true) shl 16) else (u16(i, false) shl 16) or u16(i + 2, false)
        if (b.size < 4 || (b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return null
        var i = 2
        while (i + 4 < b.size) {
            if ((b[i].toInt() and 0xFF) != 0xFF) return null
            val marker = b[i + 1].toInt() and 0xFF
            val len = u16(i + 2, false)
            if (marker == 0xE1 && String(b, i + 4, 4, Charsets.US_ASCII) == "Exif") {
                val tiff = i + 10
                val le = b[tiff].toInt() == 'I'.code
                val ifd = tiff + u32(tiff + 4, le)
                val count = u16(ifd, le)
                for (e in 0 until count) {
                    val entry = ifd + 2 + e * 12
                    if (entry + 12 > b.size) return null
                    if (u16(entry, le) == 0x0112) return u16(entry + 8, le)
                }
                return null
            }
            if (marker == 0xDA) return null
            i += 2 + len
        }
        return null
    }

    companion object {
        const val TAG_ORIENTATION = "Orientation"
        const val ORIENTATION_UNDEFINED = 0
        const val ORIENTATION_NORMAL = 1
        const val ORIENTATION_FLIP_HORIZONTAL = 2
        const val ORIENTATION_ROTATE_180 = 3
        const val ORIENTATION_FLIP_VERTICAL = 4
        const val ORIENTATION_TRANSPOSE = 5
        const val ORIENTATION_ROTATE_90 = 6
        const val ORIENTATION_TRANSVERSE = 7
        const val ORIENTATION_ROTATE_270 = 8
    }
}
