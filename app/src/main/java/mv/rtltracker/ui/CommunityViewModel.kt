package mv.rtltracker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import mv.rtltracker.core.ChatMessage
import mv.rtltracker.core.Community
import mv.rtltracker.data.AuthException
import mv.rtltracker.data.AuthRepository
import mv.rtltracker.data.SessionStore
import java.io.IOException

data class CommunityState(
    val loaded: Boolean = false,
    val handle: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val blocked: List<String> = emptyList(),
    val busy: Boolean = false,
    val notice: String? = null,
    /** Increments after a message is delivered, so the input can be cleared. */
    val sent: Int = 0,
)

class CommunityViewModel(app: Application) : AndroidViewModel(app) {
    private val auth = AuthRepository(SessionStore(app))
    private val _state = MutableStateFlow(CommunityState())
    val state = _state.asStateFlow()
    private var owner: String? = null

    /** Refreshes while a messaging screen is visible. */
    suspend fun poll() {
        // Never show one account's messages to the next one signed in on this phone.
        val email = auth.session()?.email
        if (email != owner) { owner = email; _state.value = CommunityState() }
        while (true) {
            guard { load() }
            delay(15_000)
        }
    }

    private suspend fun load() {
        val handle = Community.handles(auth.rows("profiles")).firstOrNull()
        val messages = if (handle == null) emptyList() else Community.messages(auth.rpc("my_messages"))
        val blocked = if (handle == null) emptyList() else Community.handles(auth.rpc("my_blocks"))
        _state.update { it.copy(loaded = true, handle = handle, messages = messages, blocked = blocked) }
    }

    private suspend fun guard(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthException) {
            _state.update { it.copy(notice = e.message) }
        } catch (e: IOException) {
            _state.update { it.copy(notice = "Can't reach the server. Check your connection.") }
        } catch (e: Exception) {
            _state.update { it.copy(notice = "Something went wrong: ${e.javaClass.simpleName}") }
        }
    }

    private fun act(name: String, args: Map<String, JsonElement>, done: (CommunityState) -> CommunityState = { it }) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, notice = null) }
            guard {
                auth.rpc(name, args)
                _state.update(done)
                load()
            }
            _state.update { it.copy(busy = false) }
        }
    }

    private fun text(value: String) = JsonPrimitive(value)

    fun setHandle(handle: String) = act("set_handle", mapOf("new_handle" to text(handle)))

    fun send(to: String, body: String) =
        act("send_message", mapOf("to_handle" to text(to), "body" to text(body))) { it.copy(sent = it.sent + 1) }

    fun block(handle: String, on: Boolean) =
        act("set_block", mapOf("who_handle" to text(handle), "on_off" to JsonPrimitive(on))) {
            it.copy(notice = if (on) "$handle is blocked." else "$handle is unblocked.")
        }

    /** With [message] the reported text is copied for the moderator; otherwise the user is reported. */
    fun report(handle: String, message: Long?, reason: String) =
        act(
            "file_report",
            mapOf("who_handle" to text(handle), "message" to (message?.let { JsonPrimitive(it) } ?: JsonNull), "reason" to text(reason)),
        ) { it.copy(notice = "Report sent.") }

    /** Records an optional consent choice for signed-in riders. */
    fun recordChoice(purpose: String, granted: Boolean) {
        if (!auth.configured || auth.session() == null) return
        viewModelScope.launch {
            guard {
                auth.rpc(
                    "set_choice",
                    mapOf("purpose" to text(purpose), "granted" to JsonPrimitive(granted), "policy_version" to text(POLICY_VERSION)),
                )
            }
        }
    }
}
