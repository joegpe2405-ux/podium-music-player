package app.podium.feature.settings

import androidx.compose.ui.platform.Clipboard

// Android-only (the desktop build has its own ClipboardText.desktop.kt).

/** The clipboard's first item as text, if it has one. */
internal suspend fun Clipboard.pastedText(): String? =
    getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
