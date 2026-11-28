package io.github.saltmango.navbeam.viewmodel

import android.app.Application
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
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
        AppViewModel(app)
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
            onShutdownVoice = { container.voiceManager.shutdown() },
        )
        vm
    }
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as NavBeamApplication
        val container = app.container
        RouteViewModel(
            repo = container.navigationRepository,
            placesSearchService = container.placesSearchService,
            routeRouter = container.routeRouter,
            lastKnownOriginProvider = {
                container.locationTracker.lastKnown()?.let { GeoPoint(it.latitude, it.longitude) }
            },
            dispatchers = container.appDispatchers,
            timeSource = container.timeSource,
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
}
