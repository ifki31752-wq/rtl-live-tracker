package mv.rtltracker.core

/** Infers where a bus is heading from its movement and the route's stop order. */
object Direction {
    private const val MAX_OFF_ROUTE_M = 350.0
    private const val MAX_ANGLE = 75.0

    fun infer(bus: TrackedBus, route: Route): Heading? {
        val bearing = bus.bearing ?: return null
        val stops = route.stops
        if (stops.size < 2) return null
        val best = (0 until stops.lastIndex)
            .map { i ->
                val a = stops[i].position
                val b = stops[i + 1].position
                Triple(i, Geo.distanceToSegment(bus.position, a, b), Geo.angleBetween(bearing, Geo.bearing(a, b)))
            }
            .filter { it.second <= MAX_OFF_ROUTE_M && it.third <= MAX_ANGLE }
            .minByOrNull { it.second + it.third } ?: return null
        // Routes are loops: the stop farthest from the start is where the bus turns back.
        val turn = stops.indices.maxBy { Geo.distance(stops[0].position, stops[it].position) }
        val towards = if (best.first < turn) stops[turn].name else route.endStationName ?: stops.last().name
        return Heading(stops[best.first + 1], towards)
    }
}
