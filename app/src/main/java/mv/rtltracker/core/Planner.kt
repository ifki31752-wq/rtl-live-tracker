package mv.rtltracker.core

/** One bus ride: board at [from], stay for [stops] stops, leave at [to]. */
data class Leg(val route: Route, val from: Stop, val to: Stop, val stops: Int)

data class Trip(val legs: List<Leg>) {
    val cost: Int get() = legs.sumOf { it.stops } + (legs.size - 1) * 6
}

/** Finds rides using only RTL's published stop order. It does not predict travel time. */
object Planner {
    /** Stops this close count as the same place (e.g. opposite sides of a road). */
    private const val SAME_PLACE_M = 180.0

    fun plan(routes: List<Route>, from: Stop, to: Stop, limit: Int = 5): List<Trip> {
        if (near(from, to)) return emptyList()
        val direct = routes.mapNotNull { r -> ride(r, from, to)?.let { Trip(listOf(it)) } }
        if (direct.isNotEmpty()) return direct.sortedBy { it.cost }.take(limit)
        val changes = mutableListOf<Trip>()
        for (a in routes) {
            for (b in routes) {
                if (a.code == b.code) continue
                var best: Trip? = null
                for (change in a.stops) {
                    if (near(change, from) || near(change, to)) continue
                    val first = ride(a, from, change) ?: continue
                    val second = ride(b, first.to, to) ?: continue
                    val trip = Trip(listOf(first, second))
                    if (best == null || trip.cost < best.cost) best = trip
                }
                best?.let(changes::add)
            }
        }
        return changes.sortedBy { it.cost }.take(limit)
    }

    /** The shortest ride on [route] between two places, or null if it does not go that way. */
    fun ride(route: Route, from: Stop, to: Stop): Leg? {
        val s = route.stops
        if (s.size < 2) return null
        val isLoop = Geo.distance(s.first().position, s.last().position) < 300
        var best: Leg? = null
        for (i in s.indices) {
            if (!near(s[i], from)) continue
            for (j in s.indices) {
                if (i == j || !near(s[j], to)) continue
                val count = when {
                    j > i -> j - i
                    // The terminal is listed at both ends of a loop; count it once.
                    isLoop -> s.size - i + j - if (near(s.first(), s.last())) 1 else 0
                    else -> continue
                }
                if (best == null || count < best.stops) best = Leg(route, s[i], s[j], count)
            }
        }
        return best
    }

    private fun near(a: Stop, b: Stop) =
        a.code == b.code || Geo.distance(a.position, b.position) <= SAME_PLACE_M
}

object Alerts {
    const val RADIUS_M = 350.0

    /** A moving bus close to the stop and heading broadly towards it. */
    fun approaching(bus: TrackedBus, stop: GeoPoint2): Boolean {
        val bearing = bus.bearing ?: return false
        val distance = Geo.distance(bus.position, stop)
        return distance <= RADIUS_M &&
            (distance < 40 || Geo.angleBetween(bearing, Geo.bearing(bus.position, stop)) <= 70)
    }

    /** Rough walking minutes: straight line plus 35% for streets, at 1.35 m/s. */
    fun walkMinutes(metres: Double): Int = kotlin.math.ceil(metres * 1.35 / (1.35 * 60)).toInt().coerceAtLeast(1)
}
