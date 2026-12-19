package io.github.saltmango.navbeam.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import io.github.saltmango.navbeam.aa.AaController
import io.github.saltmango.navbeam.aa.AaIconBarPosition
import io.github.saltmango.navbeam.aa.AaUiState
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

    fun setPreviewSurface(surface: android.view.Surface?, width: Int = 0, height: Int = 0) =
        controller.setPreviewSurface(surface, width, height)

    fun handlePhoneTouch(touch: io.github.saltmango.navbeam.aa.PhoneTouch) =
        controller.handlePhoneTouch(touch)

    fun setDensity(density: Int) {
        SettingsStore.setAaDensity(appContext, density)
        controller.refreshStatus()
        controller.restartIfActive()
    }

    fun setIconBarPosition(position: AaIconBarPosition) {
        SettingsStore.setAaIconBarPosition(appContext, position)
        val currentDensity = SettingsStore.getAaDensity(appContext)
        when (position) {
            AaIconBarPosition.BOTTOM -> if (currentDensity > 160) SettingsStore.setAaDensity(appContext, 160)
            AaIconBarPosition.RIGHT -> if (currentDensity < 180) SettingsStore.setAaDensity(appContext, 180)
        }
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

    fun setFitScale(percent: Int) {
        SettingsStore.setAaFitScale(appContext, percent)
        controller.refreshStatus()
    }

    fun setFitOffsetX(px: Int) {
        SettingsStore.setAaFitOffsetX(appContext, px)
        controller.refreshStatus()
    }

    fun setFitOffsetY(px: Int) {
        SettingsStore.setAaFitOffsetY(appContext, px)
        controller.refreshStatus()
    }

    fun resetFit() {
        SettingsStore.setAaMarginsMode(appContext, "NONE")
        SettingsStore.setAaFitScale(appContext, 100)
        SettingsStore.setAaFitOffsetX(appContext, 0)
        SettingsStore.setAaFitOffsetY(appContext, 0)
        controller.refreshStatus()
    }

    fun setHostAndPort(host: String, port: Int) {
        SettingsStore.setAaHost(appContext, host)
        SettingsStore.setAaPort(appContext, port)
        controller.refreshStatus()
    }
}
