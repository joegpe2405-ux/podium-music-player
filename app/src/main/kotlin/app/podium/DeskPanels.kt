package app.podium

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import app.podium.core.designsystem.shell.DeskIconButton
import app.podium.core.designsystem.shell.deskPane
import app.podium.core.designsystem.symbol.PodiumSymbol
import app.podium.core.designsystem.symbol.Symbol
import app.podium.feature.online.SearchRequests
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podium.core.designsystem.component.illuminated
import app.podium.core.designsystem.component.MiniPlayer
import app.podium.core.designsystem.component.SectionHeader
import app.podium.core.designsystem.glass.GlassHost
import app.podium.core.designsystem.theme.Atmosphere
import app.podium.core.designsystem.theme.AtmosphereBackground
import app.podium.core.designsystem.theme.DisplayStyle
import app.podium.core.designsystem.theme.LocalDisplaySurface
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.theme.Spacing
import app.podium.core.designsystem.tonal.ContinuousShape
import app.podium.core.designsystem.type.PodiumText
import app.podium.core.interaction.rememberPodiumHaptics
import app.podium.feature.online.OnlinePlace
import app.podium.player.api.PlayIntent
import app.podium.player.api.PlaybackSnapshot

/** One of the desk's side displays (D-112): lit while Podium is on, black while it's off or booting. */
@Composable
internal fun BoxScope.DeskDisplay(on: Boolean, content: @Composable BoxScope.() -> Unit) {
    Crossfade(on, Modifier.matchParentSize(), animationSpec = tween(320), label = "deskDisplay") { lit ->
        Box(Modifier.fillMaxSize().then(if (lit) Modifier else Modifier.background(Color.Black))) {
            if (lit) content()
        }
    }
}

/** A place on the side display, and the paper that leads to it from Home. */
private val PlaceHeight = 38.dp

/** Concentric with the display's corner, across the place's inset from its edge (D-103). */
private val PlaceCorner = app.podium.core.designsystem.shell.ScreenCorner - Spacing.m

private data class DeskPlace(val label: String, val path: List<Dest>)

private val LibraryPlaces = listOf(
    DeskPlace("Cover Flow", listOf(Dest.Home, Dest.Music, Dest.CoverFlow)),
    DeskPlace("Albums", listOf(Dest.Home, Dest.Music, Dest.Albums)),
    DeskPlace("Artists", listOf(Dest.Home, Dest.Music, Dest.Artists)),
    DeskPlace("Songs", listOf(Dest.Home, Dest.Music, Dest.Songs)),
    DeskPlace("Favorites", listOf(Dest.Home, Dest.Music, Dest.Favorites)),
    DeskPlace("Playlists", listOf(Dest.Home, Dest.Music, Dest.Playlists)),
)

private fun online(place: OnlinePlace) =
    DeskPlace(place.title, listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(place)))

private val OnlinePlaces = listOf(
    online(OnlinePlace.Home),
    online(OnlinePlace.Search),
    online(OnlinePlace.Explore),
    online(OnlinePlace.Liked),
    online(OnlinePlace.Playlists),
    online(OnlinePlace.History),
)

private val HomePlace = DeskPlace("Home", listOf(Dest.Home))
private val SettingsPlace = DeskPlace("Settings", listOf(Dest.Home, Dest.Settings))

/**
 * The side display (D-112): every main place one click away, the way a desktop music app keeps its
 * library at the side. The place the paper is in is lit, like a focused row; the Wheel keeps
 * driving the main display. A short, fixed list of places, so it is a plain column, not the paper.
 */
