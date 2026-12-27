package mv.rtltracker.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import mv.rtltracker.core.BusTracker
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.TrackedBus
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

private fun GeoPoint2.toGeo() = GeoPoint(lat, lon)

private const val STOP_ZOOM = 15.0

/** Survives tab switches so the map reopens where the rider left it. */
private object Camera {
    var center = GeoPoint(4.1925, 73.5250) // between Malé and Hulhumalé
    var zoom = 13.5
    var handledFocus = 0L
}

/** Owns the osmdroid view and keeps its overlays in step with app state. */
private class MapController(context: Context) {
    var onBus: (TrackedBus) -> Unit = {}
    var onStop: (String) -> Unit = {}
    var onMapTap: () -> Unit = {}

    val view: MapView
    private val lines = FolderOverlay()
    private val stops = FolderOverlay()
    private val busLayer = FolderOverlay()
    private val busMarkers = mutableMapOf<String, Marker>()
    private val animators = mutableMapOf<String, ValueAnimator>()
    private val userMarker: Marker
    private val icons = mutableMapOf<String, BitmapDrawable>()
    private val density = context.resources.displayMetrics.density
    private var lineKey: Any? = null
    private var stopKey: Any? = null

    init {
        Configuration.getInstance().load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = context.packageName
        view = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            setMinZoomLevel(12.0)
            setMaxZoomLevel(19.0)
            setScrollableAreaLimitDouble(BoundingBox(4.30, 73.62, 4.10, 73.42))
            controller.setZoom(Camera.zoom)
            controller.setCenter(Camera.center)
            // Invert lightness for a dark basemap.
            val invert = ColorMatrix(
                floatArrayOf(
                    -0.8f, 0f, 0f, 0f, 215f,
                    0f, -0.8f, 0f, 0f, 215f,
                    0f, 0f, -0.8f, 0f, 225f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            val grey = ColorMatrix().apply { setSaturation(0.15f) }
            grey.postConcat(invert)
            overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(grey))
        }
        userMarker = marker().apply { icon = dot(0xFF3B82F6.toInt(), 18f) }
        view.overlays.add(
            MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                    onMapTap()
                    return true
                }

                override fun longPressHelper(p: GeoPoint?) = false
            }),
        )
        view.overlays.add(lines)
        view.overlays.add(stops)
        view.overlays.add(busLayer)
    }

    private fun marker() = Marker(view).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setInfoWindow(null)
        setOnMarkerClickListener { _, _ -> true }
    }

    fun update(state: UiState, buses: List<TrackedBus>, now: Long) {
        updateLines(state)
        updateStops(state)
        updateBuses(state, buses, now)
        view.overlays.remove(userMarker)
        state.userLocation?.let {
            userMarker.position = it.toGeo()
            view.overlays.add(userMarker)
        }
        state.focus?.takeIf { it.id != Camera.handledFocus }?.let {
            Camera.handledFocus = it.id
            view.controller.setZoom(16.0)
            view.controller.animateTo(it.position.toGeo())
        }
        view.invalidate()
    }

    private fun updateLines(state: UiState) {
        val key = listOf(state.filter, state.routes.map { it.code }, state.shapes.keys.toSet())
        if (key == lineKey) return
        lineKey = key
        lines.items.clear()
        for (route in state.routes) {
            if (state.filter != null && state.filter != route.code) continue
            // Without road geometry, show a route only when selected, joining its stops.
            val shape = state.shapes[route.code]
                ?: if (state.filter != null) listOf(route.stops.map { it.position }) else continue
            val color = routeColorInt(route.colorHex)
            for (part in shape) {
                lines.add(
                    Polyline().apply {
                        setPoints(part.map { it.toGeo() })
                        outlinePaint.color = if (state.filter == null) (color and 0x00FFFFFF) or 0x66000000 else color
                        outlinePaint.strokeWidth = (if (state.filter == null) 2.5f else 5f) * density
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        setInfoWindow(null)
                        setOnClickListener { _, _, _ -> false }
                    },
                )
            }
        }
    }

    fun updateStops(state: UiState) {
        val zoomedIn = view.zoomLevelDouble >= STOP_ZOOM
        val key = listOf(state.filter, state.selectedStop, state.routes.map { it.code }, zoomedIn)
        if (key == stopKey) return
        stopKey = key
        stops.items.clear()
        val shown = when {
            state.filter != null -> state.route(state.filter)?.stops.orEmpty()
            zoomedIn -> state.stops
            else -> state.stops.filter { it.code == state.selectedStop }
        }
        for (stop in shown.distinctBy { it.code }) {
            val selected = stop.code == state.selectedStop
            stops.add(
                marker().apply {
                    position = stop.position.toGeo()
                    title = stop.name
                    icon = dot(if (selected) 0xFF8B5CF6.toInt() else 0xFF9CA3AF.toInt(), if (selected) 20f else 12f)
                    setOnMarkerClickListener { _, _ -> onStop(stop.code); true }
                },
            )
        }
    }

    private fun updateBuses(state: UiState, buses: List<TrackedBus>, now: Long) {
        val keys = buses.map(::busKey).toSet()
        (busMarkers.keys - keys).toList().forEach { key ->
            animators.remove(key)?.cancel()
            busLayer.remove(busMarkers.remove(key))
        }
        for (bus in buses) {
            val route = state.route(bus.routeCode) ?: continue
            val key = busKey(bus)
            val target = bus.position.toGeo()
            var marker = busMarkers[key]
            if (marker == null) {
                marker = marker().also { it.position = target; busMarkers[key] = it; busLayer.add(it) }
            } else if (marker.relatedObject != target) {
                glide(key, marker, target)
            }
            marker.relatedObject = target
            marker.icon = busIcon(
                route.number,
                if (BusTracker.isStale(bus, now)) 0xFF55555F.toInt() else routeColorInt(route.colorHex),
                bus.bearing,
                key == state.selectedBus,
            )
            marker.setOnMarkerClickListener { _, _ -> onBus(bus); true }
        }
    }

    /** Animates between two positions RTL actually reported; never past the newest one. */
    private fun glide(key: String, marker: Marker, target: GeoPoint) {
        animators.remove(key)?.cancel()
        val start = GeoPoint(marker.position.latitude, marker.position.longitude)
        animators[key] = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            addUpdateListener {
                val t = it.animatedValue as Float
                marker.position = GeoPoint(
                    start.latitude + (target.latitude - start.latitude) * t,
                    start.longitude + (target.longitude - start.longitude) * t,
                )
                view.invalidate()
            }
            start()
        }
    }

    private fun dot(color: Int, sizeDp: Float): BitmapDrawable = icons.getOrPut("dot/$color/$sizeDp") {
        // Padding around the dot gives a comfortable touch target.
        val size = (maxOf(sizeDp, 32f) * density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF000000.toInt()
        canvas.drawCircle(size / 2f, size / 2f, sizeDp * density / 2, paint)
        paint.color = color
        canvas.drawCircle(size / 2f, size / 2f, sizeDp * density / 2 - 2 * density, paint)
        BitmapDrawable(view.resources, bitmap)
    }

    private fun busIcon(number: String, color: Int, bearing: Double?, selected: Boolean): BitmapDrawable {
        val angle = bearing?.let { ((it / 10).toInt() * 10).toFloat() }
        return icons.getOrPut("bus/$number/$color/$angle/$selected") {
            val size = (48 * density).toInt()
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = size / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            if (angle != null) {
                canvas.save()
                canvas.rotate(angle, c, c)
                paint.color = 0xFFFFFFFF.toInt()
                canvas.drawPath(
                    Path().apply {
                        moveTo(c, 0f)
                        lineTo(c - 8 * density, 10 * density)
                        lineTo(c + 8 * density, 10 * density)
                        close()
                    },
                    paint,
                )
                canvas.restore()
            }
            paint.color = if (selected) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            canvas.drawCircle(c, c, 17 * density, paint)
            paint.color = color
            canvas.drawCircle(c, c, 14 * density, paint)
            paint.color = 0xFFFFFFFF.toInt()
            paint.textSize = 11 * density
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.setShadowLayer(2 * density, 0f, 0f, 0xFF000000.toInt())
            canvas.drawText(number, c, c + 4 * density, paint)
            BitmapDrawable(view.resources, bitmap)
        }
    }

    fun release() {
        animators.values.forEach { it.cancel() }
        Camera.center = GeoPoint(view.mapCenter.latitude, view.mapCenter.longitude)
        Camera.zoom = view.zoomLevelDouble
        view.onDetach()
    }
}

