package com.yorkyang2333.claudwecho.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yorkyang2333.claudwecho.data.LoginRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LoginState {
    IDLE,
    LOADING_QR,
    QR_READY,
    PHONE_INPUT,
    LOGGING_IN,
    LOGGED_IN,
    ERROR
}

class LoginViewModel(private val repository: LoginRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginState.IDLE)
    val uiState: StateFlow<LoginState> = _uiState.asStateFlow()

    private val _qrCodeBase64 = MutableStateFlow<String?>(null)
    val qrCodeBase64: StateFlow<String?> = _qrCodeBase64.asStateFlow()
    
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var qrLoginJob: Job? = null

    fun loadQrCode() {
        if (_uiState.value == LoginState.LOGGED_IN || qrLoginJob?.isActive == true) return
        _errorMessage.value = null
        qrLoginJob = viewModelScope.launch {
            do {
                _uiState.value = LoginState.LOADING_QR
                val qrCode = repository.getQrCodeData()
                if (qrCode == null) {
                    showQrError("无法加载二维码，请重试")
                    return@launch
                }
                val (key, image) = qrCode
                _qrCodeBase64.value = image
                _uiState.value = LoginState.QR_READY
            } while (pollQrAndShouldRefresh(key))
        }
    }

    private suspend fun pollQrAndShouldRefresh(key: String): Boolean {
        var hadPollingFailure = false
        var consecutiveFailures = 0
        var status: Int?
        do {
            status = repository.checkQrStatus(key)
            when (status) {
                800, 803 -> break
                801, 802 -> consecutiveFailures = 0
                else -> {
                    hadPollingFailure = true
                    consecutiveFailures++
                    if (consecutiveFailures == 3) break
                }
            }
            delay(2_000)
        } while (true)

        var hasSession = repository.hasAuthenticatedSession()
        if (hasSession == null) {
            delay(2_000)
            hasSession = repository.hasAuthenticatedSession()
        }
        when {
            hasSession == true -> _uiState.value = LoginState.LOGGED_IN
            status == 800 && hasSession == false && !hadPollingFailure -> return true
            status == 803 -> showQrError("扫码已确认，但无法验证登录会话，请重试")
            else -> showQrError("无法确认扫码结果，请重试")
        }
        return false
    }

    private fun showQrError(message: String) {
        _errorMessage.value = message
        _uiState.value = LoginState.ERROR
    }

    fun loginWithPhone(phone: String, pass: String) {
        _uiState.value = LoginState.LOGGING_IN
        viewModelScope.launch {
            val result = repository.loginWithPhone(phone.trim(), pass.trim())
            if (result.first) {
                _uiState.value = LoginState.LOGGED_IN
            } else {
                _errorMessage.value = result.second ?: "登录失败，请检查账号密码"
                _uiState.value = LoginState.ERROR
            }
        }
    }

    fun sendCaptcha(phone: String, onSent: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = repository.sendCaptcha(phone.trim())
            onSent(success)
        }
    }

    fun loginWithCaptcha(phone: String, captcha: String) {
        _uiState.value = LoginState.LOGGING_IN
        viewModelScope.launch {
            val result = repository.loginWithCaptcha(phone.trim(), captcha.trim())
            if (result.first) {
                _uiState.value = LoginState.LOGGED_IN
            } else {
                _errorMessage.value = result.second ?: "登录失败，请检查验证码"
                _uiState.value = LoginState.ERROR
            }
        }
    }
    
    fun setPhoneInputState() {
        qrLoginJob?.cancel()
        _uiState.value = LoginState.PHONE_INPUT
    }

    fun resetState() {
        _uiState.value = LoginState.IDLE
        _qrCodeBase64.value = null
        _errorMessage.value = null
        qrLoginJob?.cancel()
    }
}
