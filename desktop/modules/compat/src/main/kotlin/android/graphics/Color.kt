package android.graphics

/** Desktop stand-in for Android's packed ARGB colour helpers. */
object Color {
    const val BLACK: Int = -0x1000000
    const val WHITE: Int = -0x1
    const val TRANSPARENT: Int = 0
    const val RED: Int = -0x10000
    const val GREEN: Int = -0xff0100
    const val BLUE: Int = -0xffff01
    const val GRAY: Int = -0x777778

    @JvmStatic fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    @JvmStatic fun rgb(red: Int, green: Int, blue: Int): Int = argb(255, red, green, blue)
    @JvmStatic fun alpha(color: Int): Int = color ushr 24
    @JvmStatic fun red(color: Int): Int = (color shr 16) and 0xFF
    @JvmStatic fun green(color: Int): Int = (color shr 8) and 0xFF
    @JvmStatic fun blue(color: Int): Int = color and 0xFF

    @JvmStatic fun parseColor(text: String): Int {
        require(text.startsWith("#")) { "Unknown color" }
        val v = text.substring(1).toLong(16)
        return when (text.length) {
            7 -> (v or 0xFF000000).toInt()
            9 -> v.toInt()
            else -> throw IllegalArgumentException("Unknown color")
        }
    }
}
