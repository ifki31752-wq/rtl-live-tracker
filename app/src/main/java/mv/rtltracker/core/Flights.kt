package mv.rtltracker.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An aircraft as reported by a community ADS-B network. */
data class Flight(
    val hex: String,
    val callsign: String?,
    val registration: String?,
    val type: String?,
    val position: GeoPoint2,
    val altitudeFeet: Int?,
    val onGround: Boolean,
    val speedKnots: Double?,
    val track: Double?,
    /** Seconds between the last position message and the server's reply. */
    val positionAgeSeconds: Double?,
)

object Flights {
    private const val MAX_AGE_S = 90.0

    fun parse(root: JsonElement): List<Flight> {
        val list = (root as? JsonObject)?.get("ac") as? JsonArray
            ?: throw Parsing.FormatException("Flight response has no \"ac\" list")
        return list.mapNotNull { element ->
            val a = element as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (a[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()
            val hex = text("hex") ?: return@mapNotNull null
            val lat = text("lat")?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = text("lon")?.toDoubleOrNull() ?: return@mapNotNull null
            val age = text("seen_pos")?.toDoubleOrNull()
            if (age != null && age > MAX_AGE_S) return@mapNotNull null
            val altitude = text("alt_baro")
            Flight(
                hex = hex,
                callsign = text("flight")?.ifEmpty { null },
                registration = text("r"),
                type = text("t"),
                position = GeoPoint2(lat, lon),
                altitudeFeet = altitude?.toDoubleOrNull()?.toInt(),
                onGround = altitude == "ground",
                speedKnots = text("gs")?.toDoubleOrNull(),
                track = text("track")?.toDoubleOrNull(),
                positionAgeSeconds = age,
            )
        }
    }
}

/** Ground outlines for drawing a bus as a 3D shape. Not to scale: size follows the zoom level. */
object BusShape {
    /** Closed rectangle centred on [centre]; [along] is metres in the heading direction. */
    fun rectangle(centre: GeoPoint2, heading: Double, along: Double, across: Double, forward: Double = 0.0): List<GeoPoint2> {
        val h = Math.toRadians(heading)
        val metresPerDegLat = 111_320.0
        val metresPerDegLon = 111_320.0 * kotlin.math.cos(Math.toRadians(centre.lat))
        fun corner(f: Double, r: Double): GeoPoint2 {
            val north = f * kotlin.math.cos(h) - r * kotlin.math.sin(h)
            val east = f * kotlin.math.sin(h) + r * kotlin.math.cos(h)
            return GeoPoint2(centre.lat + north / metresPerDegLat, centre.lon + east / metresPerDegLon)
        }
        val a = along / 2
        val c = across / 2
        val first = corner(forward + a, -c)
        return listOf(first, corner(forward + a, c), corner(forward - a, c), corner(forward - a, -c), first)
    }
}
