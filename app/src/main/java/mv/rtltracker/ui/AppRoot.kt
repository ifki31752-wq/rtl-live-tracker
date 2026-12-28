package mv.rtltracker.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

@Composable
fun AppRoot(
    vm: TransitViewModel = viewModel(),
    account: AccountViewModel = viewModel(),
    community: CommunityViewModel = viewModel(),
) {
    val communityState by community.state.collectAsStateWithLifecycle()
    val accountState by account.state.collectAsStateWithLifecycle()
    val start = remember { if (account.onboarded) "map" else "auth" }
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
            launch { vm.pollFlights() }
            launch { vm.pollConfig() }
        }
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(message, actionLabel = if (message == DENIED) "Settings" else null)
        if (result == SnackbarResult.ActionPerformed) openAppSettings(context)
        vm.messageShown()
    }

    LaunchedEffect(current) { if (current in setOf("map", "routes", "stops", "plan")) vm.visited(current) }

    val view = LocalView.current
    var buzzed by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.alertCount) {
        if (state.alertCount > buzzed) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        buzzed = state.alertCount
    }

    fun tab(route: String) = nav.navigate(route) {
        popUpTo("map") { saveState = false }
        launchSingleTop = true
    }
    val tabs = listOf(
        Triple("map", "Map", Icons.Filled.Map),
        Triple("routes", "Routes", Icons.Filled.DirectionsBus),
        Triple("stops", "Stops", Icons.Filled.Place),
        Triple("plan", "Plan", Icons.Filled.Directions),
        Triple("more", "More", Icons.Filled.MoreHoriz),
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (current != "auth" && current.isNotEmpty()) NavigationBar {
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
            startDestination = start,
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
            composable("auth") {
                AuthScreen(
                    account, accountState,
                    onDone = {
                        account.finishOnboarding()
                        if (!nav.popBackStack("more", false)) nav.navigate("map") { popUpTo("auth") { inclusive = true } }
                    },
                    onLegal = { nav.navigate("legal/$it") },
                )
            }
            composable("more") {
                MoreScreen(
                    state, vm, accountState, account, community,
                    onSignIn = { nav.navigate("auth") },
                    onLegal = { nav.navigate("legal/$it") },
                    onMessages = { nav.navigate("messages") },
                )
            }
            composable("messages") {
                MessagesScreen(
                    community, communityState, accountState.email != null,
                    onBack = { nav.popBackStack() },
                    onChat = { nav.navigate("chat/$it") },
                    onLegal = { nav.navigate("legal/$it") },
                )
            }
            composable("chat/{handle}") { back ->
                ChatScreen(community, communityState, back.arguments?.getString("handle").orEmpty(), onBack = { nav.popBackStack() })
            }
            composable("legal/{id}") { back ->
                LegalScreen(back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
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
