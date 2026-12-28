package mv.rtltracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mv.rtltracker.core.Alerts
import mv.rtltracker.core.Arrivals
import mv.rtltracker.core.BusTracker
import mv.rtltracker.core.Geo
import mv.rtltracker.core.Route
import mv.rtltracker.core.Stop
import mv.rtltracker.core.TrackedBus
import java.time.LocalTime

@Composable
fun Header(title: String, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
fun LoadState(state: UiState, vm: TransitViewModel) {
    if (state.loadingRoutes) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.routesError?.let { error ->
        Row(Modifier.padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                error + if (state.routes.isNotEmpty()) " Showing saved data." else "",
                color = Warning,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = vm::loadRoutes) { Text("Retry") }
        }
    }
}

@Composable
private fun SearchField(value: String, hint: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp),
    )
}

private fun activeText(state: UiState, route: Route, now: Long): String {
    if (state.lastLiveAt == null) return "Live status unavailable"
    if (state.filter != null && state.filter != route.code) return "Not being tracked (map is filtered)"
    val count = state.buses.count { it.routeCode == route.code && !BusTracker.isStale(it, now) }
    return when (count) {
        0 -> "No buses reporting"
        1 -> "1 bus reporting"
        else -> "$count buses reporting"
    }
}

@Composable
fun RoutesScreen(state: UiState, vm: TransitViewModel, onRoute: (String) -> Unit, onStops: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val now by rememberNow()
    val q = query.trim()
    val routes = state.routes.filter { r ->
        q.isEmpty() || r.number.contains(q, true) || r.name.contains(q, true) || r.stops.any { it.name.contains(q, true) }
    }.sortedByDescending { it.code in state.favouriteRoutes }
    Column(Modifier.fillMaxSize()) {
        Header("Routes")
        SearchField(query, "Route number, name or stop") { query = it }
        OutlinedButton(onClick = onStops, modifier = Modifier.padding(16.dp, 4.dp)) { Text("All bus stops and nearby") }
        LoadState(state, vm)
        LazyColumn(Modifier.fillMaxSize()) {
            items(routes, key = { it.code }) { route ->
                ListItem(
                    leadingContent = { RouteBadge(route) },
                    headlineContent = { Text(route.name) },
                    supportingContent = {
                        val fare = route.fare?.let { " · MVR ${it.toInt()}" }.orEmpty()
                        Text(activeText(state, route, now) + fare + if (route.miniBus) " · Minibus" else "")
                    },
                    trailingContent = {
                        FavouriteButton(route.code in state.favouriteRoutes) { vm.toggleFavouriteRoute(route.code) }
                    },
                    modifier = Modifier.appear(0).clickable { onRoute(route.code) },
                )
            }
            item {
                if (routes.isEmpty() && !state.loadingRoutes) {
                    Text("No matching routes.", Modifier.padding(16.dp))
                }
                Text(
                    "Data: RTL (Raajje Transport Link) website services. This is an independent app, " +
                        "not made or endorsed by MTCC or RTL. Your location stays on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
fun StopsScreen(state: UiState, vm: TransitViewModel, onStop: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val locate = rememberLocateAction(vm, moveMap = false)
    val here = state.userLocation
    var stops = state.stops.filter { query.isBlank() || it.name.contains(query.trim(), true) }
    if (here != null) stops = stops.sortedBy { Geo.distance(here, it.position) }
    stops = stops.sortedByDescending { it.code in state.favouriteStops }
    Column(Modifier.fillMaxSize()) {
        Header("Stops")
        SearchField(query, "Search bus stops") { query = it }
        LoadState(state, vm)
        Button(onClick = locate, enabled = !state.locating, modifier = Modifier.padding(16.dp, 4.dp)) {
            if (state.locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.MyLocation, null)
            Text(if (here == null) "  Show nearby stops" else "  Update my location")
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(stops, key = { it.code }) { stop ->
                ListItem(
                    headlineContent = { Text(stop.name) },
                    supportingContent = { Text(state.routesServing(stop.code).joinToString(" · ") { it.number }) },
                    overlineContent = here?.let {
                        val d = Geo.distance(it, stop.position)
                        ({ Text("${metres(d)} · about ${Alerts.walkMinutes(d)} min walk") })
                    },
                    trailingContent = {
                        FavouriteButton(stop.code in state.favouriteStops) { vm.toggleFavouriteStop(stop.code) }
                    },
                    modifier = Modifier.clickable { onStop(stop.code) },
                )
            }
        }
    }
}

@Composable
fun RouteDetailScreen(
    state: UiState,
    vm: TransitViewModel,
    code: String,
    onBack: () -> Unit,
    onStop: (String) -> Unit,
    onShowMap: (Route) -> Unit,
    onShowBus: (TrackedBus) -> Unit,
) {
    val now by rememberNow()
    val route = state.route(code)
    Column(Modifier.fillMaxSize()) {
        Header(route?.let { "${it.number} · ${it.name}" } ?: "Route", onBack)
        if (route == null) {
            LoadState(state, vm)
            return@Column
        }
        Row(Modifier.padding(16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onShowMap(route) }) { Text("Track on map") }
            Text(activeText(state, route, now), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            val live = state.buses.filter { it.routeCode == route.code }
            if (live.isNotEmpty()) {
                item { SectionTitle("Buses now") }
                items(live, key = { busKey(it) }) { bus ->
                    val near = route.stops.minByOrNull { Geo.distance(it.position, bus.position) }
                    ListItem(
                        headlineContent = { Text("Bus ${bus.id}") },
                        supportingContent = { Text("Near ${near?.name ?: "route"} · received ${ago(bus.receivedAt, now)}") },
                        modifier = Modifier.clickable { onShowBus(bus) },
                    )
                }
            }
            item { SectionTitle("Stops in order") }
            items(route.stops.size) { index ->
                val stop = route.stops[index]
                ListItem(
                    leadingContent = { Text("${index + 1}", color = MaterialTheme.colorScheme.primary) },
                    headlineContent = { Text(stop.name) },
                    modifier = Modifier.clickable { onStop(stop.code) },
                )
            }
        }
    }
}

/** RTL's live estimate (only when trustworthy) and the published timetable for one route at one stop. */
fun arrivalText(state: UiState, route: Route, stopCode: String): Pair<String?, String> {
    val live = Arrivals.reliable(state.etas[route.code].orEmpty())
        .filter { it.first.stopCode == stopCode }
        .minByOrNull { it.second.minutes }
        ?.let { (row, eta) -> "RTL estimate: ${Arrivals.label(eta)} (bus ${row.vehicle})" }
    val departures = route.stops.filter { it.code == stopCode }.flatMap { it.departures }
    val next = if (state.scheduleIsToday) Arrivals.upcoming(departures, LocalTime.now(MaleZone)) else emptyList()
    val scheduled = when {
        next.isNotEmpty() -> "Scheduled: ${next.joinToString(", ")}"
        !state.scheduleIsToday -> "Saved timetable is out of date"
        else -> "No scheduled times published"
    }
    return live to scheduled
}

@Composable
fun StopDetailScreen(
    state: UiState,
    vm: TransitViewModel,
    code: String,
    onBack: () -> Unit,
    onShowMap: (Stop) -> Unit,
) {
    val stop = state.stops.firstOrNull { it.code == code }
    val routes = state.routesServing(code)
    DisposableEffect(code, routes.size) {
        vm.watchArrivals(routes.map { it.code }.toSet())
        onDispose { vm.stopWatching() }
    }
    rememberNow().value // recompose so scheduled times roll forward
    Column(Modifier.fillMaxSize()) {
        Header(stop?.name ?: "Stop", onBack)
        if (stop == null) {
            LoadState(state, vm)
            return@Column
        }
        val context = LocalContext.current
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { onShowMap(stop) }) { Text("Show on map") }
            OutlinedButton(onClick = { vm.toggleAlert(stop.code) }) {
                Text(if (state.alertStop == stop.code) "Alert off" else "Alert me")
            }
            OutlinedButton(onClick = { openWalking(context, stop) }) { Text("Walk there") }
            OutlinedButton(onClick = { share(context, "${stop.name} bus stop\n${mapLink(stop.position)}") }) { Text("Share") }
            FavouriteButton(stop.code in state.favouriteStops) { vm.toggleFavouriteStop(stop.code) }
        }
        SectionTitle("Arrivals")
        LazyColumn(Modifier.fillMaxSize()) {
            items(routes, key = { it.code }) { route ->
                val (live, scheduled) = arrivalText(state, route, code)
                ListItem(
                    leadingContent = { RouteBadge(route) },
                    headlineContent = { Text(live ?: "No reliable live estimate") },
                    supportingContent = { Text(scheduled) },
                )
            }
        }
    }
}
