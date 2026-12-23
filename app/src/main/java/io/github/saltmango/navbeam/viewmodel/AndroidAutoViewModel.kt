package io.github.saltmango.navbeam.viewmodel

import android.content.Context
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.aa.AaController
import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AaFitParams
import io.github.saltmango.navbeam.aa.AaInfoRingConfig
import io.github.saltmango.navbeam.aa.AaUiState
import io.github.saltmango.navbeam.aa.PhoneTouch
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.core.SettingsStore
import io.github.saltmango.navbeam.dash.coordinator.ConnectionCoordinatorState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel backing the Android Auto tab. Delegates protocol/session lifecycle to [AaController]
 * and persists preferences via [SettingsStore].
 */
class AndroidAutoViewModel(
    private val appContext: Context,
    private val controller: AaController,
    dashConnectionState: StateFlow<ConnectionCoordinatorState> = MutableStateFlow(ConnectionCoordinatorState()),
    private val onStopMapStream: () -> Unit = {},
    dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    val uiState: StateFlow<AaUiState> = controller.state

    val mapStreamActive: StateFlow<Boolean> = dashConnectionState
        .map { it.mapStreamActive }
        .stateIn(viewModelScope, SharingStarted.Eagerly, dashConnectionState.value.mapStreamActive)

    init {
        viewModelScope.launch(dispatchers.main) {
            mapStreamActive.collect { active ->
                if (!active) controller.clearModeConflictError()
            }
        }
    }

    fun refresh() = controller.refreshStatus()

    fun dialSoon() = controller.dialSoon()

    fun start() = controller.start()

    fun stop() = controller.stop()

    fun stopMapStream() {
        onStopMapStream()
        controller.clearModeConflictError()
    }

    fun setPreviewSurface(surface: Surface?, width: Int = 0, height: Int = 0) =
        controller.setPreviewSurface(surface, width, height)

    fun handlePhoneTouch(touch: PhoneTouch) =
        controller.handlePhoneTouch(touch)

    fun setDensity(density: Int) {
        SettingsStore.setAaDensity(appContext, AaFitDefaults.allowedDensity(density))
        controller.refreshStatus()
        controller.restartIfActive()
    }

    fun setMotorcycle(enabled: Boolean) {
        SettingsStore.setAaMotorcycle(appContext, enabled)
        controller.refreshStatus()
    }

    fun setNavChannel(enabled: Boolean) {
        SettingsStore.setAaNavChannel(appContext, enabled)
        controller.refreshStatus()
    }

    fun setMediaChannel(enabled: Boolean) {
        SettingsStore.setAaMediaChannel(appContext, enabled)
        controller.refreshStatus()
    }

    fun setPhoneChannel(enabled: Boolean) {
        SettingsStore.setAaPhoneChannel(appContext, enabled)
        controller.refreshStatus()
    }

    fun setDashMask(enabled: Boolean) {
        SettingsStore.setAaDashMask(appContext, enabled)
        controller.refreshStatus()
    }

    fun setTouchEnabled(enabled: Boolean) {
        SettingsStore.setAaTouchEnabled(appContext, enabled)
        controller.refreshStatus()
        controller.restartIfActive()
    }

    fun setMarginsMode(mode: String) {
        SettingsStore.setAaMarginsMode(appContext, mode)
        controller.refreshStatus()
    }

    fun setAudioForwarding(enabled: Boolean) {
        SettingsStore.setAaAudioForwarding(appContext, enabled)
        controller.refreshStatus()
    }

    fun setGeminiMic(enabled: Boolean) {
        SettingsStore.setAaGeminiMic(appContext, enabled)
        controller.refreshStatus()
    }

    fun setNavFit(params: AaFitParams) {
        SettingsStore.setAaNavFit(appContext, params)
        controller.refreshStatus()
    }

    fun setAppsFit(params: AaFitParams) {
        SettingsStore.setAaAppsFit(appContext, params)
        controller.refreshStatus()
    }

    fun resetNavFit() {
        SettingsStore.setAaNavFit(appContext, AaFitDefaults.DEFAULT_NAV_FIT)
        controller.refreshStatus()
    }

    fun resetAppsFit() {
        SettingsStore.setAaAppsFit(appContext, AaFitDefaults.DEFAULT_APPS_FIT)
        controller.refreshStatus()
    }

    fun setInfoRingConfig(config: AaInfoRingConfig) {
        SettingsStore.setAaInfoRingConfig(appContext, config)
        controller.refreshStatus()
    }

    fun setHostAndPort(host: String, port: Int) {
        SettingsStore.setAaHost(appContext, host)
        SettingsStore.setAaPort(appContext, port)
        controller.refreshStatus()
    }

    fun setDevSignalTuning(tuning: io.github.saltmango.navbeam.aa.AaDevSignalTuning) =
        controller.setDevSignalTuning(tuning)

    fun sendDevSignalsNow() = controller.sendDevSignalsNow()

    fun sendDevNavFocus(projected: Boolean) = controller.sendDevNavFocus(projected)

    fun sendDevKey(keyCode: Int) = controller.sendKey(keyCode)

    fun triggerDevFocusCycle() = controller.triggerDevFocusCycle()
}
