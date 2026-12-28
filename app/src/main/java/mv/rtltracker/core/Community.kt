package mv.rtltracker.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class ChatMessage(val id: Long, val other: String, val mine: Boolean, val body: String, val at: String)

object Community {
    private val handle = Regex("[a-z0-9_]{3,20}")

    fun cleanHandle(text: String) = text.trim().removePrefix("@").lowercase()
    fun validHandle(text: String) = handle.matches(text)

    /** Usage events the server accepts. Anything else is never sent. */
    val EVENTS = setOf("app_open", "map", "routes", "stops", "plan", "flights_on", "crash", "bus_error", "flight_error")

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

    private fun rows(json: JsonElement) = (json as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    fun messages(json: JsonElement): List<ChatMessage> = rows(json).mapNotNull {
        ChatMessage(
            id = it.text("id")?.toLongOrNull() ?: return@mapNotNull null,
            other = it.text("other") ?: return@mapNotNull null,
            mine = it.text("mine") == "true",
            body = it.text("body") ?: return@mapNotNull null,
            at = it.text("created_at").orEmpty(),
        )
    }

    /** Latest message per person, newest conversation first. */
    fun conversations(all: List<ChatMessage>): List<ChatMessage> =
        all.sortedByDescending { it.id }.distinctBy { it.other }

    fun handles(json: JsonElement): List<String> = rows(json).mapNotNull { it.text("handle") }

    /** Admin switches by key. A missing row means the source stays on. */
    fun switches(json: String): Map<String, Boolean> = runCatching {
        rows(Json.parseToJsonElement(json)).mapNotNull {
            (it.text("key") ?: return@mapNotNull null) to (it.text("enabled") != "false")
        }.toMap()
    }.getOrDefault(emptyMap())
}
