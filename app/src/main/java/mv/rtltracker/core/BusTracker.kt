package mv.rtltracker.core

/**
 * Turns successive RTL snapshots into tracked buses. It never extrapolates: a bus is only
 * ever drawn where RTL last reported it.
 */
class BusTracker {
    private val buses = mutableMapOf<String, TrackedBus>()

    /** Replace one route's fleet with a successful response. */
    fun update(routeCode: String, fixes: List<RawBus>, now: Long): List<TrackedBus> {
        val seen = mutableSetOf<String>()
        for (fix in fixes) {
            if (!Geo.inServiceArea(fix.position)) continue // drops 0,0 and other bad fixes
            val key = "$routeCode/${fix.id}"
            seen += key
            val old = buses[key]
            buses[key] = if (old == null) {
                TrackedBus(fix.id, fix.plate, routeCode, fix.position, now, now, now, null)
            } else {
                // Sub-threshold differences are GPS jitter; keep the anchor so slow creep still adds up.
                val moved = Geo.distance(old.position, fix.position) >= MOVE_THRESHOLD_M
                old.copy(
                    plate = fix.plate,
                    position = if (moved) fix.position else old.position,
                    receivedAt = now,
                    movedAt = if (moved) now else old.movedAt,
                    bearing = if (moved) Geo.bearing(old.position, fix.position) else old.bearing,
                )
            }
        }
        buses.keys.removeAll { buses[it]?.routeCode == routeCode && it !in seen }
        return snapshot(now)
    }

    /** Drops buses that have not been confirmed recently, e.g. after a network outage. */
    fun snapshot(now: Long): List<TrackedBus> {
        buses.values.removeAll { now - it.receivedAt > DROP_AFTER_MS }
        return buses.values.sortedBy { it.id }
    }

    companion object {
        const val MOVE_THRESHOLD_M = 12.0
        const val STALE_AFTER_MS = 60_000L
        const val DROP_AFTER_MS = 5 * 60_000L
        private const val STOPPED_AFTER_MS = 90_000L

        fun isStale(bus: TrackedBus, now: Long) = now - bus.receivedAt > STALE_AFTER_MS

        fun motion(bus: TrackedBus, now: Long): Motion = when {
            isStale(bus, now) -> Motion.UNKNOWN
            bus.bearing != null && now - bus.movedAt < STOPPED_AFTER_MS -> Motion.MOVING
            now - bus.firstSeenAt >= STOPPED_AFTER_MS && now - bus.movedAt >= STOPPED_AFTER_MS -> Motion.STATIONARY
            else -> Motion.UNKNOWN
        }
    }
}