@Composable
internal fun DeskSidebar(graph: AppGraph, backStack: SnapshotStateList<Dest>, navigator: Navigator) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val haptics = rememberPodiumHaptics()
    val onlineStatus by graph.online.status.collectAsStateWithLifecycle()
    val snapshot by graph.playbackController.snapshot.collectAsStateWithLifecycle()
    // The computer's own music (Cover Flow, Albums...) only when Settings asks for it (owner, 2026-11-30).
    val showLocal = app.podium.feature.settings.LocalDeskSettings.current?.localMusic ?: true
    val places = buildList {
        add(HomePlace)
        if (showLocal) addAll(LibraryPlaces)
        if (onlineStatus != null) addAll(OnlinePlaces)
        add(SettingsPlace)
    }
    // The deepest place the paper has passed through.
    val current = places.filter { backStack.size >= it.path.size && it.path.indices.all { i -> backStack[i] == it.path[i] } }
        // Home is lit only on Home itself, not everywhere below it.
        .filter { it != HomePlace || backStack.size == 1 }
        .maxByOrNull { it.path.size }
    val onNowPlaying = backStack.last() == Dest.NowPlaying || backStack.last() == Dest.Lyrics || backStack.last() == Dest.UpNext

    @Composable
    fun Place(label: String, lit: Boolean, onClick: () -> Unit) {
        // Glass marks the place with a soft wash (its lens); the matte displays light the text (D-29).
        val glass = colors.style == DisplayStyle.GLASS
        val wash = if (lit && glass) Modifier.background(colors.labelPrimary.copy(alpha = 0.08f), ContinuousShape(PlaceCorner)) else Modifier
        val color = when {
            lit -> colors.labelPrimary
            glass -> colors.labelPrimary.copy(alpha = 0.78f)
            else -> colors.labelSecondary
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.m)
                .then(wash)
                // Never takes the keyboard's focus: Enter and Space belong to the Wheel.
                .focusProperties { canFocus = false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    haptics.navigate(forward = true)
                    onClick()
                }
                .heightIn(min = PlaceHeight)
                .padding(horizontal = Spacing.m),
            contentAlignment = Alignment.CenterStart,
        ) {
            PodiumText(label, illuminated(if (lit) type.rowFocused else type.row, lit), color)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = Spacing.m)) {
        Place(HomePlace.label, !onNowPlaying && current == HomePlace) { navigator.jumpTo(HomePlace.path) }
        if (snapshot.isActive) Place("Now Playing", onNowPlaying) { navigator.showNowPlaying() }
        if (showLocal) {
            SectionHeader("Music")
            LibraryPlaces.forEach { place -> Place(place.label, !onNowPlaying && current == place) { navigator.jumpTo(place.path) } }
        }
        if (onlineStatus != null) {
            SectionHeader("Online")
            OnlinePlaces.forEach { place -> Place(place.label, !onNowPlaying && current == place) { navigator.jumpTo(place.path) } }
        }
        if (onlineStatus != null) DeskPlaylists(graph, backStack, navigator, onNowPlaying)
        SectionHeader("Podium")
        Place(SettingsPlace.label, !onNowPlaying && current == SettingsPlace) { navigator.jumpTo(SettingsPlace.path) }
    }
}

/**
 * The listener's playlists at the side, each with its cover (owner, 2026-12-02: "agrega imágenes,
 * una playlist o así"), the way a desktop music app keeps the library in reach: the account's
 * YouTube Music playlists when signed in, then the ones made in Podium. One click opens it.
 */
@Composable
private fun DeskPlaylists(graph: AppGraph, backStack: SnapshotStateList<Dest>, navigator: Navigator, onNowPlaying: Boolean) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val haptics = rememberPodiumHaptics()
    val status by graph.online.status.collectAsStateWithLifecycle()
    val canLibrary = status?.canLibrary == true
    val account by produceState<List<app.podium.sources.api.PlaylistSummary>>(emptyList(), canLibrary) {
        value = if (!canLibrary) emptyList() else
            (graph.online.libraryPlaylists(0, 50) as? app.podium.core.common.Outcome.Success)?.value.orEmpty()
    }
    val mine by graph.online.playlists.collectAsStateWithLifecycle(emptyList())
    if (account.isEmpty() && mine.isEmpty()) return
    val shown = backStack.lastOrNull().let { (it as? Dest.Online)?.place }

    @Composable
    fun Item(title: String, detail: String, art: String?, lit: Boolean, place: OnlinePlace) {
        val glass = colors.style == DisplayStyle.GLASS
        val wash = if (lit && glass) Modifier.background(colors.labelPrimary.copy(alpha = 0.08f), ContinuousShape(PlaceCorner)) else Modifier
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.m)
                .then(wash)
                .focusProperties { canFocus = false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    haptics.navigate(forward = true)
                    navigator.jumpTo(listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(place)))
                }
                .padding(horizontal = Spacing.s, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            app.podium.core.designsystem.artwork.ArtworkImage(art, PlaylistArt, fallbackText = title)
            Column(Modifier.padding(start = Spacing.m).weight(1f)) {
                PodiumText(title, illuminated(if (lit) type.rowFocused else type.row, lit), if (lit || glass) colors.labelPrimary else colors.labelSecondary)
                if (detail.isNotEmpty()) PodiumText(detail, type.rowSecondary, colors.labelSecondary)
            }
        }
    }

    SectionHeader("Your playlists")
    account.forEach { p ->
        val place = OnlinePlace.Collection(p.id, p.title, isAlbum = false)
        val detail = listOfNotNull(p.ownerName.takeIf { it.isNotBlank() }, p.trackCount?.let { if (it == 1) "1 song" else "$it songs" }).joinToString(", ")
        Item(p.title, detail, p.artwork?.uri, !onNowPlaying && (shown as? OnlinePlace.Collection)?.id == p.id, place)
    }
    mine.forEach { p ->
        Item(p.name, if (p.trackCount == 1) "1 song, in Podium" else "${p.trackCount} songs, in Podium", null, !onNowPlaying && (shown as? OnlinePlace.MyPlaylist)?.id == p.id, OnlinePlace.MyPlaylist(p.id, p.name))
    }
}

