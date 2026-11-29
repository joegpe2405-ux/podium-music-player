package app.podium

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.podium.core.interaction.HapticEngine
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

// PodiumApp's pieces that differ on Windows.

/** A computer doesn't vibrate: the engine answers every effect with nothing. */
@Composable
internal fun rememberAppHapticEngine(): HapticEngine = remember { HapticEngine() }

/** The window's frame is the system's own; nothing to tint. */
@Composable
internal fun SystemBarIcons(@Suppress("UNUSED_PARAMETER") darkIcons: Boolean) {}

/** Windows has no share sheet: the song and its link go to the clipboard, ready to paste. */
internal fun shareText(@Suppress("UNUSED_PARAMETER") context: Context, text: String, @Suppress("UNUSED_PARAMETER") title: String) {
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}
