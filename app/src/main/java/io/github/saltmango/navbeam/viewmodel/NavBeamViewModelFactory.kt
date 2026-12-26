package io.github.saltmango.navbeam.viewmodel

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.saltmango.navbeam.NavBeamApplication
import io.github.saltmango.navbeam.core.GeoPoint
import io.github.saltmango.navbeam.core.NavigationLocation

/**
 * Shared ViewModel factory resolving manual dependencies from [NavBeamApplication.container].
 * Keeps all ViewModels directly unit-testable with plain constructor arguments and zero Hilt.
 */
val NavBeamViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        AppViewModel(
            preferences = container.appPreferencesPort,
            importPort = container.appProfileImportPort,
            crashPort = container.appCrashReportPort,
            systemPort = container.appSystemPort,
            activeProfile = container.profileStorePort.activeProfile,
            dispatchers = container.appDispatchers,
            updatePort = container.appUpdatePort,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        lateinit var vm: DashViewModel
        vm = DashViewModel(
            connectionCoordinator = container.dashConnectionCoordinator,
            navigationCoordinator = container.dashNavigationCoordinator,
            framePipeline = container.dashFramePipeline,
            hardwareInputBridge = container.dashHardwareInputBridge,
            settingsPort = container.dashSettingsPort,
            attachSessionBridge = { bridge, onZoomIn, onZoomOut, onButtonLabel ->
                bridge.attachButtonHandler(
                    session = container.dashSession,
                    onZoomIn = onZoomIn,
                    onZoomOut = onZoomOut,
                    onButtonLabel = onButtonLabel,
                )
            },
            bindCoordinatorEvents = {
                container.onFollowModeChanged = { follow -> vm.onFollowModeUpdated(follow) }
                container.onZoomChanged = { zoom -> vm.onZoomUpdated(zoom) }
                container.onHeadingUpChanged = { headingUp -> vm.onHeadingUpUpdated(headingUp) }
                container.onPanChanged = { panX, panY -> vm.onPanUpdated(panX, panY) }
                container.bindDashCoordinators()
            },
            currentLocationProvider = {
                container.locationTracker.location.value?.let { loc ->
                    NavigationLocation(
                        latitude = loc.latitude,
                        longitude = loc.longitude,
                        speedMps = loc.speed,
                        bearing = loc.bearing,
                        accuracy = loc.accuracy,
                        timeMs = loc.time,
                        elapsedRealtimeNanos = loc.elapsedRealtimeNanos,
                    )
                }
            },
            dispatchers = container.appDispatchers,
            onClearUiCallbacks = {
                container.onFollowModeChanged = null
                container.onZoomChanged = null
                container.onHeadingUpChanged = null
                container.onPanChanged = null
            },
            aaUiState = container.aaController.state,
            onStopAa = {
                container.aaController.stop()
                container.dashConnectionCoordinator.clearModeConflictError()
            },
        )
        vm
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        SavedMapsViewModel(
            repo = container.journeyMapRepository,
            unitsProvider = { container.menuSettingsPort.getUnits() },
            dispatchers = container.appDispatchers,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        RouteViewModel(
            repo = container.navigationRepository,
            activeMapSystem = container.mapSystems.activeSystem,
            lastKnownOriginProvider = {
                container.locationTracker.lastKnown()?.let { GeoPoint(it.latitude, it.longitude) }
            },
            dispatchers = container.appDispatchers,
            timeSource = container.timeSource,
            offlineZoneStore = container.offlineZoneStore,
            activeApiKeyProvider = { mode -> container.menuSettingsPort.getApiKey(mode) },
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        AndroidAutoViewModel(
            appContext = app.applicationContext,
            controller = container.aaController,
            dashConnectionState = container.dashConnectionCoordinator.state,
            onStopMapStream = {
                container.dashConnectionCoordinator.stopProjection()
                container.aaController.clearModeConflictError()
            },
            dispatchers = container.appDispatchers,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        RidesViewModel(
            repo = container.rideRepository,
            dispatchers = container.appDispatchers,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        ProfileSetupViewModel(
            store = container.profileStorePort,
            importActions = container.profileImportActionsPort,
            markProfileConfigured = {
                container.appPreferencesPort.setOnboarded(true)
                container.appPreferencesPort.setProfileSkipped(false)
            },
            dispatchers = container.appDispatchers,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        MenuViewModel(
            settings = container.menuSettingsPort,
            diagnostics = container.menuDiagnosticsPort,
            activeProfile = container.profileStorePort.activeProfile,
            dispatchers = container.appDispatchers,
            downloadedZonesFlow = container.offlineZoneStore.downloadedZones,
            updatePort = container.appUpdatePort,
        )
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        OfflineZonesViewModel(
            zoneStore = container.offlineZoneStore,
            dispatchers = container.appDispatchers,
        )
    }
}