/** A playlist's cover at the side: large enough to tell them apart at a glance. */
private val PlaylistArt = 44.dp

/** The deck's strip (D-112): the playing song, as the mini player; it opens Now Playing. */
@Composable
internal fun BoxScope.DeskNowPlaying(graph: AppGraph, snapshot: PlaybackSnapshot, navigator: Navigator, atmosphere: Atmosphere) {
    val colors = PodiumTheme.colors
    val controller = graph.playbackController
    val glass = colors.style == DisplayStyle.GLASS
    val surface = LocalDisplaySurface.current
    GlassHost(
        modifier = Modifier.matchParentSize(),
        // The strip is frosted over the blurred cover (D-112); nothing more to lay under the mini player.
        content = {},
        functional = {
            val item = snapshot.item
            if (item != null && snapshot.isActive) {
                MiniPlayer(
                    title = item.title,
                    subtitle = item.artistDisplay,
                    artworkUri = item.artworkUri,
                    isPlaying = snapshot.intent == PlayIntent.PLAY,
                    progress = {
                        val duration = item.durationMs ?: 0L
                        if (duration <= 0) 0f else (controller.positionMs().toFloat() / duration).coerceIn(0f, 1f)
                    },
                    onOpen = navigator::showNowPlaying,
                    onPlayPause = controller::togglePlayPause,
                    onNext = controller::next,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.edge).fillMaxWidth(),
                )
            } else {
                PodiumText("Nothing playing", PodiumTheme.type.footnote, colors.labelTertiary, Modifier.align(Alignment.Center))
            }
        },
    )
}

/**
 * The desk's top bar (D-112), where the window's title bar was: back, the search, and the window's
 * own keys ([actions]). Typing searches online as you type, on the main display's Search.
 */
