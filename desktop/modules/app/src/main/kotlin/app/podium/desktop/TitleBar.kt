package app.podium.desktop

import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.ptr.IntByReference
import java.awt.Window

/**
 * The window's title bar in Podium's colours (D-112), through Windows' own window attributes: dark
 * mode on Windows 10 and 11, and on Windows 11 the bar's exact colour, so it reads as part of the
 * app rather than a white strip. Elsewhere, or on older Windows, it is left as it is.
 */
internal object TitleBar {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36

    fun tint(window: Window, dark: Boolean) {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        runCatching {
            val hwnd = Native.getWindowPointer(window) ?: return
            val set = NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
            fun attribute(attribute: Int, value: Int) {
                set.invokeInt(arrayOf(hwnd, attribute, IntByReference(value), 4))
            }
            attribute(DWMWA_USE_IMMERSIVE_DARK_MODE, if (dark) 1 else 0)
            // COLORREF is 0x00BBGGRR.
            attribute(DWMWA_CAPTION_COLOR, if (dark) 0x001C1A1A else 0x00EFEDED)
            attribute(DWMWA_TEXT_COLOR, if (dark) 0x00F2F2F2 else 0x00222222)
        }
    }
}
