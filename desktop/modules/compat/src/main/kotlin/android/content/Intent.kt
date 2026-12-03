package android.content

import android.net.Uri

/**
 * Desktop stand-in for the one kind of intent shared code starts: "view this address", which opens
 * the computer's browser (or the file's own app) through [Context.startActivity].
 */
class Intent(val action: String? = null, val data: Uri? = null) {
    private var flags = 0

    fun addFlags(flags: Int): Intent = apply { this.flags = this.flags or flags }

    companion object {
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val FLAG_GRANT_READ_URI_PERMISSION = 0x00000001
    }
}

class ActivityNotFoundException(message: String? = null) : RuntimeException(message)
