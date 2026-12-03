package app.podium.feature.nowplaying

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * Now Playing on the computer (D-112, owner 2026-12-02): only the cover. The song's keys and its
 * seek bar live on the player's bar across the window's foot, so nothing is shown twice.
 */
@Composable
internal fun DeskPortrait(p: NowPlayingParts, cover: Dp) {
    Box(Modifier.size(cover)) { ArtworkStage(p, cover, cover) }
}