@Composable
fun TransitMap(
    state: UiState,
    buses: List<TrackedBus>,
    now: Long,
    onBus: (TrackedBus) -> Unit,
    onStop: (String) -> Unit,
    onMapTap: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember { MapController(context) }
    var zoomedIn by remember { mutableStateOf(Camera.zoom >= STOP_ZOOM) }
    val latestState by rememberUpdatedState(state)
    controller.onBus = onBus
    controller.onStop = onStop
    controller.onMapTap = onMapTap

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) controller.view.onResume()
            if (event == Lifecycle.Event.ON_PAUSE) controller.view.onPause()
        }
        val zoomListener = object : MapListener {
            override fun onScroll(event: ScrollEvent?) = false
            override fun onZoom(event: ZoomEvent?): Boolean {
                zoomedIn = controller.view.zoomLevelDouble >= STOP_ZOOM
                controller.updateStops(latestState)
                return false
            }
        }
        owner.lifecycle.addObserver(observer)
        controller.view.addMapListener(zoomListener)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.view.removeMapListener(zoomListener)
            controller.release()
        }
    }

    AndroidView(
        factory = { controller.view },
        modifier = Modifier,
        update = {
            zoomedIn // re-run when crossing the stop zoom threshold
            controller.update(state, buses, now)
        },
    )
}
