package app.podium

import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
import app.podium.core.designsystem.shell.DeskControlsHeight
import app.podium.core.designsystem.shell.deskPane
import app.podium.core.designsystem.symbol.PodiumSymbol
import app.podium.core.designsystem.symbol.Symbol
import app.podium.feature.online.OnlineStatus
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
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
import app.podium.core.designsystem.glass.glass
import androidx.compose.foundation.interaction.collectIsPressedAsState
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

private data class DeskPlace(val label: String, val path: List<Dest>, val symbol: PodiumSymbol = PodiumSymbol.Note)

private val LibraryPlaces = listOf(
    DeskPlace("Cover Flow", listOf(Dest.Home, Dest.Music, Dest.CoverFlow)),
    DeskPlace("Albums", listOf(Dest.Home, Dest.Music, Dest.Albums)),
    DeskPlace("Artists", listOf(Dest.Home, Dest.Music, Dest.Artists)),
    DeskPlace("Songs", listOf(Dest.Home, Dest.Music, Dest.Songs)),
    DeskPlace("Favorites", listOf(Dest.Home, Dest.Music, Dest.Favorites)),
    DeskPlace("Playlists", listOf(Dest.Home, Dest.Music, Dest.Playlists)),
)

private fun online(place: OnlinePlace, symbol: PodiumSymbol) =
    DeskPlace(place.title, listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(place)), symbol)

private val OnlinePlaces = listOf(
    online(OnlinePlace.Home, PodiumSymbol.Headphones),
    online(OnlinePlace.Search, PodiumSymbol.Search),
    online(OnlinePlace.Explore, PodiumSymbol.Sparkle),
    online(OnlinePlace.Liked, PodiumSymbol.Favorite),
    online(OnlinePlace.Playlists, PodiumSymbol.PlaylistPlay),
    online(OnlinePlace.History, PodiumSymbol.Queue),
)

private val HomePlace = DeskPlace("Home", listOf(Dest.Home), PodiumSymbol.Library)
private val SettingsPlace = DeskPlace("Settings", listOf(Dest.Home, Dest.Settings), PodiumSymbol.Settings)

private fun onlinePath(place: OnlinePlace) = listOf(Dest.Home, Dest.Online(OnlinePlace.Menu), Dest.Online(place))

/** What the chosen online service can show, by its capabilities (owner, 2026-12-03): the side display follows it. */
private fun OnlineStatus.offers(place: DeskPlace): Boolean = when ((place.path.last() as? Dest.Online)?.place) {
    OnlinePlace.Search -> canSearch
    OnlinePlace.Explore -> canBrowse
    OnlinePlace.Liked, OnlinePlace.Playlists -> canLibrary
    OnlinePlace.History -> canHistory
    else -> true
}

