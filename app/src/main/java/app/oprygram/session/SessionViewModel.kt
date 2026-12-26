package app.oprygram.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.oprygram.net.ApiClient
import app.oprygram.net.ApiException
import app.oprygram.net.AuthResponse
import app.oprygram.net.RecoverByKeyRequest
import app.oprygram.net.RecoverTelegramConfirmRequest
import app.oprygram.net.RegionDto
import app.oprygram.net.UserDto
import app.oprygram.net.VerifyCodeRequest
import app.oprygram.net.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SessionState {
    data object Loading : SessionState
    data object LoggedOut : SessionState
    data class LoggedIn(val user: UserDto) : SessionState
    data class Failed(val message: String) : SessionState
}

class SessionViewModel : ViewModel() {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    var regions by mutableStateOf<List<RegionDto>>(emptyList())
        private set

    var welcomeBanner by mutableStateOf<String?>(null)
        private set

    var pendingRecoveryKey by mutableStateOf<String?>(null)
        private set

    var unreadNotifications by mutableIntStateOf(0)
        private set

    // Расширенные настройки в стиле exteraGram + Material You
    var dynamicColorEnabled by mutableStateOf(Session.getBool("dynamic_color", false))
        private set
    var pushAlertsEnabled by mutableStateOf(Session.getBool("push_alerts", true))
        private set
    var compactChatMode by mutableStateOf(Session.getBool("compact_chat", false))
        private set
    var hideVirtualNumbers by mutableStateOf(Session.getBool("hide_numbers", false))
        private set
    var showSecondsInTime by mutableStateOf(Session.getBool("show_seconds", false))
        private set
    var sendOnEnter by mutableStateOf(Session.getBool("send_on_enter", true))
        private set
    var pluginsEnabled by mutableStateOf(Session.getBool("plugins_enabled", true))
        private set

    init { restore() }

    fun setDynamicColor(v: Boolean) { dynamicColorEnabled = v; Session.setBool("dynamic_color", v) }
    fun setPushAlerts(v: Boolean) { pushAlertsEnabled = v; Session.setBool("push_alerts", v) }
    fun setCompactChat(v: Boolean) { compactChatMode = v; Session.setBool("compact_chat", v) }
    fun setHideNumbers(v: Boolean) { hideVirtualNumbers = v; Session.setBool("hide_numbers", v) }
    fun setShowSeconds(v: Boolean) { showSecondsInTime = v; Session.setBool("show_seconds", v) }
    fun setSendOnEnterMode(v: Boolean) { sendOnEnter = v; Session.setBool("send_on_enter", v) }
    fun setPluginsEngine(v: Boolean) { pluginsEnabled = v; Session.setBool("plugins_enabled", v) }

    fun restore() {
        _state.value = SessionState.Loading
        viewModelScope.launch {
            if (ApiClient.token == null) {
                _state.value = SessionState.LoggedOut
                return@launch
            }
            ApiClient.me().fold(
                onSuccess = {
                    _state.value = SessionState.LoggedIn(it)
                    ApiClient.connectWs(viewModelScope)
                    refreshNotificationsCount()
                },
                onFailure = { e ->
                    if (e is ApiException && (e.status == 401 || e.status == 403)) {
                        Session.clear()
                        ApiClient.disconnectWs()
                        _state.value = SessionState.LoggedOut
                    } else {
                        _state.value = SessionState.Failed(e.userMessage())
                    }
                },
            )
        }
    }

    suspend fun loadRegions() {
        ApiClient.regions().onSuccess { regions = it }
    }

    private fun onAuthSuccess(res: AuthResponse) {
        Session.save(res.token)
        _state.value = SessionState.LoggedIn(res.user)
        if (res.welcomeBonusAwarded) {
            welcomeBanner = res.welcomeMessage ?: "Добро пожаловать в DamonGram! Вам начислено 1000 STARS"
        }
        if (!res.recoveryKey.isNullOrBlank()) {
            pendingRecoveryKey = res.recoveryKey
        }
        ApiClient.connectWs(viewModelScope)
        viewModelScope.launch { refreshNotificationsCount() }
    }

    suspend fun login(login: String, password: String): String? =
        ApiClient.login(login.trim(), password).fold(
            onSuccess = { onAuthSuccess(it); null },
            onFailure = { it.userMessage() },
        )

    suspend fun register(username: String, password: String, region: String?): String? =
        ApiClient.register(username.trim(), password, region).fold(
            onSuccess = { onAuthSuccess(it); null },
            onFailure = { it.userMessage() },
        )

    suspend fun verifyAuthCode(req: VerifyCodeRequest): String? =
        ApiClient.verifyAuthCode(req).fold(
            onSuccess = { onAuthSuccess(it); null },
            onFailure = { it.userMessage() },
        )

    suspend fun recoverByKey(login: String, recoveryKey: String, newPassword: String): String? =
        ApiClient.recoverByKey(RecoverByKeyRequest(login.trim(), recoveryKey.trim(), newPassword)).fold(
            onSuccess = { onAuthSuccess(it); null },
            onFailure = { it.userMessage() },
        )

    suspend fun recoverByTelegramConfirm(login: String, code: String, newPassword: String): String? =
        ApiClient.recoverTelegramConfirm(RecoverTelegramConfirmRequest(login.trim(), code.trim(), newPassword)).fold(
            onSuccess = { onAuthSuccess(it); null },
            onFailure = { it.userMessage() },
        )

    fun showRecoveryKeyDialog(key: String) {
        pendingRecoveryKey = key
    }

    fun dismissRecoveryKey() {
        pendingRecoveryKey = null
    }

    fun dismissWelcomeBanner() {
        welcomeBanner = null
    }

    suspend fun refreshUser() {
        ApiClient.me().onSuccess { _state.value = SessionState.LoggedIn(it) }
        refreshNotificationsCount()
    }

    suspend fun refreshNotificationsCount() {
        ApiClient.notifications().onSuccess { list ->
            unreadNotifications = list.count { !it.isRead }
        }
    }

    fun logout() {
        viewModelScope.launch { ApiClient.logoutSession() }
        Session.clear()
        ApiClient.disconnectWs()
        welcomeBanner = null
        pendingRecoveryKey = null
        unreadNotifications = 0
        _state.value = SessionState.LoggedOut
    }

    fun logoutAll() {
        viewModelScope.launch {
            ApiClient.logoutAllSessions()
            Session.clear()
            ApiClient.disconnectWs()
            welcomeBanner = null
            pendingRecoveryKey = null
            unreadNotifications = 0
            _state.value = SessionState.LoggedOut
        }
    }
}
