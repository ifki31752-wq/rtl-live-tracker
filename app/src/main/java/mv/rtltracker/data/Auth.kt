package mv.rtltracker.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mv.rtltracker.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Session(val access: String, val refresh: String, val email: String)

/** Session tokens, encrypted with a key held in the Android Keystore. Passwords are never stored. */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun save(session: Session) {
        val plain = listOf(session.access, session.refresh, session.email).joinToString("\n").toByteArray()
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(plain)
        prefs.edit().putString("s", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }

    fun load(): Session? = runCatching {
        val data = Base64.decode(prefs.getString("s", null) ?: return@runCatching null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(MODE).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        }
        val parts = String(cipher.doFinal(data, 12, data.size - 12)).split("\n")
        Session(parts[0], parts[1], parts[2])
    }.getOrNull()

    fun clear() = prefs.edit().clear().apply()

    private companion object {
        const val ALIAS = "rtl-session"
        const val MODE = "AES/GCM/NoPadding"
    }
}

class AuthException(val status: Int, message: String) : Exception(message)

/** Supabase Auth over HTTPS. Hashing, verification and rate limits happen on the server. */
class AuthRepository(private val store: SessionStore) {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')

    val configured = base.startsWith("https://") && BuildConfig.SUPABASE_KEY.isNotBlank()

    fun session() = store.load()

    private suspend fun call(method: String, path: String, body: JsonObject? = null, token: String? = null): JsonElement =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(base + path).header("apikey", BuildConfig.SUPABASE_KEY)
            token?.let { builder.header("Authorization", "Bearer $it") }
            val payload = body?.toString()?.toRequestBody("application/json".toMediaType())
                ?: if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType())
            client.newCall(builder.method(method, payload).build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val json = runCatching { Json.parseToJsonElement(text) }.getOrNull()
                if (!response.isSuccessful) {
                    val o = json as? JsonObject
                    val message = listOf("msg", "error_description", "message")
                        .firstNotNullOfOrNull { (o?.get(it) as? JsonPrimitive)?.content }
                    throw AuthException(response.code, message ?: "Server error ${response.code}")
                }
                json ?: JsonObject(emptyMap())
            }
        }

    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private fun keep(json: JsonElement): Session? {
        val o = json as? JsonObject ?: return null
        val access = (o["access_token"] as? JsonPrimitive)?.content ?: return null
        val refresh = (o["refresh_token"] as? JsonPrimitive)?.content ?: return null
        val email = ((o["user"] as? JsonObject)?.get("email") as? JsonPrimitive)?.content.orEmpty()
        return Session(access, refresh, email).also(store::save)
    }

    /** Null means the server wants the email address confirmed before signing in. */
    suspend fun signUp(email: String, password: String, policyVersion: String): Session? {
        val body = JsonObject(
            mapOf(
                "email" to JsonPrimitive(email),
                "password" to JsonPrimitive(password),
                "data" to obj("policy_version" to policyVersion),
            ),
        )
        return keep(call("POST", "/auth/v1/signup", body))
    }

    suspend fun signIn(email: String, password: String): Session =
        keep(call("POST", "/auth/v1/token?grant_type=password", obj("email" to email, "password" to password)))
            ?: throw AuthException(0, "The server did not return a session.")

    suspend fun requestReset(email: String) {
        call("POST", "/auth/v1/recover", obj("email" to email))
    }

    suspend fun finishReset(email: String, code: String, newPassword: String) {
        val session = keep(
            call("POST", "/auth/v1/verify", obj("type" to "recovery", "email" to email, "token" to code)),
        ) ?: throw AuthException(0, "That code was not accepted.")
        call("PUT", "/auth/v1/user", obj("password" to newPassword), session.access)
    }

    /** Runs [block] with a valid token, refreshing an expired one once. */
    private suspend fun <T> authorised(block: suspend (String) -> T): T {
        val session = store.load() ?: throw AuthException(401, "Please sign in again.")
        return try {
            block(session.access)
        } catch (e: AuthException) {
            if (e.status != 401 && e.status != 403) throw e
            val fresh = try {
                keep(call("POST", "/auth/v1/token?grant_type=refresh_token", obj("refresh_token" to session.refresh)))
            } catch (refresh: AuthException) {
                store.clear()
                throw AuthException(401, "Your session expired. Please sign in again.")
            }
            block(fresh?.access ?: throw AuthException(401, "Please sign in again."))
        }
    }

    /** A database function, run as the signed-in user. */
    suspend fun rpc(name: String, args: Map<String, JsonElement> = emptyMap()): JsonElement =
        authorised { call("POST", "/rest/v1/rpc/$name", JsonObject(args), it) }

    suspend fun rows(table: String): JsonElement =
        authorised { call("GET", "/rest/v1/$table?select=*", token = it) }

    /** Sent without any user token, so the server cannot link it to an account. */
    suspend fun countAnonymously(event: String, appVersion: String) {
        call("POST", "/rest/v1/rpc/count_event", obj("event" to event, "app_version" to appVersion))
    }

    suspend fun publicConfig(): String = call("GET", "/rest/v1/app_config?select=*").toString()

    suspend fun export(): String = JsonObject(
        mapOf(
            "account" to authorised { call("GET", "/auth/v1/user", token = it) },
            "consents" to rows("consents"),
            "choices" to rows("consent_choices"),
            "profile" to rows("profiles"),
            "messages" to rpc("my_messages"),
            "blocked" to rpc("my_blocks"),
        ),
    ).toString()

    /** Re-checks the password, then removes the account and its consent records on the server. */
    suspend fun deleteAccount(password: String) {
        val email = store.load()?.email ?: throw AuthException(401, "Please sign in again.")
        signIn(email, password)
        authorised { call("POST", "/rest/v1/rpc/delete_my_account", token = it) }
        store.clear()
    }

    suspend fun signOut() {
        runCatching { authorised { call("POST", "/auth/v1/logout", token = it) } }
        store.clear()
    }
}
