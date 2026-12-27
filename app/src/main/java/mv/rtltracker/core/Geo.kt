package mv.rtltracker.core

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val R = 6_371_000.0

    fun distance(a: GeoPoint2, b: GeoPoint2): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * R * asin(sqrt(h))
    }

    fun bearing(a: GeoPoint2, b: GeoPoint2): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    fun angleBetween(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return min(d, 360 - d)
    }

    /** Metres from p to the segment a-b (flat-earth approximation, fine at city scale). */
    fun distanceToSegment(p: GeoPoint2, a: GeoPoint2, b: GeoPoint2): Double {
        val k = cos(Math.toRadians(p.lat))
        val ax = (a.lon - p.lon) * k
        val ay = a.lat - p.lat
        val dx = (b.lon - a.lon) * k
        val dy = b.lat - a.lat
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else (-(ax * dx + ay * dy) / len).coerceIn(0.0, 1.0)
        val x = ax + t * dx
        val y = ay + t * dy
        return sqrt(x * x + y * y) * Math.toRadians(1.0) * R
    }

    /** Greater Malé, including Villimalé, the airport and Hulhumalé. */
    fun inServiceArea(p: GeoPoint2) = p.lat in 4.14..4.26 && p.lon in 73.46..73.58

    fun compass(bearing: Double): String =
        listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[
            (((bearing + 22.5) % 360) / 45).toInt()
        ]
}
