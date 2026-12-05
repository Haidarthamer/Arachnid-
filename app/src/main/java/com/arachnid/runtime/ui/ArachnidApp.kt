package com.arachnid.runtime.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.screens.AboutScreen
import com.arachnid.runtime.ui.screens.ContainerScreen
import com.arachnid.runtime.ui.screens.DiagnosticsScreen
import com.arachnid.runtime.ui.screens.GameDetailsScreen
import com.arachnid.runtime.ui.screens.HomeScreen
import com.arachnid.runtime.ui.screens.LibraryScreen
import com.arachnid.runtime.ui.screens.RuntimeScreen
import com.arachnid.runtime.ui.screens.ValidationScreen
import com.arachnid.runtime.ui.screens.SettingsScreen
import com.arachnid.runtime.ui.theme.ArachnidBackground
import com.arachnid.runtime.ui.theme.ArachnidSurface
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import com.arachnid.runtime.ui.theme.ArachnidViolet

sealed interface Destination {
    val title: String

    data object Home : Destination {
        override val title = "Home"
    }

    data object Library : Destination {
        override val title = "Library"
    }

    data object Runtime : Destination {
        override val title = "Runtime"
    }

    data object Container : Destination {
        override val title = "Container"
    }

    data object Settings : Destination {
        override val title = "Settings"
    }

    data object Diagnostics : Destination {
        override val title = "Diagnostics"
    }

    data object About : Destination {
        override val title = "About"
    }

    data object Validation : Destination {
        override val title = "Installation validation"
    }

    data class GameDetails(val gameId: String) : Destination {
        override val title = "Game"
    }
}

private data class NavItem(val destination: Destination, val icon: ImageVector)

private val navItems = listOf(
    NavItem(Destination.Home, Icons.Filled.Home),
    NavItem(Destination.Library, Icons.Filled.SportsEsports),
    NavItem(Destination.Runtime, Icons.Filled.Memory),
    NavItem(Destination.Container, Icons.Filled.Storage),
    NavItem(Destination.Settings, Icons.Filled.Settings),
    NavItem(Destination.Diagnostics, Icons.Filled.BugReport),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArachnidApp(controller: ArachnidController) {
    var destination by remember { mutableStateOf<Destination>(Destination.Home) }
    var trail by remember { mutableStateOf<List<Destination>>(emptyList()) }

    fun navigate(target: Destination) {
        if (target != destination) {
            trail = trail + destination
            destination = target
        }
    }

    fun back(): Boolean {
        val previous = trail.lastOrNull() ?: return false
        trail = trail.dropLast(1)
        destination = previous
        return true
    }

    BackHandler(enabled = destination !is Destination.Home) { back() }

    val isTopLevel = navItems.any { it.destination == destination }

    Scaffold(
        containerColor = ArachnidBackground,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (val current = destination) {
                            is Destination.GameDetails -> controller.games.value
                                .firstOrNull { it.id == current.gameId }?.title ?: current.title

                            else -> currentTitle(destination)
                        },
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { back() }, enabled = trail.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Home,
                            contentDescription = "Back",
                            tint = if (trail.isNotEmpty()) ArachnidViolet else ArachnidTextMuted,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { navigate(Destination.About) }) {
                        Icon(Icons.Filled.Info, contentDescription = "About", tint = ArachnidTextMuted)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ArachnidBackground,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = ArachnidSurface) {
                navItems.forEach { item ->
                    NavigationBarItem(
                        selected = destination == item.destination,
                        onClick = { navigate(item.destination) },
                        icon = { Icon(item.icon, contentDescription = item.destination.title) },
                        label = { Text(item.destination.title) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (val current = destination) {
                Destination.Home -> HomeScreen(
                    controller = controller,
                    onOpenLibrary = { navigate(Destination.Library) },
                    onOpenGame = { navigate(Destination.GameDetails(it)) },
                    onOpenRuntime = { navigate(Destination.Runtime) },
                    onOpenDiagnostics = { navigate(Destination.Diagnostics) },
                    onOpenAbout = { navigate(Destination.About) },
                )

                Destination.Library -> LibraryScreen(
                    controller = controller,
                    onOpenGame = { navigate(Destination.GameDetails(it)) },
                    onValidateInstallation = { navigate(Destination.Validation) },
                )

                Destination.Validation -> ValidationScreen(controller)

                Destination.Runtime -> RuntimeScreen(controller)

                Destination.Container -> ContainerScreen(controller)
                Destination.Settings -> SettingsScreen(controller = controller, onOpenAbout = { navigate(Destination.About) })
                Destination.Diagnostics -> DiagnosticsScreen(controller)
                Destination.About -> AboutScreen(controller)
                is Destination.GameDetails -> GameDetailsScreen(
                    controller = controller,
                    gameId = current.gameId,
                    onBack = { back() },
                )
            }
            @Suppress("UNUSED_EXPRESSION")
            isTopLevel
        }
    }
}

private fun currentTitle(destination: Destination): String = when (destination) {
    Destination.Home -> "Arachnid"
    Destination.Library -> "Game library"
    Destination.Runtime -> "Runtime"
    Destination.Container -> "Container"
    Destination.Settings -> "Settings"
    Destination.Diagnostics -> "Diagnostics"
    Destination.About -> "About"
    Destination.Validation -> "Installation validation"
    is Destination.GameDetails -> "Game"
}
