package mv.rtltracker.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import mv.rtltracker.core.Geo
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Island
import mv.rtltracker.core.IslandKind
import mv.rtltracker.core.Islands
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MaleCentre = GeoPoint2(4.1755, 73.5093)
private val FILTERS = listOf("All", "Local", "Resort", "Airport", "Saved", "Visited")

private fun openInMaps(context: android.content.Context, at: GeoPoint2, name: String) {
    val uri = Uri.parse("geo:${at.lat},${at.lon}?q=${at.lat},${at.lon}(${Uri.encode(name)})")
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

@Composable
fun IslandsScreen(state: IslandState, here: GeoPoint2?, onIsland: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var atoll by rememberSaveable { mutableStateOf<String?>(null) }
    var nearest by rememberSaveable { mutableStateOf(false) }

    val atolls = remember(state.islands) { state.islands.map { it.atoll }.filter { it.isNotEmpty() }.distinct().sorted() }
    val shown = remember(state.islands, query, filter, atoll, nearest, here, state.saved, state.visited) {
        val q = query.trim()
        state.islands.filter { i ->
            (q.isEmpty() || i.name.contains(q, true) || i.atoll.contains(q, true) || i.dhivehi.contains(q)) &&
                (atoll == null || i.atoll == atoll) &&
                when (filter) {
                    "Local" -> i.kind == IslandKind.LOCAL
                    "Resort" -> i.kind == IslandKind.RESORT
                    "Airport" -> "airport" in i.counts
                    "Saved" -> i.id in state.saved
                    "Visited" -> i.id in state.visited
                    else -> true
                }
        }.let { list -> if (nearest) list.sortedBy { Geo.distance(here ?: MaleCentre, it.position) } else list }
    }

    Column(Modifier.fillMaxSize()) {
        WaveHeader("Islands", "${state.islands.size} named islands · ${state.visited.size} visited")
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let { Text(it, color = Warning, modifier = Modifier.padding(16.dp)) }
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text("Island or atoll") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(nearest, { nearest = !nearest }, { Text(if (here == null) "Near Malé" else "Near me") })
            for (f in FILTERS) FilterChip(filter == f, { filter = f }, { Text(f) })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in atolls) FilterChip(atoll == a, { atoll = if (atoll == a) null else a }, { Text(a) })
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(shown, key = { index, i -> "${i.id}#$index" }) { index, island ->
                ListItem(
                    headlineContent = { Text(island.name + if (island.id in state.visited) "  ✓" else "") },
                    supportingContent = { Text("${island.kind.label} · ${island.atoll}") },
                    trailingContent = { Text(metres(Geo.distance(here ?: MaleCentre, island.position)), color = Sand) },
                    modifier = Modifier.appear(if (index < 10) index else 0).clickable { onIsland(island.id) },
                )
            }
            item {
                if (shown.isEmpty() && !state.loading) Text("No matching islands.", Modifier.padding(16.dp))
                Text(
                    "Island data © OpenStreetMap contributors (ODbL). Some islands or details may be missing or wrong.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, modifier = Modifier.weight(1.4f))
    }
}

@Composable
private fun WeatherCard(state: IslandState, onRetry: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(16.dp).animateContentSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val w = state.weather
            if (state.weatherError) {
                Text("Weather is unavailable right now.", color = Warning)
                TextButton(onClick = onRetry) { Text("Retry") }
            } else if (w == null) {
                Text("Loading weather…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val shown by animateFloatAsState(w.temperature.toFloat(), tween(900), label = "temperature")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Islands.skyEmoji(w.code), style = MaterialTheme.typography.displaySmall)
                    Text("  ${shown.toInt()}°C", style = MaterialTheme.typography.displaySmall, color = Teal)
                }
                Text(Islands.sky(w.code) + (w.feels?.let { " · feels ${it.toInt()}°" }.orEmpty()) + (w.humidity?.let { " · humidity $it%" }.orEmpty()))
                Text("Wind ${w.windKmh.toInt()} km/h from the ${Geo.compass(w.windFrom)}")
                state.sea?.let { sea ->
                    Text(
                        "Waves ${"%.1f".format(Locale.US, sea.waveM)} m" +
                            (sea.periodS?.let { " every ${it.toInt()} s" }.orEmpty()) +
                            (sea.temperature?.let { " · sea ${it.toInt()}°C" }.orEmpty()),
                    )
                }
                w.days.firstOrNull()?.let { Text("Sunrise ${it.sunrise} · sunset ${it.sunset}", color = Sand) }
                for (day in w.days.drop(1).take(5)) {
                    Row(Modifier.fillMaxWidth()) {
                        val name = runCatching { LocalDate.parse(day.date).format(DateTimeFormatter.ofPattern("EEE d", Locale.US)) }.getOrDefault(day.date)
                        Text(name, Modifier.weight(1f))
                        Text(Islands.skyEmoji(day.code), Modifier.weight(0.5f))
                        Text("${day.min.toInt()}° / ${day.max.toInt()}°", Modifier.weight(1f))
                        Text(day.rainChance?.let { "rain $it%" }.orEmpty(), Modifier.weight(1f))
                    }
                }
                Text("Weather and waves: Open-Meteo.com (CC BY 4.0). A forecast, not marine safety advice.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun IslandScreen(
    state: IslandState,
    islands: IslandViewModel,
    id: String,
    here: GeoPoint2?,
    onBack: () -> Unit,
    onShowMap: (GeoPoint2) -> Unit,
) {
    val context = LocalContext.current
    val island: Island? = state.islands.firstOrNull { it.id == id }
    if (island == null) {
        Column { Header("Island", onBack) }
        return
    }
    LaunchedEffect(island.id) { islands.loadWeather(island) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        WaveHeader(island.name, listOf(island.dhivehi, island.kind.label, island.atoll).filter { it.isNotEmpty() }.joinToString(" · ")) {
            TextButton(onClick = onBack) { Text("‹ Back") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val visited = island.id in state.visited
            Button(onClick = { islands.toggleVisited(island.id) }) { Text(if (visited) "✓ Visited" else "Mark visited") }
            OutlinedButton(onClick = { islands.toggleSaved(island.id) }) { Text(if (island.id in state.saved) "★ Saved" else "☆ Save") }
            OutlinedButton(onClick = { onShowMap(island.position) }) { Text("Map") }
            OutlinedButton(onClick = { openInMaps(context, island.position, island.name) }) { Text("Directions") }
            OutlinedButton(onClick = { share(context, "${island.name}, ${island.atoll} ${mapLink(island.position)}") }) { Text("Share") }
        }
        WeatherCard(state.takeIf { it.weatherFor == island.id } ?: IslandState()) { islands.loadWeather(island) }

        SectionTitle("About")
        Fact("Size", if (island.lengthM > 20) "about ${metres(island.lengthM.toDouble())} × ${metres(island.widthM.toDouble())}" else "not mapped")
        if (island.population > 0) Fact("Population", "%,d (as mapped)".format(Locale.US, island.population))
        Fact("Coordinates", "%.5f, %.5f".format(Locale.US, island.position.lat, island.position.lon))
        Fact("From Malé", "${metres(Geo.distance(MaleCentre, island.position))} ${Geo.compass(Geo.bearing(MaleCentre, island.position))}, straight line")
        here?.let { Fact("From you", "${metres(Geo.distance(it, island.position))} ${Geo.compass(Geo.bearing(it, island.position))}") }

        val ferries = remember(island.id, state.ferries) { Islands.ferriesAt(island, state.ferries) }
        if (ferries.isNotEmpty()) {
            SectionTitle("Ferry routes drawn on the map")
            ferries.forEach { Fact("⛴", it) }
            Text("No timetable is included. Check with the operator.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 4.dp))
        }

        if (island.counts.isNotEmpty()) {
            SectionTitle("What's mapped here")
            for ((kind, count) in island.counts.entries.sortedByDescending { it.value }) {
                val named = island.places.filter { it.kind == kind }
                Column(Modifier.animateContentSize()) {
                    ListItem(
                        headlineContent = { Text(Islands.placeLabel(kind)) },
                        trailingContent = { Text("$count", color = Teal) },
                        modifier = Modifier.clickable { expanded = if (expanded == kind) null else kind },
                    )
                    if (expanded == kind) {
                        for (place in named) {
                            TextButton(onClick = { openInMaps(context, place.position, place.name) }) { Text(place.name) }
                        }
                        if (named.isEmpty()) Text("No names mapped.", Modifier.padding(16.dp, 4.dp))
                    }
                }
            }
        }

        SectionTitle("Emergency")
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, number) in listOf("Police" to "119", "Ambulance" to "102", "Fire" to "118", "Coast guard" to "191")) {
                OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) } }) {
                    Text("$label $number")
                }
            }
        }
        Text(
            "Island data © OpenStreetMap contributors. It can be incomplete or out of date.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}
