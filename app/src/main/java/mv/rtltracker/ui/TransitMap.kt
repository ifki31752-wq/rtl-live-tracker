package mv.rtltracker.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import mv.rtltracker.core.BusShape
import mv.rtltracker.core.Flight
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.TrackedBus
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val TILT_3D = 55.0

private fun GeoPoint2.latLng() = LatLng(lat, lon)
private fun GeoPoint2.point() = Point.fromLngLat(lon, lat)
private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)

/** Survives tab switches so the map reopens where the rider left it. */
private object Camera {
    var position: CameraPosition? = null
    var handledFocus = 0L
}

/** Owns the MapLibre view and keeps its GPU layers in step with app state. */
private class MapController(context: Context) {
    var onBus: (TrackedBus) -> Unit = {}
    var onStop: (String) -> Unit = {}
    var onMapTap: () -> Unit = {}
    var onUserMoved: () -> Unit = {}
    var onError: (String) -> Unit = {}
    var onFlight: (String) -> Unit = {}

    private val density = context.resources.displayMetrics.density
    val view: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null

    private var state = UiState()
    private var buses = emptyList<TrackedBus>()
    private var stale = emptySet<String>()
    private var lineKey: Any? = null
    private var stopKey: Any? = null
    private var busKeyState: Any? = null
    private var flightKey: List<Flight>? = null
    private var drawnZoom = 14.8
    private var userKey: Any? = null
    private var threeD: Boolean? = null
    private var followed: GeoPoint2? = null
    private val shown = mutableMapOf<String, GeoPoint2>()
    private var animator: ValueAnimator? = null

    init {
        MapLibre.getInstance(context)
        view = MapView(context)
        view.onCreate(null)
        view.addOnDidFailLoadingMapListener {
            if (style == null) onError("The map couldn't load. Check your connection, then reopen the Map tab.")
        }
        view.getMapAsync(::ready)
    }