/** Where the online service opens: its Home, with the cards (D-115). */
private val OnlineHomePath = onlinePath(OnlinePlace.Home)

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
    // The service shown (YouTube Music, Spotify, SoundCloud): the side display is its own.
    val service by remember(graph) {
        graph.registry.connectedSources.map { all ->
            all.firstOrNull { it.enabled && it.descriptor.environment == app.podium.sources.api.MusicEnvironment.ONLINE }
        }
    }.collectAsStateWithLifecycle(null)
    val snapshot by graph.playbackController.snapshot.collectAsStateWithLifecycle()
    // The computer's own music (Cover Flow, Albums...) only when Settings asks for it (owner, 2026-11-30).
    val showLocal = app.podium.feature.settings.LocalDeskSettings.current?.localMusic ?: true
    // Home is the online service's own Home (owner, 2026-12-03): shelves and cards, the way YouTube
    // Music opens, and the same for Spotify and SoundCloud; Podium's menu only when there is no service.
    val home = if (onlineStatus != null) HomePlace.copy(path = OnlineHomePath) else HomePlace
    val places = buildList {
        add(home)
        if (showLocal) addAll(LibraryPlaces)
        onlineStatus?.let { status -> addAll(OnlinePlaces.filter { it.path != OnlineHomePath && status.offers(it) }) }
        add(SettingsPlace)
    }
    // The deepest place the paper has passed through.
    val current = places.filter { backStack.size >= it.path.size && it.path.indices.all { i -> backStack[i] == it.path[i] } }
        // Home is lit only on Home itself (or one of its shelves), not everywhere below it.
        .filter { it != home || backStack.size == 1 || (onlineStatus != null && (backStack.last() as? Dest.Online)?.place.let { p -> p is OnlinePlace.Shelf || p == OnlinePlace.Home }) }
        .maxByOrNull { it.path.size }
    val onNowPlaying = backStack.last() == Dest.NowPlaying || backStack.last() == Dest.Lyrics || backStack.last() == Dest.UpNext

    @Composable
    fun Place(label: String, lit: Boolean, symbol: PodiumSymbol = PodiumSymbol.Note, onClick: () -> Unit) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(symbol, color, size = 22.dp, weight = 500, filled = lit)
                PodiumText(label, illuminated(if (lit) type.rowFocused else type.row, lit), color, modifier = Modifier.padding(start = Spacing.m))
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = Spacing.m)) {
        Place(home.label, !onNowPlaying && current == home, home.symbol) { navigator.jumpTo(home.path) }
        if (snapshot.isActive) Place("Now Playing", onNowPlaying, PodiumSymbol.Note) { navigator.showNowPlaying() }
        if (showLocal) {
            SectionHeader("Music")
            LibraryPlaces.forEach { place -> Place(place.label, !onNowPlaying && current == place, place.symbol) { navigator.jumpTo(place.path) } }
        }
        onlineStatus?.let { status ->
            SectionHeader(service?.descriptor?.displayName ?: "Online")
            OnlinePlaces.filter { it.path != OnlineHomePath && status.offers(it) }.forEach { place -> Place(place.label, !onNowPlaying && current == place, place.symbol) { navigator.jumpTo(place.path) } }
        }
        if (onlineStatus != null) DeskPlaylists(graph, backStack, navigator, onNowPlaying, service?.sourceId)
        SectionHeader("Podium")
        Place(SettingsPlace.label, !onNowPlaying && current == SettingsPlace, SettingsPlace.symbol) { navigator.jumpTo(SettingsPlace.path) }
    }
}

/**
 * The listener's playlists at the side, each with its cover (owner, 2026-12-02: "agrega imágenes,
 * una playlist o así"), the way a desktop music app keeps the library in reach: the account's
 * YouTube Music playlists when signed in, then the ones made in Podium. One click opens it.
 */
