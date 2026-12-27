package mv.rtltracker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import mv.rtltracker.core.BusTracker
import mv.rtltracker.core.EtaRow
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Route
import mv.rtltracker.core.Stop
import mv.rtltracker.core.TrackedBus
import mv.rtltracker.data.AppDatabase
import mv.rtltracker.data.LocationProvider
import mv.rtltracker.data.RtlApi
import mv.rtltracker.data.Routes
import mv.rtltracker.data.TransitRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

val MaleZone: ZoneId = ZoneId.of("Indian/Maldives")

data class UiState(
    val routes: List<Route> = emptyList(),
    val routesSavedAt: Long = 0,
    val loadingRoutes: Boolean = true,
    val routesError: String? = null,
    val shapes: Map<String, List<List<GeoPoint2>>> = emptyMap(),
    val filter: String? = null,
    val buses: List<TrackedBus> = emptyList(),
    val loadingLive: Boolean = false,
    val lastLiveAt: Long? = null,
    val liveError: String? = null,
    val selectedBus: String? = null,
    val selectedStop: String? = null,
    /** Route shown on a detail screen or implied by a selection; its arrivals are polled. */
    val etaRoutes: Set<String> = emptySet(),
    val etas: Map<String, List<EtaRow>> = emptyMap(),
    val userLocation: GeoPoint2? = null,
    val locating: Boolean = false,
    /** Increments when the map should move to the user or the selection. */
    val focus: MapFocus? = null,
    val message: String? = null,
) {
    fun route(code: String) = routes.firstOrNull { it.code == code }

    /** Stops de-duplicated by code across routes. */
    val stops: List<Stop> by lazy { routes.flatMap { it.stops }.distinctBy { it.code }.sortedBy { it.name } }

    fun routesServing(stopCode: String) = routes.filter { r -> r.stops.any { it.code == stopCode } }

    /** Published times are only trusted on the Malé calendar day they were fetched. */
    val scheduleIsToday: Boolean
        get() = routesSavedAt > 0 &&
            Instant.ofEpochMilli(routesSavedAt).atZone(MaleZone).toLocalDate() == LocalDate.now(MaleZone)
}

data class MapFocus(val id: Long, val position: GeoPoint2)

fun busKey(bus: TrackedBus) = "${bus.routeCode}/${bus.id}"

class TransitViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = TransitRepository(RtlApi.create(), AppDatabase.create(app).cache())
    private val location = LocationProvider(app)
    private val tracker = BusTracker()
    private val refreshTick = MutableStateFlow(0)

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        loadRoutes()
    }

    fun loadRoutes() {
        viewModelScope.launch {
            _state.update { it.copy(loadingRoutes = true, routesError = null) }
            repository.cachedRoutes()?.let(::publish)
            try {
                publish(repository.refreshRoutes())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(routesError = TransitRepository.describe(e)) }
            }
            _state.update { it.copy(loadingRoutes = false) }
            for (route in _state.value.routes) {
                val shape = repository.shape(route.code) ?: continue
                _state.update { it.copy(shapes = it.shapes + (route.code to shape)) }
            }
        }
    }

    private fun publish(routes: Routes) =
        _state.update { it.copy(routes = routes.list, routesSavedAt = routes.savedAt) }

    /**
     * Polls live positions until cancelled. The UI runs this only while the app is visible,
     * so nothing is fetched in the background.
     */
    suspend fun pollPositions() {
        // Returning to the app: retry a failed first load, or renew yesterday's timetable.
        if (!_state.value.loadingRoutes && !_state.value.scheduleIsToday) loadRoutes()
        combine(
            _state.map { s -> s.filter?.let { listOf(it) } ?: s.routes.map { it.code } }.distinctUntilChanged(),
            refreshTick,
        ) { codes, _ -> codes }.collectLatest { codes ->
            if (codes.isEmpty()) return@collectLatest
            while (true) {
                pollOnce(codes)
                // RTL positions change about every 11 s; poll the whole network less often.
                delay(if (codes.size == 1) 11_000 else 20_000)
            }
        }
    }

    private suspend fun pollOnce(codes: List<String>) {
        _state.update { it.copy(loadingLive = true) }
        val limit = Semaphore(4)
        val results = coroutineScope {
            codes.map { code ->
                async {
                    limit.withPermit {
                        code to try {
                            Result.success(repository.liveBuses(code))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }
            }.awaitAll()
        }
        val now = System.currentTimeMillis()
        var failed = 0
        var firstError: Throwable? = null
        for ((code, result) in results) {
            result.onSuccess { tracker.update(code, it, now) }
                .onFailure { failed++; if (firstError == null) firstError = it }
        }
        val error = firstError?.let {
            if (failed == codes.size) TransitRepository.describe(it)
            else "$failed of ${codes.size} routes did not respond."
        }
        _state.update {
            it.copy(
                buses = tracker.snapshot(now),
                loadingLive = false,
                lastLiveAt = if (failed < codes.size) now else it.lastLiveAt,
                liveError = error,
            )
        }
    }

    suspend fun pollArrivals() {
        _state.map { it.etaRoutes }.distinctUntilChanged().collectLatest { codes ->
            while (codes.isNotEmpty()) {
                for (code in codes) {
                    val rows = try {
                        repository.etas(code)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null // Show "not available" instead of a stale estimate.
                    }
                    _state.update { it.copy(etas = if (rows == null) it.etas - code else it.etas + (code to rows)) }
                }
                delay(20_000)
            }
        }
    }

    fun refresh() {
        if (_state.value.routes.isEmpty() || !_state.value.scheduleIsToday) loadRoutes()
        refreshTick.value++
    }

    fun setFilter(code: String?) =
        _state.update { it.copy(filter = code, selectedBus = null, selectedStop = null, etaRoutes = emptySet()) }

    fun selectBus(bus: TrackedBus) = _state.update {
        it.copy(selectedBus = busKey(bus), selectedStop = null, etaRoutes = setOf(bus.routeCode))
    }

    fun selectStop(code: String) = _state.update { s ->
        s.copy(
            selectedStop = code,
            selectedBus = null,
            etaRoutes = s.routesServing(code).map { it.code }.toSet(),
        )
    }

    fun clearSelection() =
        _state.update { it.copy(selectedBus = null, selectedStop = null, etaRoutes = emptySet()) }

    fun watchArrivals(codes: Set<String>) = _state.update { it.copy(etaRoutes = codes) }

    /** Leaving a detail screen: go back to polling only what the map selection needs. */
    fun stopWatching() = _state.update { s ->
        val bus = s.buses.firstOrNull { busKey(it) == s.selectedBus }
        val codes = s.selectedStop?.let { stop -> s.routesServing(stop).map { it.code }.toSet() }
        s.copy(etaRoutes = codes ?: setOfNotNull(bus?.routeCode))
    }

    fun showStopOnMap(stop: Stop) {
        _state.update { it.copy(filter = null) }
        selectStop(stop.code)
        focus(stop.position)
    }

    fun showRouteOnMap(route: Route) {
        setFilter(route.code)
        route.stops.firstOrNull()?.let { focus(it.position) }
    }

    private fun focus(position: GeoPoint2) =
        _state.update { it.copy(focus = MapFocus(System.nanoTime(), position)) }

    /** Call only after location permission is granted. */
    fun locate(moveMap: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(locating = true) }
            val position = location.current()
            _state.update {
                it.copy(
                    locating = false,
                    userLocation = position ?: it.userLocation,
                    message = if (position == null) "Couldn't get your location. Check that Location is on." else it.message,
                )
            }
            if (position != null && moveMap) focus(position)
        }
    }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }
    fun messageShown() = _state.update { it.copy(message = null) }
}
