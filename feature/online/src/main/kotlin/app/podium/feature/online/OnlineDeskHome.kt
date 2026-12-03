package app.podium.feature.online

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podium.core.common.Outcome
import app.podium.core.designsystem.artwork.ArtworkImage
import app.podium.core.designsystem.component.LoadingScreen
import app.podium.core.designsystem.component.LocalScreenInsets
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.theme.Spacing
import app.podium.core.designsystem.tonal.ContinuousShape
import app.podium.core.designsystem.type.PodiumText
import app.podium.core.model.Track
import app.podium.sources.api.ArtistSummary
import app.podium.sources.api.PlaylistSummary
import app.podium.sources.api.Shelf

/**
 * ONLINE ▸ Home on the desk (D-115): the way a computer's music service greets you. Your likes and
 * your playlists one click away at the top, then each of the service's shelves as a row of large
 * covers, with your listening history in a column at the right. Songs play from the one chosen;
 * playlists, albums and artists open on the paper, which keeps the lists (owner, 2026-12-01).
 */
@Composable
fun OnlineDeskHome(repository: OnlineRepository, actions: OnlineActions, navigate: (OnlinePlace) -> Unit) {
    val status by repository.status.collectAsStateWithLifecycle()
    val current = status ?: return OnlineMessage(null)
    val shelves = rememberRemote(current.account?.name, current.canBrowse) {
        if (current.canBrowse) repository.shelves() else Outcome.Success(emptyList())
    }
    val liked by repository.likedTracks.collectAsStateWithLifecycle(initialValue = emptyList())
    val localPlaylists by repository.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val recent by repository.recentlyPlayed.collectAsStateWithLifecycle(initialValue = emptyList())
    val accountPlaylists = rememberRemote(current.account?.name, current.canLibrary) {
        if (current.canLibrary) repository.libraryPlaylists(0, 8) else Outcome.Success(emptyList())
    }
    val history = rememberRemote(current.account?.name, current.canHistory) {
        if (current.canHistory) repository.accountHistory(0, 12) else Outcome.Success(emptyList())
    }
    val historyTracks = (history as? Remote.Ready)?.value?.map { it.track }.orEmpty().ifEmpty { recent }.take(8)
    val insets = LocalScreenInsets.current

    if (shelves is Remote.Loading) return LoadingScreen()

    Row(Modifier.fillMaxSize().padding(horizontal = Spacing.xl)) {
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(top = insets.top + Spacing.s, bottom = insets.bottom + Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.xl),
        ) {
            // Your likes, and your playlists as quick tiles.
            item(key = "mine") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    LikesBanner(liked) { navigate(OnlinePlace.Liked) }
                    val tiles = (accountPlaylists as? Remote.Ready)?.value.orEmpty().take(4)
                    if (tiles.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                            tiles.forEach { p ->
                                QuickTile(p.title, p.artwork?.uri, Modifier.weight(1f)) {
                                    navigate(OnlinePlace.Collection(p.id, p.title, p.isAlbum))
                                }
                            }
                            repeat(4 - tiles.size) { Spacer(Modifier.weight(1f)) }
                        }
                    } else if (localPlaylists.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                            localPlaylists.take(4).forEach { p ->
                                QuickTile(p.name, null, Modifier.weight(1f)) { navigate(OnlinePlace.MyPlaylist(p.id, p.name)) }
                            }
                            repeat(4 - localPlaylists.take(4).size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            when (shelves) {
                is Remote.Failed -> item(key = "failed") { Box(Modifier.fillMaxWidth().height(240.dp)) { OnlineMessage(shelves.error) } }
                is Remote.Ready -> shelves.value.forEach { shelf ->
                    if (shelf.tracks.isEmpty() && shelf.playlists.isEmpty() && shelf.artists.isEmpty()) return@forEach
                    item(key = "shelf:${shelf.id}") { ShelfRow(shelf, actions, navigate) }
                }
                Remote.Loading -> Unit
            }
        }
        if (historyTracks.isNotEmpty()) {
            Spacer(Modifier.width(Spacing.xl))
            HistoryColumn(
                historyTracks,
                Modifier.width(300.dp).fillMaxHeight().padding(top = insets.top + Spacing.s, bottom = insets.bottom),
                onPlay = { i -> actions.play(historyTracks, i, "History") },
                onAll = { navigate(OnlinePlace.History) },
            )
        }
    }
}

private val CardArt = 176.dp
private val TileArt = 64.dp

