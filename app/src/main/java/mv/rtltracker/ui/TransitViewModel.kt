package mv.rtltracker.ui

import android.app.Application
import android.content.Context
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
import mv.rtltracker.core.Alerts
import mv.rtltracker.core.BusTracker
import mv.rtltracker.core.Community
import mv.rtltracker.core.EtaRow
import mv.rtltracker.core.Flight
import mv.rtltracker.data.FlightRepository
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Route
import mv.rtltracker.core.Stop
import mv.rtltracker.core.TrackedBus
import mv.rtltracker.data.Analytics
import mv.rtltracker.data.AppDatabase
import mv.rtltracker.data.AuthRepository
import mv.rtltracker.data.Notifier
import mv.rtltracker.data.SessionStore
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
    val favouriteRoutes: Set<String> = emptySet(),
    val favouriteStops: Set<String> = emptySet(),
    val threeD: Boolean = true,
    /** Keep the camera on the selected bus. */
    val following: Boolean = false,
    /** Stop to announce approaching buses for, while the app is open. */
    val alertStop: String? = null,
    val planFrom: String? = null,
    val planTo: String? = null,
    /** Increments when an alert fires, so the screen can vibrate once. */
    val alertCount: Int = 0,
    val busesEnabled: Boolean = true,
    val flightsEnabled: Boolean = true,
    val showFlights: Boolean = false,
    val flights: List<Flight> = emptyList(),
    val flightStatus: String? = null,
    val selectedFlight: String? = null,
    /** False when an administrator has switched the source off for everyone. */
    val busesAllowed: Boolean = true,
    val flightsAllowed: Boolean = true,
    val messagingAllowed: Boolean = true,
    val analyticsAvailable: Boolean = false,
    val analyticsOn: Boolean = false,
    val notificationsOn: Boolean = false,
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

    private val prefs = app.getSharedPreferences("rider", Context.MODE_PRIVATE)
    private val announced = mutableSetOf<String>()

    private val analytics = Analytics(app)
    private val auth = AuthRepository(SessionStore(app))

    private val _state = MutableStateFlow(
        UiState(
            favouriteRoutes = prefs.getStringSet("routes", emptySet()).orEmpty().toSet(),
            favouriteStops = prefs.getStringSet("stops", emptySet()).orEmpty().toSet(),
            threeD = prefs.getBoolean("threeD", true),
            busesEnabled = prefs.getBoolean("buses", true) && prefs.getBoolean("busesAllowed", true),
            flightsEnabled = prefs.getBoolean("flights", true) && prefs.getBoolean("flightsAllowed", true),
            busesAllowed = prefs.getBoolean("busesAllowed", true),
            flightsAllowed = prefs.getBoolean("flightsAllowed", true),
            messagingAllowed = prefs.getBoolean("messagingAllowed", true),
            analyticsAvailable = analytics.available,
            analyticsOn = analytics.enabled,
            notificationsOn = prefs.getBoolean("notifications", false),
        ),
    )
    val state = _state.asStateFlow()

    init {
        analytics.watchCrashes()
        analytics.count("app_open")
        loadRoutes()
    }

    fun visited(screen: String) = analytics.count(screen)

    fun setAnalytics(on: Boolean) {
        analytics.setEnabled(on)
        _state.update { it.copy(analyticsOn = on) }
    }

    fun setNotifications(on: Boolean) {
        prefs.edit().putBoolean("notifications", on).apply()
        _state.update { it.copy(notificationsOn = on) }
    }

    /** Administrator switches, checked while the app is visible. The last answer is remembered. */
    suspend fun pollConfig() {
        if (!auth.configured) return
        while (true) {
            try {
                applySwitches(Community.switches(auth.publicConfig()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the last known switches.
            }
            delay(300_000)
        }
    }

    private fun applySwitches(switches: Map<String, Boolean>) {
        val buses = switches["buses"] ?: true
        val flights = switches["flights"] ?: true
        val messaging = switches["messaging"] ?: true
        val before = _state.value
        prefs.edit().putBoolean("busesAllowed", buses).putBoolean("flightsAllowed", flights)
            .putBoolean("messagingAllowed", messaging).apply()
        _state.update { it.copy(busesAllowed = buses, flightsAllowed = flights, messagingAllowed = messaging) }
        if (buses != before.busesAllowed) applyBuses()
        if (flights != before.flightsAllowed) applyFlights()
    }

    fun loadRoutes() {
        viewModelScope.launch {
            _state.update { it.copy(loadingRoutes = true, routesError = null) }
            repository.cachedRoutes()?.let(::publish)
            if (!_state.value.busesEnabled) {
                _state.update { it.copy(loadingRoutes = false) }
                return@launch
            }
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
            _state.map { s ->
                val alertRoutes = s.alertStop?.let { stop -> s.routesServing(stop).map { it.code } }.orEmpty()
                if (!s.busesEnabled) emptyList()
                else (s.filter?.let { listOf(it) + alertRoutes } ?: s.routes.map { it.code }).distinct()
            }.distinctUntilChanged(),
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

    private val flightRepository = FlightRepository()

    /** Only while the flight layer is on and the app is visible. */
    suspend fun pollFlights() {
        _state.map { it.showFlights && it.flightsEnabled }.distinctUntilChanged().collectLatest { on ->
            while (on) {
                try {
                    val flights = flightRepository.nearMale()
                    _state.update {
                        it.copy(flights = flights, flightStatus = if (flights.isEmpty()) "No aircraft received near Malé" else "${flights.size} aircraft · adsb.lol")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    analytics.count("flight_error")
                    _state.update { it.copy(flights = emptyList(), flightStatus = "Flight data unavailable") }
                }
                delay(10_000)
            }
        }
    }

    fun toggleFlights() = _state.update {
        if (!it.showFlights) analytics.count("flights_on")
        it.copy(showFlights = !it.showFlights, flights = emptyList(), selectedFlight = null, flightStatus = "Loading flights…")
    }

    fun selectFlight(hex: String) = _state.update {
        it.copy(selectedFlight = hex, selectedBus = null, selectedStop = null, etaRoutes = emptySet(), following = false)
    }

    fun setBusesEnabled(on: Boolean) {
        prefs.edit().putBoolean("buses", on).apply()
        applyBuses()
    }

    private fun applyBuses() {
        val on = prefs.getBoolean("buses", true) && _state.value.busesAllowed
        // Cached routes stay; live requests stop and positions are removed.
        _state.update { it.copy(busesEnabled = on, buses = emptyList(), etaRoutes = emptySet(), lastLiveAt = null, liveError = null) }
        if (on) { loadRoutes() }
    }

    fun setFlightsEnabled(on: Boolean) {
        prefs.edit().putBoolean("flights", on).apply()
        applyFlights()
    }

    private fun applyFlights() {
        val on = prefs.getBoolean("flights", true) && _state.value.flightsAllowed
        _state.update { it.copy(flightsEnabled = on, showFlights = it.showFlights && on, flights = emptyList(), selectedFlight = null) }
    }

    fun forgetLocation() = _state.update { it.copy(userLocation = null) }

    fun clearLocalData() {
        prefs.edit().remove("routes").remove("stops").remove("threeD").apply()
        _state.update {
            it.copy(favouriteRoutes = emptySet(), favouriteStops = emptySet(), alertStop = null, planFrom = null, planTo = null, userLocation = null, message = "Saved choices cleared.")
        }
    }

    private suspend fun pollOnce(codes: List<String>) {
        if (!_state.value.busesEnabled) return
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
        if (!_state.value.busesEnabled) return
        val now = System.currentTimeMillis()
        var failed = 0
        var firstError: Throwable? = null
        for ((code, result) in results) {
            result.onSuccess { tracker.update(code, it, now) }
                .onFailure { failed++; if (firstError == null) firstError = it }
        }
        if (failed > 0) analytics.count("bus_error")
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
        checkAlert()
    }

    suspend fun pollArrivals() {
        _state.map { it.etaRoutes }.distinctUntilChanged().collectLatest { codes ->
            while (codes.isNotEmpty() && _state.value.busesEnabled) {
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
        _state.update { it.copy(filter = code, selectedBus = null, selectedStop = null, etaRoutes = emptySet(), following = false) }

    fun selectBus(bus: TrackedBus) = _state.update {
        it.copy(selectedBus = busKey(bus), selectedStop = null, selectedFlight = null, etaRoutes = setOf(bus.routeCode), following = false)
    }

    fun selectStop(code: String) = _state.update { s ->
        s.copy(
            selectedStop = code,
            selectedFlight = null,
            selectedBus = null,
            following = false,
            etaRoutes = s.routesServing(code).map { it.code }.toSet(),
        )
    }

    fun clearSelection() =
        _state.update { it.copy(selectedBus = null, selectedStop = null, selectedFlight = null, etaRoutes = emptySet(), following = false) }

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

    /** Moves the live map to any point, such as an island. */
    fun showPlace(position: GeoPoint2) {
        _state.update { it.copy(filter = null) }
        clearSelection()
        focus(position)
    }

    fun showBusOnMap(bus: TrackedBus) {
        _state.update { it.copy(filter = bus.routeCode) }
        selectBus(bus)
        focus(bus.position)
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

    private fun checkAlert() {
        val s = _state.value
        val stop = s.stops.firstOrNull { it.code == s.alertStop } ?: return
        val routes = s.routesServing(stop.code).map { it.code }.toSet()
        val bus = s.buses.firstOrNull {
            it.routeCode in routes && busKey(it) !in announced && Alerts.approaching(it, stop.position)
        } ?: return
        announced += busKey(bus)
        val number = s.route(bus.routeCode)?.number.orEmpty()
        val text = "$number bus ${bus.id} is near ${stop.name}"
        _state.update { it.copy(message = text, alertCount = it.alertCount + 1) }
        if (s.notificationsOn) Notifier.show(getApplication(), text)
    }

    fun toggleAlert(stopCode: String) {
        announced.clear()
        val on = _state.value.alertStop != stopCode
        _state.update {
            it.copy(
                alertStop = if (on) stopCode else null,
                message = if (on) "Alert set. Keep the app open to receive it." else "Alert turned off.",
            )
        }
        if (on) checkAlert()
    }

    fun toggleFavouriteRoute(code: String) {
        _state.update { it.copy(favouriteRoutes = it.favouriteRoutes.toggle(code)) }
        prefs.edit().putStringSet("routes", _state.value.favouriteRoutes).apply()
    }

    fun toggleFavouriteStop(code: String) {
        _state.update { it.copy(favouriteStops = it.favouriteStops.toggle(code)) }
        prefs.edit().putStringSet("stops", _state.value.favouriteStops).apply()
    }

    private fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value

    fun toggle3d() {
        _state.update { it.copy(threeD = !it.threeD) }
        prefs.edit().putBoolean("threeD", _state.value.threeD).apply()
    }

    fun toggleFollow() = _state.update { it.copy(following = !it.following) }
    fun stopFollowing() = _state.update { if (it.following) it.copy(following = false) else it }

    fun setPlanFrom(code: String?) = _state.update { it.copy(planFrom = code) }
    fun setPlanTo(code: String?) = _state.update { it.copy(planTo = code) }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }
    fun messageShown() = _state.update { it.copy(message = null) }
}