@Composable
private fun DeskPlaylists(graph: AppGraph, backStack: SnapshotStateList<Dest>, navigator: Navigator, onNowPlaying: Boolean, serviceId: app.podium.core.model.SourceId?) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val haptics = rememberPodiumHaptics()
    val status by graph.online.status.collectAsStateWithLifecycle()
    val canLibrary = status?.canLibrary == true
    val account by produceState<List<app.podium.sources.api.PlaylistSummary>>(emptyList(), canLibrary, serviceId) {
        // Another service chosen: its own playlists, never the last one's while they load.
        value = emptyList()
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

    SectionHeader("Your library")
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


/**
 * The desk's top bar (D-112), where the window's title bar was: back, the search, and the window's
 * own keys ([actions]). Typing searches online as you type, on the main display's Search.
 */
@Composable
internal fun DeskTopBar(
    graph: AppGraph,
    backStack: SnapshotStateList<Dest>,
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
    // Another online service chosen on the top bar (D-113): show its place, not the last one's pages.
    val activeOnline by remember(graph) {
        graph.registry.connectedSources.map { all ->
            all.firstOrNull { it.enabled && it.descriptor.environment == app.podium.sources.api.MusicEnvironment.ONLINE }?.sourceId
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null)
    var shownOnline by remember { mutableStateOf<app.podium.core.model.SourceId?>(null) }
    LaunchedEffect(activeOnline) {
        val was = shownOnline
        shownOnline = activeOnline
        if (was != null && activeOnline != null && was != activeOnline) {
            text = ""
            navigator.jumpTo(OnlineHomePath)
        }
    }
    // The desk opens on the online service's Home (D-115), not on Podium's menu.
    LaunchedEffect(onlineStatus != null) {
        if (onlineStatus != null && backStack.size == 1 && backStack.first() == Dest.Home) navigator.jumpTo(OnlineHomePath)
    }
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
 * The player's bar across the desk's foot (D-112, owner 2026-12-02, after a desktop music app): the
 * song at the left (a click opens Now Playing), the transport over the seek bar in the middle, and
 * favorite, lyrics, Up Next and the volume at the right. Everything goes through the controller.
 */
@Composable
internal fun BoxScope.DeskPlayerBar(graph: AppGraph, snapshot: PlaybackSnapshot, navigator: Navigator, backStack: SnapshotStateList<Dest>) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val haptics = rememberPodiumHaptics()
    val controller = graph.playbackController
    val item = snapshot.item?.takeIf { snapshot.isActive }
    val volume by graph.volume.state.collectAsStateWithLifecycle()
    val favorites by graph.favorites.favorites.collectAsStateWithLifecycle()
    val liked = item != null && item.trackId in favorites
    val playing = snapshot.intent == PlayIntent.PLAY
    val onNowPlaying = backStack.lastOrNull() == Dest.NowPlaying
    // The cover sits as far from the bar's left edge as from its top and bottom, its corners
    // concentric with the bar's (owner, 2026-12-02: "que quede bien con los bordes redondeados").
    val inset = (app.podium.core.designsystem.shell.DeskBarHeight - BarBezel * 2 - BarArt) / 2
    Row(
        Modifier.matchParentSize().padding(start = inset, end = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The song.
        Row(
            Modifier
                .weight(1f)
                .focusProperties { canFocus = false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = item != null) {
                    haptics.navigate(forward = true)
                    navigator.showNowPlaying()
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item != null) {
                app.podium.core.designsystem.artwork.ArtworkImage(item.artworkUri, BarArt, fallbackText = item.albumTitle ?: item.title, corner = app.podium.core.designsystem.shell.ScreenCorner - inset)
                Column(Modifier.padding(start = Spacing.m)) {
                    PodiumText(item.title, type.rowFocused, colors.labelPrimary)
                    PodiumText(item.artistDisplay, type.rowSecondary, colors.labelSecondary)
                }
            } else {
                PodiumText("Nothing playing", type.footnote, colors.labelTertiary)
            }
        }
        // The transport over the seek bar.
        Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                val shuffle = snapshot.shuffleEnabled
                BarKey(if (shuffle) PodiumSymbol.ShuffleOn else PodiumSymbol.Shuffle, "Shuffle", on = shuffle, enabled = item != null && snapshot.controls.shuffle) {
                    controller.setShuffle(!shuffle)
                }
                BarKey(PodiumSymbol.Previous, "Previous track", enabled = item != null && snapshot.controls.previous, size = 22.dp, diameter = BarSkip) { controller.previous() }
                BarKey(if (playing) PodiumSymbol.Pause else PodiumSymbol.Play, if (playing) "Pause" else "Play", on = true, enabled = item != null, filled = true, size = 24.dp, diameter = BarPlay) {
                    haptics.press()
                    controller.togglePlayPause()
                }
                BarKey(PodiumSymbol.Next, "Next track", enabled = item != null && snapshot.controls.next, size = 22.dp, diameter = BarSkip) { controller.next() }
                val repeat = snapshot.repeatMode
                BarKey(
                    if (repeat == app.podium.player.api.RepeatMode.ONE) PodiumSymbol.RepeatOne else PodiumSymbol.Repeat,
                    "Repeat",
                    on = repeat != app.podium.player.api.RepeatMode.OFF,
                    enabled = item != null && snapshot.controls.repeat,
                ) {
                    controller.setRepeat(
                        when (repeat) {
                            app.podium.player.api.RepeatMode.OFF -> app.podium.player.api.RepeatMode.ALL
                            app.podium.player.api.RepeatMode.ALL -> app.podium.player.api.RepeatMode.ONE
                            app.podium.player.api.RepeatMode.ONE -> app.podium.player.api.RepeatMode.OFF
                        },
                    )
                }
            }
            BarSeek(graph, snapshot)
        }
        // Favorite, lyrics, Up Next, the volume.
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (item != null) {
                BarKey(PodiumSymbol.Favorite, if (liked) "Remove from favorites" else "Add to favorites", on = liked, filled = liked) {
                    haptics.favorite(on = !liked)
                    graph.favorites.toggle(item.trackId)
                }
                BarKey(PodiumSymbol.Lyrics, "Lyrics", on = onNowPlaying) { if (!onNowPlaying) navigator.showNowPlaying() }
                BarKey(PodiumSymbol.Queue, "Up Next", on = backStack.lastOrNull() == Dest.UpNext) { navigator.push(Dest.UpNext) }
            }
            Symbol(if (volume.fraction <= 0f) PodiumSymbol.VolumeDown else PodiumSymbol.VolumeUp, colors.labelSecondary, size = 20.dp, modifier = Modifier.padding(start = Spacing.s))
            VolumeSlider(volume.fraction, enabled = !volume.isFixed, modifier = Modifier.width(120.dp)) { fraction ->
                // One step at a time, as the Wheel turns it: a step's size is the player's to decide.
                val target = (fraction * volume.max).roundToInt().coerceIn(0, volume.max)
                val volumes = graph.volume
                val up = target > volumes.state.value.level
                repeat(volume.max.coerceAtMost(200)) {
                    val level = volumes.state.value.level
                    if (if (up) level >= target else level <= target) return@VolumeSlider
                    volumes.step(if (up) 1 else -1)
                    if (volumes.state.value.level == level) return@VolumeSlider
                }
            }
        }
    }
}

