package mv.rtltracker.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

@Composable
fun AppRoot(vm: TransitViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route.orEmpty()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current

    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { vm.pollPositions() }
            launch { vm.pollArrivals() }
        }
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(message, actionLabel = if (message == DENIED) "Settings" else null)
        if (result == SnackbarResult.ActionPerformed) openAppSettings(context)
        vm.messageShown()
    }

    val view = LocalView.current
    var buzzed by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.alertCount) {
        if (state.alertCount > buzzed) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        buzzed = state.alertCount
    }

    fun tab(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = false }
        launchSingleTop = true
    }
    val tabs = listOf(
        Triple("map", "Map", Icons.Filled.Map),
        Triple("routes", "Routes", Icons.Filled.DirectionsBus),
        Triple("stops", "Stops", Icons.Filled.Place),
        Triple("plan", "Plan", Icons.Filled.Directions),
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                for ((route, label, icon) in tabs) {
                    NavigationBarItem(
                        selected = current == route || current.startsWith(route.dropLast(1) + "/"),
                        onClick = {
                            if (route != "map") vm.clearSelection()
                            tab(route)
                        },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "map",
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
        ) {
            composable("map") {
                MapScreen(state, vm, onStopDetails = { nav.navigate("stop/$it") })
            }
            composable("routes") {
                RoutesScreen(state, vm, onRoute = { nav.navigate("route/$it") })
            }
            composable("stops") {
                StopsScreen(state, vm, onStop = { nav.navigate("stop/$it") })
            }
            composable("plan") {
                PlanScreen(state, vm, onShowRoute = { vm.showRouteOnMap(it); tab("map") })
            }
            composable("route/{code}") { back ->
                RouteDetailScreen(
                    state, vm, back.arguments?.getString("code").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onStop = { nav.navigate("stop/$it") },
                    onShowMap = { vm.showRouteOnMap(it); tab("map") },
                    onShowBus = { vm.showBusOnMap(it); tab("map") },
                )
            }
            composable("stop/{code}") { back ->
                StopDetailScreen(
                    state, vm, back.arguments?.getString("code").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onShowMap = { vm.showStopOnMap(it); tab("map") },
                )
            }
        }
    }
}
