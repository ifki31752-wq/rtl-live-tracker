package mv.rtltracker.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import mv.rtltracker.core.Flight
import mv.rtltracker.core.Flights
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Aircraft around Velana International Airport from adsb.lol (open data, ODbL).
 * The query is a fixed point; the rider's location is never sent.
 */
class FlightRepository {
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun nearMale(): List<Flight> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.adsb.lol/v2/point/4.19/73.53/100")
            .header("User-Agent", "RTLLiveTracker (personal, non-commercial)")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Flight service error ${response.code}")
            Flights.parse(Json.parseToJsonElement(response.body!!.string()))
        }
    }
}
