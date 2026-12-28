package mv.rtltracker.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Island
import mv.rtltracker.core.Sea
import mv.rtltracker.core.Weather
import mv.rtltracker.data.IslandRepository

data class IslandState(
    val islands: List<Island> = emptyList(),
    val ferries: List<Pair<String, List<GeoPoint2>>> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val saved: Set<String> = emptySet(),
    val visited: Set<String> = emptySet(),
    val weatherFor: String? = null,
    val weather: Weather? = null,
    val sea: Sea? = null,
    val weatherError: Boolean = false,
)

class IslandViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = IslandRepository(app)
    private val prefs = app.getSharedPreferences("islands", Context.MODE_PRIVATE)
    private var weatherJob: Job? = null

    private val _state = MutableStateFlow(
        IslandState(
            saved = prefs.getStringSet("saved", emptySet()).orEmpty().toSet(),
            visited = prefs.getStringSet("visited", emptySet()).orEmpty().toSet(),
        ),
    )
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val islands = repository.islands()
                val ferries = repository.ferries()
                _state.update { it.copy(islands = islands, ferries = ferries, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Island data could not be loaded.") }
            }
        }
    }

    fun loadWeather(island: Island) {
        weatherJob?.cancel()
        _state.update { it.copy(weatherFor = island.id, weather = null, sea = null, weatherError = false) }
        weatherJob = viewModelScope.launch {
            val sea = async { repository.sea(island.position) }
            try {
                val weather = repository.weather(island.position)
                _state.update { it.copy(weather = weather) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(weatherError = true) }
            }
            val result = sea.await()
            _state.update { it.copy(sea = result) }
        }
    }

    fun toggleSaved(id: String) = store("saved") { it.copy(saved = if (id in it.saved) it.saved - id else it.saved + id) }
    fun toggleVisited(id: String) = store("visited") { it.copy(visited = if (id in it.visited) it.visited - id else it.visited + id) }

    private fun store(key: String, change: (IslandState) -> IslandState) {
        _state.update(change)
        prefs.edit().putStringSet(key, if (key == "saved") _state.value.saved else _state.value.visited).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
        _state.update { it.copy(saved = emptySet(), visited = emptySet()) }
    }
}
