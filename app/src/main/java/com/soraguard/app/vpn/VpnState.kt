package com.soraguard.app.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ProtectionStatus {
    STOPPED,
    STARTING,
    RUNNING,
    PAUSED;

    val isActiveOrPaused: Boolean
        get() = this == RUNNING || this == PAUSED

    val isRunningOrStarting: Boolean
        get() = this == RUNNING || this == STARTING || this == PAUSED
}

data class VpnRuntimeState(
    val status: ProtectionStatus = ProtectionStatus.STOPPED,
    val proxyRunning: Boolean = false,
    val proxyPort: Int = 8080,
    val alwaysOnEnabled: Boolean = false,
    val startedAtMs: Long = 0L,
    val lastError: String? = null
)

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnRuntimeState())
    val state: StateFlow<VpnRuntimeState> = _state.asStateFlow()

    fun update(transform: (VpnRuntimeState) -> VpnRuntimeState) {
        _state.update(transform)
    }
}
