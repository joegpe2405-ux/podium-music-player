package android.text.format

import android.content.Context
import java.text.DateFormat as JavaDateFormat
import java.text.SimpleDateFormat
import java.util.Locale

/** Desktop stand-in: follows the system locale's short time pattern. */
object DateFormat {
    @JvmStatic
    fun is24HourFormat(@Suppress("UNUSED_PARAMETER") context: Context?): Boolean {
        val pattern = (JavaDateFormat.getTimeInstance(JavaDateFormat.SHORT, Locale.getDefault()) as? SimpleDateFormat)?.toPattern()
        return pattern == null || 'H' in pattern || 'k' in pattern
    }
}
