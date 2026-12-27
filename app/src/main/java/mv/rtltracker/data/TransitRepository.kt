package mv.rtltracker.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mv.rtltracker.core.EtaRow
import mv.rtltracker.core.GeoPoint2
import mv.rtltracker.core.Parsing
import mv.rtltracker.core.RawBus
import mv.rtltracker.core.Route
import retrofit2.HttpException
import java.io.IOException

data class Routes(val list: List<Route>, val savedAt: Long, val error: String? = null)

class TransitRepository(private val api: RtlApi, private val dao: CacheDao) {

    suspend fun cachedRoutes(): Routes? = read("routes")?.let { (json, at) ->
        withContext(Dispatchers.Default) { runCatching { Routes(Parsing.routes(json), at) }.getOrNull() }
    }

    suspend fun refreshRoutes(): Routes {
        val json = api.routeDetails()
        val routes = withContext(Dispatchers.Default) { Parsing.routes(json) }
        // Never let an empty night-time or maintenance response wipe a good cache.
        if (routes.none { it.stops.isNotEmpty() }) throw Parsing.FormatException("RTL returned no routes")
        val now = System.currentTimeMillis()
        dao.put(CacheEntry("routes", json.toString(), now))
        return Routes(routes, now)
    }

    /** Cached road shape if present, otherwise fetched once. Null if unavailable. */
    suspend fun shape(routeCode: String): List<List<GeoPoint2>>? {
        val key = "shape/$routeCode"
        read(key)?.let { (json, at) ->
            if (System.currentTimeMillis() - at < SHAPE_TTL_MS) {
                withContext(Dispatchers.Default) { runCatching { Parsing.shape(json) }.getOrNull() }?.let { return it }
            }
        }
        return try {
            val json = api.roadShape(body(routeCode))
            val lines = withContext(Dispatchers.Default) { Parsing.shape(json) }
            if (lines.isNotEmpty()) dao.put(CacheEntry(key, json.toString(), System.currentTimeMillis()))
            lines.ifEmpty { null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            read(key)?.let { runCatching { Parsing.shape(it.first) }.getOrNull() }
        }
    }

    suspend fun liveBuses(routeCode: String): List<RawBus> = Parsing.buses(api.liveCoordinates(body(routeCode)))

    suspend fun etas(routeCode: String): List<EtaRow> = Parsing.etas(api.etas(body(routeCode)))

    private suspend fun read(key: String): Pair<JsonElement, Long>? {
        val entry = dao.get(key) ?: return null
        return withContext(Dispatchers.Default) {
            runCatching { Json.parseToJsonElement(entry.body) to entry.savedAt }.getOrNull()
        }
    }

    private fun body(routeCode: String) = JsonObject(mapOf("routeCode" to JsonPrimitive(routeCode)))

    companion object {
        private const val SHAPE_TTL_MS = 7L * 24 * 60 * 60 * 1000

        fun describe(error: Throwable): String = when (error) {
            is HttpException -> "RTL's server answered with error ${error.code()}."
            is IOException -> "Can't reach RTL. Check your connection; some networks block port 4455."
            is Parsing.FormatException, is SerializationException -> "RTL's data format has changed or is unavailable."
            else -> "Something went wrong: ${error.javaClass.simpleName}"
        }
    }
}