    private fun ready(m: MapLibreMap) {
        map = m
        m.uiSettings.isLogoEnabled = false
        m.uiSettings.isAttributionEnabled = false
        m.uiSettings.setCompassMargins(0, (150 * density).toInt(), (12 * density).toInt(), 0)
        m.setMinZoomPreference(11.0)
        m.setMaxZoomPreference(19.0)
        m.setLatLngBoundsForCameraTarget(LatLngBounds.from(4.27, 73.60, 4.13, 73.45))
        m.cameraPosition = Camera.position ?: CameraPosition.Builder()
            .target(LatLng(4.1755, 73.5093)).zoom(14.8).tilt(TILT_3D).bearing(-20.0).build()
        m.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onUserMoved()
        }
        m.addOnMapClickListener { tap(m, it) }
        // Bus models are resized after zooming so they stay readable.
        m.addOnCameraIdleListener {
            if (kotlin.math.abs(m.cameraPosition.zoom - drawnZoom) > 0.25) {
                drawnZoom = m.cameraPosition.zoom
                busKeyState = null
                apply()
            }
        }
        m.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded ->
            addLayers(loaded)
            style = loaded
            apply()
        }
    }

    private fun addLayers(s: Style) {
        if (s.getSource("openmaptiles") != null) {
            val buildings = FillExtrusionLayer("rtl-buildings", "openmaptiles")
            buildings.setSourceLayer("building")
            buildings.setMinZoom(13.5f)
            buildings.setProperties(
                PropertyFactory.fillExtrusionColor(0xFF2A2740.toInt()),
                PropertyFactory.fillExtrusionHeight(
                    Expression.coalesce(Expression.get("render_height"), Expression.literal(8)),
                ),
                PropertyFactory.fillExtrusionBase(
                    Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0)),
                ),
                PropertyFactory.fillExtrusionOpacity(0.85f),
            )
            s.addLayer(buildings)
        }
        for (id in listOf("routes", "stops", "user", "buses", "models", "flights")) s.addSource(GeoJsonSource("rtl-$id"))
        s.addLayer(
            LineLayer("rtl-route-lines", "rtl-routes").withProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.lineWidth(Expression.get("width")),
                PropertyFactory.lineOpacity(Expression.get("opacity")),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        s.addLayer(
            CircleLayer("rtl-stop-dots", "rtl-stops").withProperties(
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleRadius(Expression.get("radius")),
                PropertyFactory.circleStrokeColor(0xFF000000.toInt()),
                PropertyFactory.circleStrokeWidth(2f),
            ),
        )
        s.addLayer(
            CircleLayer("rtl-user-dot", "rtl-user").withProperties(
                PropertyFactory.circleColor(0xFF3B82F6.toInt()),
                PropertyFactory.circleRadius(8f),
                PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()),
                PropertyFactory.circleStrokeWidth(3f),
            ),
        )
        s.addLayer(
            FillExtrusionLayer("rtl-bus-models", "rtl-models").withProperties(
                PropertyFactory.fillExtrusionColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.fillExtrusionBase(Expression.get("base")),
                PropertyFactory.fillExtrusionHeight(Expression.get("height")),
            ),
        )
        s.addLayer(
            SymbolLayer("rtl-bus-badges", "rtl-buses").withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconOffset(arrayOf(0f, -34f)),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        s.addImage("plane", planeBitmap())
        s.addLayer(
            SymbolLayer("rtl-planes", "rtl-flights").withProperties(
                PropertyFactory.iconImage("plane"),
                PropertyFactory.iconRotate(Expression.get("track")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }

    private fun tap(m: MapLibreMap, at: LatLng): Boolean {
        val p = m.projection.toScreenLocation(at)
        val r = 20 * density
        val box = RectF(p.x - r, p.y - r, p.x + r, p.y + r)
        val plane = m.queryRenderedFeatures(box, "rtl-planes").firstOrNull()?.getStringProperty("id")
        if (plane != null) {
            onFlight(plane)
            return true
        }
        val busId = m.queryRenderedFeatures(box, "rtl-bus-badges", "rtl-bus-models").firstOrNull()?.getStringProperty("id")
        val bus = buses.firstOrNull { busKey(it) == busId }
        if (bus != null) {
            onBus(bus)
            return true
        }
        val stop = m.queryRenderedFeatures(box, "rtl-stop-dots").firstOrNull()?.getStringProperty("id")
        if (stop != null) onStop(stop) else onMapTap()
        return true
    }

    fun render(newState: UiState, newBuses: List<TrackedBus>, newStale: Set<String>) {
        state = newState
        buses = newBuses
        stale = newStale
        apply()
    }

    private fun apply() {
        val m = map ?: return
        val s = style ?: return
        applyRoutes(s)
        applyStops(s)
        applyUser(s)
        applyBuses(s)
        applyFlights(s)
        applyCamera(m)
    }

    private fun source(s: Style, id: String) = s.getSourceAs<GeoJsonSource>("rtl-$id")

    private fun applyRoutes(s: Style) {
        val key = listOf(state.filter, state.routes.map { it.code }, state.shapes.keys.toSet())
        if (key == lineKey) return
        lineKey = key
        val features = mutableListOf<Feature>()
        for (route in state.routes) {
            if (state.filter != null && state.filter != route.code) continue
            // Without road geometry, a selected route is shown by joining its stops.
            val shape = state.shapes[route.code]
                ?: if (state.filter != null) listOf(route.stops.map { it.position }) else continue
            for (part in shape) {
                features += Feature.fromGeometry(LineString.fromLngLats(part.map { it.point() })).apply {
                    addStringProperty("color", hex(routeColorInt(route.colorHex)))
                    addNumberProperty("width", if (state.filter == null) 2.5 else 6.0)
                    addNumberProperty("opacity", if (state.filter == null) 0.45 else 1.0)
                }
            }
        }
        source(s, "routes")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun applyStops(s: Style) {
        val key = listOf(state.filter, state.selectedStop, state.alertStop, state.routes.map { it.code })
        if (key == stopKey) return
        stopKey = key
        val stops = state.filter?.let { state.route(it)?.stops.orEmpty() } ?: state.stops
        val features = stops.distinctBy { it.code }.map { stop ->
            val selected = stop.code == state.selectedStop
            val alert = stop.code == state.alertStop
            Feature.fromGeometry(stop.position.point()).apply {
                addStringProperty("id", stop.code)
                addStringProperty("color", if (alert) "#FBBF24" else if (selected) "#8B5CF6" else "#9CA3AF")
                addNumberProperty("radius", if (selected || alert) 9 else 4)
            }
        }
        source(s, "stops")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun applyUser(s: Style) {
        if (state.userLocation == userKey) return
        userKey = state.userLocation
        val features = listOfNotNull(state.userLocation?.let { Feature.fromGeometry(it.point()) })
        source(s, "user")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** Glides between two positions RTL actually reported; never past the newest one. */
    private fun applyBuses(s: Style) {
        val key = listOf(buses.map { Triple(busKey(it), it.position, it.bearing) }, stale, state.selectedBus, state.routes.size)
        if (key == busKeyState) return
        busKeyState = key
        animator?.cancel()
        val start = buses.associate { busKey(it) to (shown[busKey(it)] ?: it.position) }
        val moving = buses.any { start[busKey(it)] != it.position }

        fun draw(t: Float) {
            val features = buses.mapNotNull { bus ->
                val route = state.route(bus.routeCode) ?: return@mapNotNull null
                val id = busKey(bus)
                val from = start.getValue(id)
                val at = GeoPoint2(
                    from.lat + (bus.position.lat - from.lat) * t,
                    from.lon + (bus.position.lon - from.lon) * t,
                )
                shown[id] = at
                val color = if (id in stale) 0xFF55555F.toInt() else routeColorInt(route.colorHex)
                val selected = id == state.selectedBus
                val icon = "bus-${route.number}-${hex(color)}-$selected"
                if (s.getImage(icon) == null) s.addImage(icon, badgeBitmap(route.number, color, selected))
                Feature.fromGeometry(at.point()).apply {
                    addStringProperty("id", id)
                    addStringProperty("icon", icon)
                    bus.bearing?.let { addNumberProperty("bearing", it) }
                }
            }
            source(s, "buses")?.setGeoJson(FeatureCollection.fromFeatures(features))
            source(s, "models")?.setGeoJson(FeatureCollection.fromFeatures(busModels()))
        }

        shown.keys.retainAll(start.keys)
        if (!moving) {
            draw(1f)
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            addUpdateListener { draw(it.animatedValue as Float) }
            start()
        }
    }

    /** Each bus as stacked 3D blocks: body, windows, roof and windscreen. */
    private fun busModels(): List<Feature> {
        val metresPerDp = 78_063.0 / Math.pow(2.0, drawnZoom)
        val length = (44 * metresPerDp).coerceIn(10.0, 500.0)
        return buses.flatMap { bus ->
            val route = state.route(bus.routeCode) ?: return@flatMap emptyList<Feature>()
            val id = busKey(bus)
            val at = shown[id] ?: bus.position
            val heading = bus.bearing ?: 0.0
            // With no known heading, draw a square block so no direction is implied.
            val long = if (bus.bearing == null) length * 0.55 else length
            val wide = if (bus.bearing == null) length * 0.55 else length * 0.4
            val body = hex(if (id in stale) 0xFF55555F.toInt() else routeColorInt(route.colorHex))
            fun block(color: String, along: Double, across: Double, base: Double, top: Double, forward: Double = 0.0): Feature {
                val ring = BusShape.rectangle(at, heading, along, across, forward).map { it.point() }
                return Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
                    addStringProperty("id", id)
                    addStringProperty("color", color)
                    addNumberProperty("base", base * length)
                    addNumberProperty("height", top * length)
                }
            }
            listOfNotNull(
                block("#111118", long * 0.86, wide * 0.92, 0.0, 0.05),
                block(body, long, wide, 0.05, 0.17),
                block("#1B2233", long * 0.97, wide * 0.97, 0.17, 0.27),
                block(body, long, wide, 0.27, 0.32),
                block("#E5E7EB", long * 0.5, wide * 0.6, 0.32, 0.35),
                bus.bearing?.let { block("#93C5FD", long * 0.06, wide * 0.9, 0.14, 0.28, long * 0.49) },
            )
        }
    }

    private fun applyFlights(s: Style) {
        if (state.flights == flightKey) return
        flightKey = state.flights
        val features = state.flights.map { flight ->
            Feature.fromGeometry(flight.position.point()).apply {
                addStringProperty("id", flight.hex)
                addNumberProperty("track", flight.track ?: 0.0)
            }
        }
        source(s, "flights")?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun planeBitmap(): Bitmap {
        val size = (34 * density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val u = size / 24f
        val path = Path().apply {
            moveTo(12 * u, 1 * u)
            for ((x, y) in listOf(14f to 9f, 23f to 14f, 23f to 16f, 14f to 13f, 13f to 19f, 16f to 22f, 12f to 21f, 8f to 22f, 11f to 19f, 10f to 13f, 1f to 16f, 1f to 14f, 10f to 9f)) {
                lineTo(x * u, y * u)
            }
            close()
        }
        val canvas = Canvas(bitmap)
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFBBF24.toInt() })
        return bitmap
    }

    private fun applyCamera(m: MapLibreMap) {
        if (threeD != state.threeD) {
            val first = threeD == null
            threeD = state.threeD
            // Keep the saved tilt when returning to the tab; only react to the button.
            if (!first || !state.threeD) {
                m.animateCamera(CameraUpdateFactory.tiltTo(if (state.threeD) TILT_3D else 0.0), 500)
            }
        }
        state.focus?.takeIf { it.id != Camera.handledFocus }?.let {
            Camera.handledFocus = it.id
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(it.position.latLng(), 16.5), 900)
        }
        val target = if (state.following) buses.firstOrNull { busKey(it) == state.selectedBus }?.position else null
        if (target != null && target != followed) {
            m.animateCamera(CameraUpdateFactory.newLatLng(target.latLng()), 900)
        }
        followed = target
    }

    private fun badgeBitmap(number: String, color: Int, selected: Boolean): Bitmap {
        val size = (38 * density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (selected) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        canvas.drawCircle(c, c, 18 * density, paint)
        paint.color = color
        canvas.drawCircle(c, c, 15 * density, paint)
        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = 11 * density
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.setShadowLayer(2 * density, 0f, 0f, 0xFF000000.toInt())
        canvas.drawText(number, c, c + 4 * density, paint)
        return bitmap
    }

    private var started = false
    private var resumed = false

    fun lifecycle(event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_START -> if (!started) { view.onStart(); started = true }
            Lifecycle.Event.ON_RESUME -> if (!resumed) { view.onResume(); resumed = true }
            Lifecycle.Event.ON_PAUSE -> if (resumed) { view.onPause(); resumed = false }
            Lifecycle.Event.ON_STOP -> if (started) { view.onStop(); started = false }
            else -> Unit
        }
    }

    fun release() {
        animator?.cancel()
        Camera.position = map?.cameraPosition ?: Camera.position
        lifecycle(Lifecycle.Event.ON_PAUSE)
        lifecycle(Lifecycle.Event.ON_STOP)
        style = null
        map = null
        view.onDestroy()
    }
}

@Composable
fun TransitMap(
    state: UiState,
    buses: List<TrackedBus>,
    stale: Set<String>,
    onBus: (TrackedBus) -> Unit,
    onStop: (String) -> Unit,
    onMapTap: () -> Unit,
    onUserMoved: () -> Unit,
    onError: (String) -> Unit,
    onFlight: (String) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember { MapController(context) }
    controller.onBus = onBus
    controller.onStop = onStop
    controller.onMapTap = onMapTap
    controller.onUserMoved = onUserMoved
    controller.onError = onError
    controller.onFlight = onFlight

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> controller.lifecycle(event) }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }

    AndroidView(
        factory = { controller.view },
        modifier = Modifier,
        update = { controller.render(state, buses, stale) },
    )
}
