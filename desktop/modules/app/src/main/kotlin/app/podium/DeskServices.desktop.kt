package app.podium

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import app.podium.core.designsystem.shell.deskPane
import app.podium.core.designsystem.theme.PodiumTheme
import app.podium.core.designsystem.theme.Spacing
import app.podium.core.designsystem.tonal.ContinuousShape
import app.podium.core.designsystem.type.PodiumText
import app.podium.core.model.SourceId
import app.podium.sources.api.MusicEnvironment
import app.podium.sources.api.MusicSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The online service everything shows right now: the first one on, in the listener's order (D-113). */
internal fun AppGraph.activeOnlineService(): Flow<SourceId?> = registry.connectedSources
    .map { all -> all.firstOrNull { it.enabled && it.descriptor.environment == MusicEnvironment.ONLINE }?.sourceId }
    .distinctUntilChanged()

@Composable
internal fun rememberActiveOnline(graph: AppGraph): MusicSource {
    val flow = remember(graph) { graph.activeOnlineService() }
    val id by flow.collectAsState(null)
    return id?.let { graph.registry.get(it) } ?: graph.onlineServices.first()
}

/**
 * One click from one online service to another (D-113): the services side by side on the top bar,
 * the one showing lit. Switching makes it the online service of every screen: its home, search,
 * library and account. Names come from the sources; nothing here knows which provider is which.
 */
@Composable
internal fun DeskServices(graph: AppGraph) {
    val colors = PodiumTheme.colors
    val type = PodiumTheme.type
    val active = rememberActiveOnline(graph)
    Row(
        Modifier.height(36.dp).deskPane(ContinuousShape.Capsule).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        graph.onlineServices.forEach { service ->
            val lit = service.descriptor.id == active.descriptor.id
            Box(
                Modifier
                    .height(30.dp)
                    .then(if (lit) Modifier.background(colors.labelPrimary.copy(alpha = 0.14f), ContinuousShape.Capsule) else Modifier)
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        graph.switchOnlineService(service.descriptor.id)
                    }
                    .padding(horizontal = Spacing.m),
                contentAlignment = Alignment.Center,
            ) {
                PodiumText(service.descriptor.displayName, type.footnote, if (lit) colors.labelPrimary else colors.labelSecondary)
            }
        }
    }
}
