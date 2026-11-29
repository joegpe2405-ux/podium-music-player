package app.podium.player.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Desktop version of player/service/.../AudioOutputMonitor.kt: same types. A PC plays through
// whatever Windows' default output is; Podium can't tell headphones from speakers there.

enum class AudioRoute { SPEAKER, WIRED, BLUETOOTH, OTHER }

data class AudioOutputState(val route: AudioRoute, val muted: Boolean)

class AudioOutputMonitor {
    private val _state = MutableStateFlow(AudioOutputState(AudioRoute.OTHER, muted = false))
    val state: StateFlow<AudioOutputState> = _state.asStateFlow()

    fun refresh() = Unit
}
