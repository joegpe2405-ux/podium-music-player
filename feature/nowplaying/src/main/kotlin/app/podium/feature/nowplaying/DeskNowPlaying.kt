package app.podium.feature.nowplaying

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podium.core.designsystem.symbol.PodiumSymbol
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.type.PodiumText

/**
 * Now Playing on the computer (D-112, owner 2026-12-02): a desktop player's proportions. The cover
 * leads, the song under it in small type with its own keys beside it, the seek bar as wide as the
 * cover, and the transport beneath: shuffle, previous, the orb, next, repeat. Everything is sized
 * from the cover, so the column keeps its proportions at any window size.
 */
@Composable
internal fun DeskPortrait(p: NowPlayingParts, cover: Dp) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val density = LocalDensity.current
    fun sp(of: Float) = with(density) { (cover * of).toSp() }
    val key = cover * 0.13f
    val glyph = cover * 0.06f
    val small = cover * 0.1f

    // Every key wears the display's material, as the rest of Now Playing does (owner, 2026-12-02).
    @Composable
    fun Housed(diameter: Dp, content: @Composable () -> Unit) {
        Box(Modifier.size(diameter).keyHousing(CircleShape, pressed = { false }), contentAlignment = Alignment.Center) { content() }
    }

    @Composable
    fun Toggle(action: Action, diameter: Dp = key) = Housed(diameter) {
        val (symbol, label, on) = actionLook(p, action)
        ControlButton(
            symbol, label, iconSize = glyph, width = diameter,
            onClick = {
                p.touched()
                p.perform(action)
            },
            tint = if (on == true) colors.labelPrimary else colors.labelSecondary,
            toggled = on,
        )
    }

    Column(Modifier.width(cover)) {
        Box(Modifier.size(cover)) { ArtworkStage(p, cover, cover) }
        Spacer(Modifier.height(cover * 0.05f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PodiumText(p.item.title, type.nowPlayingTitle, colors.labelPrimary, fontSize = sp(0.058f))
                val detail = listOfNotNull(p.item.artistDisplay.takeIf { it.isNotBlank() }, p.item.albumTitle?.takeIf { it.isNotBlank() }).joinToString(" — ")
                if (detail.isNotEmpty()) PodiumText(detail, type.nowPlayingSubtitle, colors.labelSecondary, fontSize = sp(0.045f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(cover * 0.02f)) {
                Toggle(Action.Favorite, small)
                Toggle(Action.Queue, small)
                Toggle(Action.More, small)
            }
        }
        Spacer(Modifier.height(cover * 0.02f))
        NowPlayingProgress(p)
        Spacer(Modifier.height(cover * 0.03f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Toggle(Action.Shuffle)
            Housed(key * 1.25f) {
                ControlButton(PodiumSymbol.Previous, "Previous track", iconSize = glyph * 1.3f, width = key * 1.25f, onClick = {
                    p.touched()
                    p.controller.previous()
                })
            }
            OrbKey(p, cover * 0.2f)
            Housed(key * 1.25f) {
                ControlButton(PodiumSymbol.Next, "Next track", iconSize = glyph * 1.3f, width = key * 1.25f, onClick = {
                    p.touched()
                    p.controller.next()
                })
            }
            Toggle(Action.Repeat)
        }
    }
}

/** How tall [DeskPortrait] is for each unit of its cover's width, and what it takes besides. */
internal const val DeskPortraitRatio = 1.5f
internal val DeskPortraitExtra = 48.dp
