package mv.rtltracker.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mv.rtltracker.core.Arrivals
import mv.rtltracker.core.BusTracker
import mv.rtltracker.core.Direction
import mv.rtltracker.core.Geo
import mv.rtltracker.core.Motion
import mv.rtltracker.core.TrackedBus

@Composable
fun MapScreen(state: UiState, vm: TransitViewModel, onStopDetails: (String) -> Unit) {
    val now by rememberNow()
    val locate = rememberLocateAction(vm, moveMap = true)
    val visible = state.buses.filter { state.filter == null || it.routeCode == state.filter }
    val selectedBus = visible.firstOrNull { busKey(it) == state.selectedBus }
    val selectedStop = state.stops.firstOrNull { it.code == state.selectedStop }

    Box(Modifier.fillMaxSize()) {
        val stale = visible.filter { BusTracker.isStale(it, now) }.map(::busKey).toSet()
        TransitMap(
            state, visible, stale,
            onBus = vm::selectBus, onStop = vm::selectStop, onMapTap = vm::clearSelection,
            onUserMoved = vm::stopFollowing, onError = vm::showMessage, onFlight = vm::selectFlight,
        )

        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
            ) {
                if (state.flightsEnabled) item { Chip("✈ Flights", state.showFlights) { vm.toggleFlights() } }
                item { Chip("All", state.filter == null) { vm.setFilter(null) } }
                items(state.routes, key = { it.code }) { route ->
                    Chip(route.number, state.filter == route.code) { vm.setFilter(route.code) }
                }
            }
            StatusBar(state, visible.count { !BusTracker.isStale(it, now) }, now, vm)
            if (state.showFlights) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(state.flightStatus.orEmpty(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp, 6.dp))
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    "OpenFreeMap © OpenMapTiles · Data © OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                SmallFloatingActionButton(
                    onClick = vm::toggle3d,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.padding(end = 8.dp),
                ) { Text(if (state.threeD) "2D" else "3D", fontWeight = FontWeight.Bold) }
                SmallFloatingActionButton(onClick = locate, containerColor = MaterialTheme.colorScheme.primary) {
                    if (state.locating) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.MyLocation, "My location")
                    }
                }
            }
            // Remember the last shown item so the card keeps its content while sliding out.
            var lastBus by remember { mutableStateOf<TrackedBus?>(null) }
            if (selectedBus != null) lastBus = selectedBus else if (selectedStop != null) lastBus = null
            val flight = state.flights.firstOrNull { it.hex == state.selectedFlight }
            if (flight != null) {
                Surface(
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(20.dp, 12.dp, 12.dp, 20.dp)) {
                        CardTitle(flight.callsign ?: flight.registration ?: flight.hex.uppercase(), vm::clearSelection)
                        Field("Aircraft", listOfNotNull(flight.type, flight.registration).joinToString(" · ").ifEmpty { "Not reported" })
                        Field(
                            "Altitude and speed",
                            (if (flight.onGround) "On the ground" else flight.altitudeFeet?.let { "$it ft" } ?: "Altitude unknown") +
                                (flight.speedKnots?.let { " · ${it.toInt()} knots" } ?: ""),
                        )
                        Field("Heading", flight.track?.let { "${it.toInt()}° (${Geo.compass(it)})" } ?: "Not reported")
                        Field("Position age", flight.positionAgeSeconds?.let { "${it.toInt()} s when received" } ?: "Not reported")
                    }
                }
            }
            AnimatedVisibility(
                selectedBus != null || selectedStop != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 12.dp, 12.dp, 20.dp)) {
                        val bus = selectedBus ?: lastBus
                        if (selectedStop != null) {
                            CardTitle(selectedStop.name, vm::clearSelection)
                            for (route in state.routesServing(selectedStop.code)) {
                                val (live, scheduled) = arrivalText(state, route, selectedStop.code)
                                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    RouteBadge(route)
                                    Column {
                                        Text(live ?: "No reliable live estimate")
                                        Text(scheduled, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Row {
                                TextButton(onClick = { onStopDetails(selectedStop.code) }) { Text("Stop details") }
                                TextButton(onClick = { vm.toggleAlert(selectedStop.code) }) {
                                    Text(if (state.alertStop == selectedStop.code) "Alert off" else "Alert me")
                                }
                            }
                        } else if (bus != null) {
                            BusCard(state, bus, now, vm::clearSelection)
                            val context = LocalContext.current
                            Row {
                                TextButton(onClick = vm::toggleFollow) {
                                    Text(if (state.following) "Stop following" else "Follow bus")
                                }
                                TextButton(onClick = {
                                    share(context, "RTL bus ${bus.id}, last position received by my phone\n${mapLink(bus.position)}")
                                }) { Text("Share position") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surface,
            selectedContainerColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

@Composable
private fun StatusBar(state: UiState, active: Int, now: Long, vm: TransitViewModel) {
    val text = when {
        state.routes.isEmpty() && state.loadingRoutes -> "Loading routes…"
        state.routes.isEmpty() -> state.routesError ?: "No route data"
        state.lastLiveAt == null -> state.liveError ?: "Connecting to RTL…"
        else -> {
            val count = if (active == 0) "No buses reporting" else "$active reporting"
            "$count · updated ${ago(state.lastLiveAt, now)}" + state.liveError?.let { "\n$it" }.orEmpty()
        }
    }
    val problem = state.liveError != null || (state.routes.isEmpty() && state.routesError != null)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        modifier = Modifier.padding(12.dp, 4.dp),
    ) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (problem) Warning else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
            IconButton(onClick = vm::refresh) {
                if (state.loadingLive || state.loadingRoutes) {
                    CircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Refresh, "Refresh")
                }
            }
        }
    }
}

@Composable
private fun CardTitle(title: String, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BusCard(state: UiState, bus: TrackedBus, now: Long, onClose: () -> Unit) {
    val route = state.route(bus.routeCode) ?: return
    CardTitle("Bus ${bus.id}", onClose)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        RouteBadge(route)
        Text(route.name)
    }
    if (bus.plate != bus.id) Field("Plate", bus.plate)

    val status = when {
        BusTracker.isStale(bus, now) -> "Signal lost: showing last known position"
        else -> when (BusTracker.motion(bus, now)) {
            Motion.MOVING -> "Active · moving"
            Motion.STATIONARY -> "Active · stationary"
            Motion.UNKNOWN -> "Active · reporting"
        }
    }
    Field("Status", status)

    val near = route.stops.minByOrNull { Geo.distance(it.position, bus.position) }
    val coordinates = "%.5f, %.5f".format(bus.position.lat, bus.position.lon)
    Field(
        "Current location",
        near?.let { "${metres(Geo.distance(it.position, bus.position))} from ${it.name}\n$coordinates" } ?: coordinates,
    )

    val heading = Direction.infer(bus, route)
    Field(
        "Direction (estimated from movement)",
        when {
            heading != null -> "Towards ${heading.towards} · next stop ${heading.nextStop.name}"
            bus.bearing != null -> "Heading ${Geo.compass(bus.bearing)}"
            else -> "Not known until the bus moves"
        },
    )
    Field(
        "Last GPS update",
        "Received ${ago(bus.receivedAt, now)}\nPosition last changed: " +
            (if (bus.movedAt == bus.firstSeenAt) "not since tracking began" else ago(bus.movedAt, now)) +
            "\nRTL does not send the GPS fix time.",
    )

    val arrival = Arrivals.reliable(state.etas[route.code].orEmpty())
        .firstOrNull { it.first.vehicle == bus.id && !BusTracker.isStale(bus, now) }
    Field(
        "Estimated arrival",
        arrival?.let { (row, eta) ->
            val name = route.stops.firstOrNull { it.code == row.stopCode }?.name ?: "stop ${row.stopCode}"
            "${Arrivals.label(eta)} at $name (RTL estimate)"
        } ?: "No reliable estimate available",
    )
}
