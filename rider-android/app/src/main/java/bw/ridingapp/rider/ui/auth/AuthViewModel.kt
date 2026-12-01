package bw.ridingapp.rider.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import bw.ridingapp.rider.AppContainer
import bw.ridingapp.rider.data.ApiError
import bw.ridingapp.rider.data.OtpRequest
import bw.ridingapp.rider.data.OtpVerify
import bw.ridingapp.rider.data.UpdateProfile
import bw.ridingapp.rider.data.apiCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthStep { PHONE, CODE, NAME, DONE }

data class AuthState(
    val step: AuthStep = AuthStep.PHONE,
    val phone: String = "",
    val normalizedPhone: String = "",
    val code: String = "",
    val name: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val resendInSeconds: Int = 0,
)

class AuthViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(AuthState())
    val state: StateFlow<AuthState> = _state

    val serverUrl get() = c.session.serverUrl
    fun setServerUrl(url: String) { c.session.serverUrl = url }

    fun onPhone(v: String) = _state.update { it.copy(phone = v.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' }.take(20), error = null) }
    fun onCode(v: String) {
        _state.update { it.copy(code = v.filter(Char::isDigit).take(6), error = null) }
        if (_state.value.code.length == 6) verify()
    }
    fun onName(v: String) = _state.update { it.copy(name = v.take(80), error = null) }
    fun back() = _state.update { it.copy(step = AuthStep.PHONE, code = "", error = null) }

    fun sendCode() = run {
        val r = apiCall { c.client.api.requestOtp(OtpRequest(_state.value.phone.trim())) }
        _state.update { it.copy(step = AuthStep.CODE, normalizedPhone = r.phone, code = "", resendInSeconds = 30) }
        startResendTimer()
    }

    private fun startResendTimer() = viewModelScope.launch {
        while (_state.value.resendInSeconds > 0) {
            kotlinx.coroutines.delay(1_000)
            _state.update { it.copy(resendInSeconds = it.resendInSeconds - 1) }
        }
    }

    fun verify() = run {
        val s = _state.value
        val r = apiCall { c.client.api.verifyOtp(OtpVerify(s.normalizedPhone, s.code)) }
        c.session.accessToken = r.accessToken
        c.session.refreshToken = r.refreshToken
        c.session.userPhone = r.user.phone
        c.session.userName = r.user.name
        c.client.resetSignedOut()
        _state.update { it.copy(step = if (r.user.name.isNullOrBlank()) AuthStep.NAME else AuthStep.DONE) }
    }

    fun saveName() = run {
        val name = _state.value.name.trim()
        if (name.isEmpty()) throw ApiError("NAME", "Please enter your name")
        val u = apiCall { c.client.api.updateProfile(UpdateProfile(name)) }
        c.session.userName = u.name
        _state.update { it.copy(step = AuthStep.DONE) }
    }

    private fun run(block: suspend () -> Unit) {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                block()
            } catch (e: ApiError) {
                _state.update { it.copy(error = e.message, code = if (it.step == AuthStep.CODE) "" else it.code) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}
