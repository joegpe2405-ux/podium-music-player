package app.podium

import app.podium.player.api.RemoteAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * On Windows no other app plays Podium's songs: YouTube Music plays in Podium itself, so there is
 * no app to hand songs to, open or allow.
 */
class NoRemotePlayback {
    val access: StateFlow<RemoteAccess> = MutableStateFlow(RemoteAccess.NO_APP)
    fun refresh() = Unit
    fun openApp() = Unit
}
