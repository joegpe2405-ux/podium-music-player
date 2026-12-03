package android.content

import android.net.Uri
import java.io.InputStream

/** Desktop stand-in: a Uri is a file the listener chose; access never needs to be kept. */
object ContentResolver {
    fun openInputStream(uri: Uri): InputStream? = uri.toFile()?.takeIf { it.isFile }?.inputStream()

    fun takePersistableUriPermission(uri: Uri, modeFlags: Int) {}

    fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {}
}
