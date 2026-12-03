package android.view

/** Desktop stand-in: Android's default timeouts. */
object ViewConfiguration {
    @JvmStatic fun getLongPressTimeout(): Int = 400
    @JvmStatic fun getDoubleTapTimeout(): Int = 300
    @JvmStatic fun getTapTimeout(): Int = 100
}
