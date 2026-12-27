package mv.rtltracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import mv.rtltracker.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

/**
 * The endpoints rtl.mv itself calls. They need no key, but MTCC does not document them as a
 * public API, so they may change or be restricted without notice. See README.
 */
interface RtlApi {
    @GET("booking/v2/bus/routedetails")
    suspend fun routeDetails(): JsonElement

    /** Body: {"routeCode":"132"} - the numeric code, not "R2". */
    @POST("booking/v2/bus/roadshape")
    suspend fun roadShape(@Body body: JsonObject): JsonElement

    @POST("booking/v1/bus/livecoordinates")
    suspend fun liveCoordinates(@Body body: JsonObject): JsonElement

    @POST("gps-engine/eta/all-stops-of-route")
    suspend fun etas(@Body body: JsonObject): JsonElement

    companion object {
        fun create(): RtlApi {
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
            return Retrofit.Builder()
                .baseUrl(BuildConfig.RTL_BASE_URL)
                .client(client)
                .addConverterFactory(Json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(RtlApi::class.java)
        }
    }
}
