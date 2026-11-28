package io.github.saltmango.navbeam.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.saltmango.navbeam.NavBeamApplication
import io.github.saltmango.navbeam.core.GeoPoint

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
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
        DashViewModel(app)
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
