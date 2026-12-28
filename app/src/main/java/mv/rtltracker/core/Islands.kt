package mv.rtltracker.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class IslandKind(val label: String) {
    LOCAL("Local island"), RESORT("Resort island"), AIRPORT("Airport"), OTHER("Island")
}

data class Place(val kind: String, val name: String, val position: GeoPoint2)

data class Island(
    val name: String,
    val dhivehi: String,
    val atoll: String,
    val position: GeoPoint2,
    val lengthM: Int,
    val widthM: Int,
    /** 0 when OpenStreetMap has no figure. */
    val population: Int,
    val hasSettlement: Boolean,
    val counts: Map<String, Int>,
    val places: List<Place>,
) {
    /** Stable across app updates unless the island itself is moved in the source data. */
    val id = "$name|${"%.3f".format(java.util.Locale.US, position.lat)}|${"%.3f".format(java.util.Locale.US, position.lon)}"

    /** A reading of what is mapped there, not an official classification. */
    val kind = when {
        hasSettlement || "school" in counts || "police" in counts || "mosque" in counts && "resort" !in counts -> IslandKind.LOCAL
        "airport" in counts -> IslandKind.AIRPORT
        "resort" in counts || "hotel" in counts -> IslandKind.RESORT
        else -> IslandKind.OTHER
    }
}

data class Day(val date: String, val min: Double, val max: Double, val rainChance: Int?, val code: Int, val sunrise: String, val sunset: String)

data class Weather(
    val temperature: Double,
    val feels: Double?,
    val windKmh: Double,
    val windFrom: Double,
    val humidity: Int?,
    val code: Int,
    val days: List<Day>,
)

data class Sea(val waveM: Double, val periodS: Double?, val from: Double?, val temperature: Double?)

object Islands {
    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray) ?: emptyList()
    private fun JsonElement?.str() = (this as? JsonPrimitive)?.content?.takeIf { it != "null" }
    private fun JsonElement?.num() = str()?.toDoubleOrNull()

    fun parse(json: String): List<Island> = Json.parseToJsonElement(json).arr().mapNotNull { element ->
        val o = element.obj() ?: return@mapNotNull null
        Island(
            name = o["n"].str() ?: return@mapNotNull null,
            dhivehi = o["d"].str().orEmpty(),
            atoll = o["a"].str().orEmpty(),
            position = GeoPoint2(o["y"].num() ?: return@mapNotNull null, o["x"].num() ?: return@mapNotNull null),
            lengthM = o["l"].num()?.toInt() ?: 0,
            widthM = o["w"].num()?.toInt() ?: 0,
            population = o["p"].num()?.toInt() ?: 0,
            hasSettlement = o["t"].str() == "true",
            counts = o["c"].obj()?.mapValues { it.value.num()?.toInt() ?: 0 }.orEmpty(),
            places = o["s"].arr().mapNotNull {
                val s = it.obj() ?: return@mapNotNull null
                Place(
                    s["k"].str() ?: return@mapNotNull null,
                    s["n"].str() ?: return@mapNotNull null,
                    GeoPoint2(s["y"].num() ?: return@mapNotNull null, s["x"].num() ?: return@mapNotNull null),
                )
            },
        )
    }

    /** Ferry ways as drawn in OpenStreetMap: name to path. */
    fun ferries(json: String): List<Pair<String, List<GeoPoint2>>> = Json.parseToJsonElement(json).arr().mapNotNull { element ->
        val o = element.obj() ?: return@mapNotNull null
        val line = o["g"].arr().mapNotNull { p -> p.arr().let { GeoPoint2(it.getOrNull(0).num() ?: return@let null, it.getOrNull(1).num() ?: return@let null) } }
        if (line.size < 2) null else o["n"].str().orEmpty() to line
    }

    /** Names of mapped ferry routes that start or end near the island. */
    fun ferriesAt(island: Island, ferries: List<Pair<String, List<GeoPoint2>>>): List<String> {
        val reach = maxOf(island.lengthM, island.widthM) / 2 + 400
        return ferries.filter { (name, line) ->
            name.isNotBlank() && (Geo.distance(line.first(), island.position) < reach || Geo.distance(line.last(), island.position) < reach)
        }.map { it.first }.distinct().sorted()
    }

    fun weather(json: String): Weather? {
        val root = Json.parseToJsonElement(json).obj() ?: return null
        val now = root["current"].obj() ?: return null
        val daily = root["daily"].obj()
        fun column(name: String) = daily?.get(name).arr()
        val days = column("time").mapIndexedNotNull { i, date ->
            Day(
                date = date.str() ?: return@mapIndexedNotNull null,
                min = column("temperature_2m_min").getOrNull(i).num() ?: return@mapIndexedNotNull null,
                max = column("temperature_2m_max").getOrNull(i).num() ?: return@mapIndexedNotNull null,
                rainChance = column("precipitation_probability_max").getOrNull(i).num()?.toInt(),
                code = column("weather_code").getOrNull(i).num()?.toInt() ?: -1,
                sunrise = column("sunrise").getOrNull(i).str()?.substringAfter('T').orEmpty(),
                sunset = column("sunset").getOrNull(i).str()?.substringAfter('T').orEmpty(),
            )
        }
        return Weather(
            temperature = now["temperature_2m"].num() ?: return null,
            feels = now["apparent_temperature"].num(),
            windKmh = now["wind_speed_10m"].num() ?: return null,
            windFrom = now["wind_direction_10m"].num() ?: 0.0,
            humidity = now["relative_humidity_2m"].num()?.toInt(),
            code = now["weather_code"].num()?.toInt() ?: -1,
            days = days,
        )
    }

    fun sea(json: String): Sea? {
        val now = Json.parseToJsonElement(json).obj()?.get("current").obj() ?: return null
        return Sea(
            waveM = now["wave_height"].num() ?: return null,
            periodS = now["wave_period"].num(),
            from = now["wave_direction"].num(),
            temperature = now["sea_surface_temperature"].num(),
        )
    }

    /** WMO weather codes. */
    fun sky(code: Int) = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 80..82 -> "Showers"
        in 95..99 -> "Thunderstorm"
        else -> "Unknown"
    }

    fun skyEmoji(code: Int) = when (code) {
        0 -> "☀️"
        1, 2 -> "⛅"
        3, 45, 48 -> "☁️"
        in 51..67, in 80..82 -> "🌧️"
        in 95..99 -> "⛈️"
        else -> "🌡️"
    }

    fun placeLabel(kind: String) = when (kind) {
        "guest_house" -> "Guesthouses"
        "mosque" -> "Mosques"
        "school" -> "Schools"
        "hospital" -> "Hospitals"
        "clinic" -> "Clinics"
        "pharmacy" -> "Pharmacies"
        "police" -> "Police"
        "bank" -> "Banks"
        "atm" -> "ATMs"
        "cafe" -> "Cafés"
        "restaurant" -> "Restaurants"
        "shop" -> "Shops"
        "hotel" -> "Hotels"
        "resort" -> "Resorts"
        "fuel" -> "Fuel"
        "post_office" -> "Post offices"
        "ferry_terminal" -> "Ferry terminals"
        "airport" -> "Airport"
        else -> kind
    }

    /** Passport level from the number of islands marked visited. */
    fun rank(visited: Int) = when {
        visited >= 100 -> "Ocean legend"
        visited >= 50 -> "Atoll master"
        visited >= 20 -> "Navigator"
        visited >= 5 -> "Island hopper"
        visited >= 1 -> "Explorer"
        else -> "Newcomer"
    }
}
