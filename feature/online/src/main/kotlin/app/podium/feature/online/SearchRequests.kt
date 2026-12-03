package app.podium.feature.online

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Searches asked for from outside the Search screen (D-112: the desk's search bar). The screen
 * takes the latest one as its query; nothing else reads it.
 */
class SearchRequests {
    private val pending = MutableStateFlow<String?>(null)
    val requests: StateFlow<String?> get() = pending

    fun request(query: String) {
        pending.value = query
    }

    /** The waiting query, now taken. */
    fun take(): String? = pending.value.also { pending.value = null }
}

/** Where searches from outside the screen arrive; null where nothing asks (the phone). */
val LocalSearchRequests = staticCompositionLocalOf<SearchRequests?> { null }
