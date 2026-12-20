package io.github.saltmango.navbeam.viewmodel

import android.content.Context
import android.view.Surface
import androidx.lifecycle.ViewModel
import io.github.saltmango.navbeam.aa.AaController
import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AaFitParams
import io.github.saltmango.navbeam.aa.AaInfoRingConfig
import io.github.saltmango.navbeam.aa.AaUiState
import io.github.saltmango.navbeam.aa.PhoneTouch
import io.github.saltmango.navbeam.core.SettingsStore
import kotlinx.coroutines.flow.StateFlow

/**
 * ViewModel backing the Android Auto tab. Delegates protocol/session lifecycle to [AaController]
 * and persists preferences via [SettingsStore].
 */
class AndroidAutoViewModel(
    private val appContext: Context,
    private val controller: AaController,
) : ViewModel() {

    val uiState: StateFlow<AaUiState> = controller.state

    fun refresh() = controller.refreshStatus()

    fun start() = controller.start()

    fun stop() = controller.stop()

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
}