/** A key on the bar: a glyph, lit while its setting is on. */
@Composable
private fun BarKey(symbol: PodiumSymbol, label: String, on: Boolean = false, enabled: Boolean = true, filled: Boolean = false, size: androidx.compose.ui.unit.Dp = 18.dp, diameter: androidx.compose.ui.unit.Dp = BarKeySize, onClick: () -> Unit) {
    val colors = PodiumTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        Modifier
            .size(diameter)
            // Glass keys, as on Now Playing (owner, 2026-12-02).
            .then(
                if (colors.style == DisplayStyle.GLASS) {
                    Modifier.glass(app.podium.core.designsystem.glass.GlassMaterial.Control, androidx.compose.foundation.shape.CircleShape, pressed = pressed)
                } else {
                    Modifier.deskPane(androidx.compose.foundation.shape.CircleShape)
                },
            )
            .focusProperties { canFocus = false }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        val tint = when {
            !enabled -> colors.labelTertiary
            on -> colors.labelPrimary
            else -> colors.labelSecondary
        }
        Symbol(symbol, tint, size = size, weight = 600, filled = filled || symbol == PodiumSymbol.Previous || symbol == PodiumSymbol.Next)
    }
}

/** Elapsed, the seek bar, the time left. It ticks on its own, so nothing else redraws with it. */
@Composable
private fun BarSeek(graph: AppGraph, snapshot: PlaybackSnapshot) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val controller = graph.playbackController
    val duration = snapshot.item?.durationMs ?: 0L
    var position by remember { androidx.compose.runtime.mutableLongStateOf(controller.positionMs()) }
    androidx.compose.runtime.LaunchedEffect(snapshot.status, snapshot.item?.uid) {
        while (true) {
            position = controller.positionMs()
            kotlinx.coroutines.delay(500)
        }
    }
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000).toInt()
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
    Row(Modifier.fillMaxWidth().padding(top = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        PodiumText(clock(position), type.caption, colors.labelSecondary, modifier = Modifier.width(44.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        VolumeSlider(
            if (duration > 0) position.toFloat() / duration else 0f,
            enabled = duration > 0 && snapshot.controls.seek,
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.s),
        ) { fraction ->
            position = (fraction * duration).toLong()
            controller.seekTo(position)
        }
        PodiumText(if (duration > 0) clock(duration) else "", type.caption, colors.labelSecondary, modifier = Modifier.width(44.dp))
    }
}

private val BarArt = 68.dp

/** The display's bezel, inside which the bar's content and its corners are measured. */
private val BarBezel = 3.dp
private val BarPlay = 52.dp
private val BarKeySize = 40.dp
private val BarSkip = 44.dp

/** A thin bar: click or drag anywhere on it. The volume's, and the song's on the player's bar. */
@Composable
private fun VolumeSlider(fraction: Float, enabled: Boolean, modifier: Modifier = Modifier.width(160.dp), onChange: (Float) -> Unit) {
    val colors = PodiumTheme.colors
    var width by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    val set = androidx.compose.runtime.rememberUpdatedState(onChange)
    Box(
        modifier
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
