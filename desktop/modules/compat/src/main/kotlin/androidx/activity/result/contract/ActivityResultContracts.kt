package androidx.activity.result.contract

import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.SwingUtilities

/** A request whose answer comes back later (desktop: a native dialog, never an activity). */
abstract class ActivityResultContract<I, O> {
    abstract fun launch(input: I, callback: (O) -> Unit)
}

object ActivityResultContracts {
    /** The system's file dialog, limited to pictures (Windows' own Open dialog). */
    class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?>() {
        sealed interface VisualMediaType
        data object ImageOnly : VisualMediaType
        data object ImageAndVideo : VisualMediaType
        data object VideoOnly : VisualMediaType

        override fun launch(input: PickVisualMediaRequest, callback: (Uri?) -> Unit) {
            SwingUtilities.invokeLater {
                val dialog = FileDialog(null as Frame?, "Choose a picture", FileDialog.LOAD)
                dialog.file = "*.jpg;*.jpeg;*.png;*.webp;*.gif;*.bmp"
                dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in PICTURES }
                dialog.isVisible = true
                val chosen = dialog.files.firstOrNull() ?: dialog.file?.let { File(dialog.directory, it) }
                callback(chosen?.takeIf { it.isFile }?.let(Uri::fromFile))
            }
        }

        companion object {
            private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        }
    }
}
