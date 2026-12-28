package mv.rtltracker.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mv.rtltracker.data.AuthException
import mv.rtltracker.data.AuthRepository
import mv.rtltracker.data.SessionStore
import java.io.IOException

const val POLICY_VERSION = "2026-12-28.2"

data class AccountState(
    val configured: Boolean = false,
    val email: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val resetSent: Boolean = false,
    val export: String? = null,
)

class AccountViewModel(app: Application) : AndroidViewModel(app) {
    private val auth = AuthRepository(SessionStore(app))
    private val prefs = app.getSharedPreferences("rider", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(AccountState(auth.configured, auth.session()?.email))
    val state = _state.asStateFlow()

    /** True once the rider has signed in or chosen to continue without an account. */
    val onboarded get() = prefs.getBoolean("onboarded", false)
    fun finishOnboarding() = prefs.edit().putBoolean("onboarded", true).apply()

    private fun task(block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthException) {
                _state.update { it.copy(message = e.message, email = auth.session()?.email) }
            } catch (e: IOException) {
                _state.update { it.copy(message = "Can't reach the account server. Check your connection.") }
            } catch (e: Exception) {
                _state.update { it.copy(message = "Something went wrong: ${e.javaClass.simpleName}") }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun signIn(email: String, password: String) = task {
        val session = auth.signIn(email.trim(), password)
        _state.update { it.copy(email = session.email) }
    }

    fun signUp(email: String, password: String) = task {
        val session = auth.signUp(email.trim(), password, POLICY_VERSION)
        _state.update {
            it.copy(
                email = session?.email,
                message = if (session == null) "Check your email to confirm the account, then sign in." else null,
            )
        }
    }

    fun requestReset(email: String) = task {
        auth.requestReset(email.trim())
        _state.update { it.copy(resetSent = true, message = "If that account exists, a code has been emailed.") }
    }

    fun finishReset(email: String, code: String, password: String) = task {
        auth.finishReset(email.trim(), code.trim(), password)
        _state.update { it.copy(email = auth.session()?.email, resetSent = false, message = "Password changed.") }
    }

    fun signOut() = task {
        auth.signOut()
        _state.update { it.copy(email = null, message = "Signed out.") }
    }

    fun export() = task {
        val json = auth.export()
        _state.update { it.copy(export = json) }
    }

    fun exportShared() = _state.update { it.copy(export = null) }

    fun deleteAccount(password: String) = task {
        auth.deleteAccount(password)
        _state.update { it.copy(email = null, message = "Your account was deleted.") }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
}