/** A row's title, and "View all" at its right when there is more to see. */
@Composable
private fun RowTitle(title: String, onAll: (() -> Unit)?) {
    val colors = PodiumTheme.colors
    Row(Modifier.fillMaxWidth().padding(bottom = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        PodiumText(title, PodiumTheme.type.title, colors.labelPrimary, Modifier.weight(1f))
        if (onAll != null) {
            PodiumText("View all", PodiumTheme.type.caption, colors.labelSecondary, Modifier.clickableQuiet(onAll))
        }
    }
}

/** Your liked songs, as a wide banner of their covers. */
@Composable
private fun LikesBanner(liked: List<Track>, onOpen: () -> Unit) {
    val colors = PodiumTheme.colors
    val shape = ContinuousShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(colors.labelPrimary.copy(alpha = 0.06f), shape)
            .clickableQuiet(onOpen)
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            PodiumText("Your likes", PodiumTheme.type.title, colors.labelPrimary)
            PodiumText(
                if (liked.isEmpty()) "Songs you like show up here" else "${liked.size} songs",
                PodiumTheme.type.caption,
                colors.labelSecondary,
            )
        }
        covers(liked, limit = 6).forEach { uri -> ArtworkImage(uri, 72.dp, "Likes") }
    }
}

/** One of your playlists, one click away. */
@Composable
private fun QuickTile(title: String, art: String?, modifier: Modifier, onOpen: () -> Unit) {
    val colors = PodiumTheme.colors
    Row(
        modifier
            .height(TileArt + Spacing.s * 2)
            .background(colors.labelPrimary.copy(alpha = 0.06f), ContinuousShape(12.dp))
            .clickableQuiet(onOpen)
            .padding(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        ArtworkImage(art, TileArt, title)
        PodiumText(title, PodiumTheme.type.row, colors.labelPrimary, Modifier.weight(1f), maxLines = 2)
    }
}

/** A shelf as a row of large covers: songs, playlists and albums, or artists (round). */
@Composable
private fun ShelfRow(shelf: Shelf, actions: OnlineActions, navigate: (OnlinePlace) -> Unit) {
    Column {
        RowTitle(shelf.title) { navigate(OnlinePlace.Shelf(shelf.id, shelf.title)) }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
            itemsIndexed(shelf.playlists, key = { _, p -> "p:${p.id.value}" }) { _, p -> PlaylistCard(p, navigate) }
            itemsIndexed(shelf.tracks.take(20), key = { _, t -> "t:${t.id.value}" }) { i, t ->
                Card(t.artwork?.uri, t.title, t.artists.joinToString(", ") { it.name }) { actions.play(shelf.tracks, i, shelf.title) }
            }
            itemsIndexed(shelf.artists, key = { _, a -> "a:${a.id.value}" }) { _, a -> ArtistCard(a, navigate) }
        }
    }
}

@Composable
private fun PlaylistCard(p: PlaylistSummary, navigate: (OnlinePlace) -> Unit) =
    Card(p.artwork?.uri, p.title, p.ownerName.ifBlank { if (p.isAlbum) "Album" else "Playlist" }) {
        navigate(OnlinePlace.Collection(p.id, p.title, p.isAlbum))
    }

@Composable
private fun ArtistCard(a: ArtistSummary, navigate: (OnlinePlace) -> Unit) =
    Card(a.artwork?.uri, a.name, "Artist", round = true) { navigate(OnlinePlace.Artist(a.id, a.name)) }

/** A large cover with its title and who made it beneath; it lifts a little under the mouse. */
@Composable
private fun Card(art: String?, title: String, subtitle: String, round: Boolean = false, onOpen: () -> Unit) {
    val colors = PodiumTheme.colors
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column(
        Modifier
            .width(CardArt)
            .hoverable(hover)
            .clickableQuiet(onOpen),
    ) {
        Box(Modifier.size(CardArt)) {
            ArtworkImage(art, CardArt, title, round = round)
            if (hovered) Box(Modifier.size(CardArt).background(colors.labelPrimary.copy(alpha = 0.08f), if (round) ContinuousShape.Capsule else ContinuousShape(10.dp)))
        }
        Spacer(Modifier.height(Spacing.s))
        PodiumText(title, PodiumTheme.type.row, colors.labelPrimary, maxLines = 1)
        PodiumText(subtitle, PodiumTheme.type.caption, colors.labelSecondary, maxLines = 1)
    }
}

/** What you listened to last, beside the shelves. */
@Composable
private fun HistoryColumn(tracks: List<Track>, modifier: Modifier, onPlay: (Int) -> Unit, onAll: () -> Unit) {
    val colors = PodiumTheme.colors
    Column(modifier.verticalScroll(rememberScrollState())) {
        RowTitle("Listening history", onAll)
        tracks.forEachIndexed { i, t ->
            Row(
                Modifier.fillMaxWidth().clickableQuiet { onPlay(i) }.padding(vertical = Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                ArtworkImage(t.artwork?.uri, HistoryArt, t.title)
                Column(Modifier.weight(1f)) {
                    PodiumText(t.artists.joinToString(", ") { it.name }, PodiumTheme.type.caption, colors.labelSecondary)
                    PodiumText(t.title, PodiumTheme.type.row, colors.labelPrimary)
                }
            }
        }
    }
}

private val HistoryArt: Dp = 56.dp

/** A click with no ripple, and never the keyboard's focus (Enter and Space belong to the paper). */
@Composable
private fun Modifier.clickableQuiet(onClick: () -> Unit): Modifier =
    focusProperties { canFocus = false }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
