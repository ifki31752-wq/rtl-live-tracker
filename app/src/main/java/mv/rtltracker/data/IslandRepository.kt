package mv.rtltracker.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Island
import mv.rtltracker.core.Islands
import mv.rtltracker.core.Sea
import mv.rtltracker.core.Weather
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Island data ships with the app (OpenStreetMap, ODbL). Weather is from Open-Meteo (CC BY 4.0). */
class IslandRepository(private val context: Context) {
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    suspend fun islands(): List<Island> = withContext(Dispatchers.IO) { Islands.parse(asset("islands.json")) }

    suspend fun ferries() = withContext(Dispatchers.IO) { Islands.ferries(asset("ferries.json")) }

    private fun get(url: String): String =
        client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("Weather error ${it.code}")
            it.body!!.string()
        }

    /** Sends the island's position, never the rider's. */
    suspend fun weather(at: GeoPoint2): Weather = withContext(Dispatchers.IO) {
        Islands.weather(
            get(
                "https://api.open-meteo.com/v1/forecast?latitude=${at.lat}&longitude=${at.lon}" +
                    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
                    "&timezone=Indian%2FMaldives",
            ),
        ) ?: throw IOException("Weather unavailable")
    }

    suspend fun sea(at: GeoPoint2): Sea? = withContext(Dispatchers.IO) {
        runCatching {
            Islands.sea(
                get(
                    "https://marine-api.open-meteo.com/v1/marine?latitude=${at.lat}&longitude=${at.lon}" +
                        "&current=wave_height,wave_period,wave_direction,sea_surface_temperature",
                ),
            )
        }.getOrNull()
    }
}
