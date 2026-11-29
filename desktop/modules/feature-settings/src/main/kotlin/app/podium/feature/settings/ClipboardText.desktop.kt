package app.podium.feature.settings

import androidx.compose.ui.platform.Clipboard
import java.awt.datatransfer.DataFlavor

/** The clipboard's text, if it holds any (AWT's string flavour). */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.pastedText(): String? {
    val transferable = getClipEntry()?.nativeClipEntry as? java.awt.datatransfer.Transferable ?: return null
    return if (transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) transferable.getTransferData(DataFlavor.stringFlavor) as? String else null
}