@Composable
internal fun DeskTopBar(
    graph: AppGraph,
    navigator: Navigator,
    requests: SearchRequests,
    actions: (@Composable RowScope.() -> Unit)?,
    /** At the top left, before back: the account (the window brings it). */
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val onlineStatus by graph.online.status.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.CenterStart),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke(this)
            DeskIconButton(PodiumSymbol.ChevronLeft, "Back", onClick = { navigator.pop() })
        }
        if (onlineStatus != null) {
            val shape = ContinuousShape.Capsule
            BasicTextField(
                value = text,
                onValueChange = { value ->
                    text = value
                    if (value.isNotBlank()) {
                        requests.request(value)
                        navigator.jumpTo(OnlineSearchPath)
                    }
                },
                singleLine = true,
                textStyle = type.body.copy(color = colors.labelPrimary),
                cursorBrush = SolidColor(colors.labelPrimary),
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(440.dp)
                    .height(38.dp)
                    // Esc leaves the field (the Wheel's MENU is the next Esc).
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                            focus.clearFocus()
                            true
                        } else false
                    },
                decorationBox = { field ->
                    Row(
                        Modifier.fillMaxSize().deskPane(shape).padding(horizontal = Spacing.l),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Symbol(PodiumSymbol.Search, colors.labelSecondary, size = 20.dp)
                        Box(Modifier.weight(1f).padding(start = Spacing.s), contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) PodiumText("Search songs, artists, albums", type.body, colors.labelTertiary)
                            field()
                        }
                        if (text.isNotEmpty()) {
                            Box(
                                Modifier
                                    .focusProperties { canFocus = false }
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { text = "" },
                            ) { Symbol(PodiumSymbol.Close, colors.labelSecondary, size = 18.dp) }
                        }
                    }
                },
            )
        }
        if (actions != null) {
            Row(
                Modifier.align(Alignment.CenterEnd),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

private val OnlineSearchPath = listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(OnlinePlace.Search))

/**
 * The deck's right side (D-112): the volume, the heart and the song's album, the keys a computer's
 * player keeps beside the transport. The Wheel still does all of it; these are for the mouse.
 */
@Composable
internal fun DeskControls(graph: AppGraph, snapshot: PlaybackSnapshot, navigator: Navigator) {
    val colors = PodiumTheme.colors
    val item = snapshot.item
    val haptics = rememberPodiumHaptics()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val volume by graph.volume.state.collectAsStateWithLifecycle()
    val favorites by graph.favorites.favorites.collectAsStateWithLifecycle()
    val liked = item != null && item.trackId in favorites
    Row(
        Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(
            Modifier.height(36.dp).deskPane(ContinuousShape.Capsule).padding(horizontal = Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(if (volume.fraction <= 0f) PodiumSymbol.VolumeDown else PodiumSymbol.VolumeUp, colors.labelPrimary, size = 18.dp)
            androidx.compose.foundation.layout.Spacer(Modifier.width(Spacing.s))
            VolumeSlider(volume.fraction, enabled = !volume.isFixed) { fraction ->
                // One step at a time, as the Wheel turns it: a step's size is the player's to decide.
                val target = (fraction * volume.max).roundToInt().coerceIn(0, volume.max)
                val controller = graph.volume
                val up = target > controller.state.value.level
                repeat(volume.max.coerceAtMost(200)) {
                    val level = controller.state.value.level
                    if (if (up) level >= target else level <= target) return@VolumeSlider
                    controller.step(if (up) 1 else -1)
                    if (controller.state.value.level == level) return@VolumeSlider
                }
            }
        }
        if (item != null) {
            DeskIconButton(
                PodiumSymbol.Favorite,
                if (liked) "Remove from favorites" else "Add to favorites",
                onClick = {
                    haptics.favorite(on = !liked)
                    graph.favorites.toggle(item.trackId)
                },
                filled = liked,
            )
            DeskIconButton(PodiumSymbol.Album, "Go to album", onClick = {
                scope.launch {
                    val track = graph.songPages.of(item.trackId) ?: return@launch
                    val album = track.album
                    val id = album?.id ?: return@launch
                    // The album in the song's own environment (D-34).
                    when (graph.registry.get(id.sourceId)?.descriptor?.environment) {
                        app.podium.sources.api.MusicEnvironment.LOCAL -> navigator.push(Dest.Album(id))
                        app.podium.sources.api.MusicEnvironment.ONLINE -> navigator.push(
                            Dest.Online(OnlinePlace.Collection(app.podium.core.model.PlaylistId(id.value), album.title, isAlbum = true)),
                        )
                        null -> Unit
                    }
                }
            })
        }
    }
}

/** A short volume bar: click or drag anywhere on it. */
@Composable
private fun VolumeSlider(fraction: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val colors = PodiumTheme.colors
    var width by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    val set = androidx.compose.runtime.rememberUpdatedState(onChange)
    Box(
        Modifier
            .width(110.dp)
            .height(24.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .then(
                if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                    detectTapGestures { set.value((it.x / width).coerceIn(0f, 1f)) }
                }.pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ -> set.value((change.position.x / width).coerceIn(0f, 1f)) }
                },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(colors.labelPrimary.copy(alpha = 0.18f), ContinuousShape.Capsule))
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(colors.labelPrimary, ContinuousShape.Capsule))
    }
}
