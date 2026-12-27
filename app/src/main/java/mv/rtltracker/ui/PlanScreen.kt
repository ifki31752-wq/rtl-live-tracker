package mv.rtltracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mv.rtltracker.core.Arrivals
import mv.rtltracker.core.Geo
import mv.rtltracker.core.Planner
import mv.rtltracker.core.Route
import mv.rtltracker.core.Stop
import java.time.LocalTime

private const val NONE = 0
private const val FROM = 1
private const val TO = 2

@Composable
fun PlanScreen(state: UiState, vm: TransitViewModel, onShowRoute: (Route) -> Unit) {
    var picking by remember { mutableIntStateOf(NONE) }
    val from = state.stops.firstOrNull { it.code == state.planFrom }
    val to = state.stops.firstOrNull { it.code == state.planTo }
    val locate = rememberLocateAction(vm, moveMap = false)

    if (picking != NONE) {
        StopPicker(state, onCancel = { picking = NONE }) { stop ->
            if (picking == FROM) vm.setPlanFrom(stop.code) else vm.setPlanTo(stop.code)
            picking = NONE
        }
        return
    }
    val trips = remember(state.routes, from, to) {
        if (from == null || to == null) emptyList() else Planner.plan(state.routes, from, to)
    }
    Column(Modifier.fillMaxSize()) {
        Header("Plan a trip")
        LoadState(state, vm)
        Column(Modifier.padding(16.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picking = FROM }, modifier = Modifier.fillMaxWidth()) {
                Text("From: ${from?.name ?: "choose a stop"}")
            }
            OutlinedButton(onClick = { picking = TO }, modifier = Modifier.fillMaxWidth()) {
                Text("To: ${to?.name ?: "choose a stop"}")
            }
            Row {
                TextButton(onClick = {
                    vm.setPlanFrom(to?.code)
                    vm.setPlanTo(from?.code)
                }) { Text("Swap") }
                val here = state.userLocation
                TextButton(onClick = {
                    if (here == null) {
                        locate()
                    } else {
                        vm.setPlanFrom(state.stops.minByOrNull { Geo.distance(here, it.position) }?.code)
                    }
                }) { Text(if (here == null) "Find my location" else "Start at nearest stop") }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (from != null && to != null && trips.isEmpty()) {
                item { Text("No ride with up to one change was found between these stops.", Modifier.padding(16.dp)) }
            }
            items(trips) { trip ->
                Card(Modifier.fillMaxWidth().padding(16.dp, 6.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (trip.legs.size == 1) "Direct" else "1 change",
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        for (leg in trip.legs) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                RouteBadge(leg.route)
                                Column {
                                    Text("${leg.from.name} → ${leg.to.name}")
                                    val next = if (state.scheduleIsToday) {
                                        Arrivals.upcoming(leg.from.departures, LocalTime.now(MaleZone), 2)
                                    } else {
                                        emptyList()
                                    }
                                    val times = if (next.isEmpty()) "no scheduled time" else "scheduled ${next.joinToString()}"
                                    Text("${leg.stops} stops · $times", style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = { onShowRoute(leg.route) }) { Text("Track ${leg.route.number}") }
                                }
                            }
                        }
                        val fare = trip.legs.mapNotNull { it.route.fare }
                        if (fare.size == trip.legs.size) Text("Listed fare: MVR ${fare.sum().toInt()}")
                    }
                }
            }
        }
    }
}

@Composable
private fun StopPicker(state: UiState, onCancel: () -> Unit, onPick: (Stop) -> Unit) {
    var query by remember { mutableStateOf("") }
    BackHandler(onBack = onCancel)
    val stops = state.stops
        .filter { query.isBlank() || it.name.contains(query.trim(), true) }
        .sortedByDescending { it.code in state.favouriteStops }
    Column(Modifier.fillMaxSize()) {
        Header("Choose a stop", onCancel)
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text("Search stops") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp, 0.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(stops, key = { it.code }) { stop ->
                ListItem(
                    headlineContent = { Text(stop.name) },
                    supportingContent = { Text(state.routesServing(stop.code).joinToString(" · ") { it.number }) },
                    modifier = Modifier.clickable { onPick(stop) },
                )
            }
        }
    }
}
