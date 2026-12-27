package mv.rtltracker.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Tolerant readers for RTL's JSON: a malformed item is skipped, a changed envelope is an error. */
object Parsing {
    class FormatException(message: String) : Exception(message)

    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray) ?: emptyList()
    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun envelope(root: JsonElement, key: String): JsonElement =
        root.obj()?.get(key) ?: throw FormatException("RTL response has no \"$key\"")

    fun routes(root: JsonElement): List<Route> =
        envelope(root, "routeResponse").arr().mapNotNull { element ->
            val r = element.obj() ?: return@mapNotNull null
            val code = r.str("code") ?: return@mapNotNull null
            Route(
                code = code,
                number = r.str("routeNumber") ?: code,
                name = r.str("name")?.trim().orEmpty(),
                colorHex = r.str("color"),
                fare = r.str("fare")?.toDoubleOrNull(),
                miniBus = r.str("isMiniBusRoute") == "1",
                endStationName = r.str("endStationName")?.trim(),
                stops = r["busRouteStopList"].arr().mapNotNull(::stop).sortedBy { it.order },
            )
        }.sortedBy { it.number.drop(1).toIntOrNull() ?: Int.MAX_VALUE }

    private fun stop(element: JsonElement): Stop? {
        val s = element.obj() ?: return null
        val lat = s.str("latitude")?.toDoubleOrNull() ?: return null
        val lon = s.str("longitude")?.toDoubleOrNull() ?: return null
        val position = GeoPoint2(lat, lon)
        if (!Geo.inServiceArea(position)) return null
        return Stop(
            code = s.str("code") ?: return null,
            name = s.str("name")?.trim() ?: return null,
            position = position,
            order = s.str("order")?.toIntOrNull() ?: 0,
            departures = s["timings"].arr().mapNotNull { it.obj()?.str("timing") },
        )
    }

    fun buses(root: JsonElement): List<RawBus> =
        envelope(root, "busList").arr().mapNotNull { element ->
            val b = element.obj() ?: return@mapNotNull null
            val id = b.str("busCode") ?: return@mapNotNull null
            val lat = b.str("latitude")?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = b.str("longitude")?.toDoubleOrNull() ?: return@mapNotNull null
            RawBus(id, b.str("plateNumber") ?: id, GeoPoint2(lat, lon))
        }

    fun etas(root: JsonElement): List<EtaRow> {
        val o = root.obj() ?: throw FormatException("Unexpected ETA response")
        if ("inboundStopsETAList" !in o && "outboundStopsETAList" !in o) {
            throw FormatException("RTL ETA response has no arrival lists")
        }
        return (o["inboundStopsETAList"].arr() + o["outboundStopsETAList"].arr()).mapNotNull { element ->
            val e = element.obj() ?: return@mapNotNull null
            EtaRow(
                vehicle = e.str("vehicleCode") ?: return@mapNotNull null,
                stopCode = e.str("stopCode") ?: return@mapNotNull null,
                stopOrder = e.str("stopOrder")?.toIntOrNull() ?: 0,
                text = e.str("eta") ?: return@mapNotNull null,
            )
        }
    }

    /** GeoJSON to a list of polylines. */
    fun shape(root: JsonElement): List<List<GeoPoint2>> {
        val collection = envelope(root, "roadShape").obj() ?: return emptyList()
        return collection["features"].arr().flatMap { feature ->
            val geometry = feature.obj()?.get("geometry").obj() ?: return@flatMap emptyList()
            val coordinates = geometry["coordinates"].arr()
            val lines = when (geometry.str("type")) {
                "LineString" -> listOf(coordinates)
                "MultiLineString" -> coordinates.map { it.arr() }
                else -> emptyList()
            }
            lines.map { line ->
                line.mapNotNull { pair ->
                    val xy = pair.arr()
                    val lon = (xy.getOrNull(0) as? JsonPrimitive)?.content?.toDoubleOrNull()
                    val lat = (xy.getOrNull(1) as? JsonPrimitive)?.content?.toDoubleOrNull()
                    if (lat != null && lon != null) GeoPoint2(lat, lon) else null
                }
            }.filter { it.size > 1 }
        }
    }
}
