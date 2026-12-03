package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * Desktop "back" (Escape, the mouse's back button): the most recently composed, enabled handler
 * takes it, as Android's OnBackPressedDispatcher does. The window calls [BackDispatcher.dispatch].
 */
object BackDispatcher {
    internal class Entry(var enabled: Boolean, var onBack: () -> Unit)

    private val entries = ArrayList<Entry>()

    internal fun add(e: Entry) = synchronized(entries) { entries += e }
    internal fun remove(e: Entry) = synchronized(entries) { entries -= e }

    /** True when a handler took it; false means nothing on screen wanted "back". */
    fun dispatch(): Boolean {
        val top = synchronized(entries) { entries.lastOrNull { it.enabled } } ?: return false
        top.onBack()
        return true
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    val entry = remember { BackDispatcher.Entry(enabled) { current.value() } }
    SideEffect { entry.enabled = enabled }
    DisposableEffect(entry) {
        BackDispatcher.add(entry)
        onDispose { BackDispatcher.remove(entry) }
    }
}
