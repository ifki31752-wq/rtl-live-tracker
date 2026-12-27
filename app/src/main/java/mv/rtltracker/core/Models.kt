package mv.rtltracker.core

data class GeoPoint2(val lat: Double, val lon: Double)

data class Stop(
    val code: String,
    val name: String,
    val position: GeoPoint2,
    val order: Int,
    /** Upcoming departures "HH:mm:ss" (Malé time) as published by RTL. */
    val departures: List<String>,
)

data class Route(
    val code: String,
    val number: String,
    val name: String,
    val colorHex: String?,
    val fare: Double?,
    val miniBus: Boolean,
    val endStationName: String?,
    val stops: List<Stop>,
)

/** A position exactly as RTL reports it. RTL sends no timestamp, speed or heading. */
data class RawBus(val id: String, val plate: String, val position: GeoPoint2)

enum class Motion { MOVING, STATIONARY, UNKNOWN }

data class TrackedBus(
    val id: String,
    val plate: String,
    val routeCode: String,
    val position: GeoPoint2,
    /** When this phone last received the bus from RTL. */
    val receivedAt: Long,
    /** When the reported position last changed. */
    val movedAt: Long,
    val firstSeenAt: Long,
    /** Degrees clockwise from north, null until the bus has been seen to move. */
    val bearing: Double?,
)

data class Heading(val nextStop: Stop, val towards: String)

enum class EtaKind { ARRIVING, DUE, DISPATCH }

data class Eta(val minutes: Int, val kind: EtaKind)

data class EtaRow(val vehicle: String, val stopCode: String, val stopOrder: Int, val text: String)
