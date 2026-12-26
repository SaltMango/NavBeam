package io.github.saltmango.navbeam.ui.screens

import io.github.saltmango.navbeam.core.MapProviderMode
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import io.github.saltmango.navbeam.ui.components.nextTravelMode
import io.github.saltmango.navbeam.viewmodel.ConnStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteConnectFlowTest {

    @Test
    fun routeStartButtonLabel_reflectsConnectionAndRoutingStates() {
        assertEquals(
            "Starting...",
            routeStartButtonLabel(
                sending = true,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.OFFLINE,
            ),
        )
        assertEquals(
            "Zone Required",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = true,
                routing = false,
                connStage = ConnStage.CONNECTED,
            ),
        )
        assertEquals(
            "Routing...",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = true,
                connStage = ConnStage.OFFLINE,
            ),
        )
        assertEquals(
            "Connect & Start",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.OFFLINE,
            ),
        )
        assertEquals(
            "Connect & Start",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.ERROR,
            ),
        )
        assertEquals(
            "Start Navigation",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.CONNECTED,
            ),
        )
        assertEquals(
            "Start Navigation",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.STREAMING,
            ),
        )
        assertEquals(
            "Stop AA First",
            routeStartButtonLabel(
                sending = false,
                isZoneBlocked = false,
                routing = false,
                connStage = ConnStage.CONNECTED,
                aaActive = true,
            ),
        )
    }

    @Test
    fun buildConnectSteps_tracksStagesAndFailures() {
        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.ERROR),
                ConnectStepState("Authenticate Link", ConnectStepStatus.PENDING),
                ConnectStepState("Cast Navigation", ConnectStepStatus.PENDING),
            ),
            buildConnectSteps(ConnStage.OFFLINE, needsWifiOn = true),
        )

        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.ACTIVE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.PENDING),
                ConnectStepState("Cast Navigation", ConnectStepStatus.PENDING),
            ),
            buildConnectSteps(ConnStage.WIFI, needsWifiOn = false),
        )

        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.ACTIVE),
                ConnectStepState("Cast Navigation", ConnectStepStatus.PENDING),
            ),
            buildConnectSteps(ConnStage.AUTH, needsWifiOn = false),
        )

        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.DONE),
                ConnectStepState("Cast Navigation", ConnectStepStatus.ACTIVE),
            ),
            buildConnectSteps(ConnStage.CONNECTED, needsWifiOn = false),
        )

        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.ERROR),
                ConnectStepState("Cast Navigation", ConnectStepStatus.PENDING),
            ),
            buildConnectSteps(ConnStage.ERROR, needsWifiOn = false, reachedAuth = true),
        )
    }

    @Test
    fun buildConnectSteps_freeMap_usesFreeMapCastStepLabels() {
        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.DONE),
                ConnectStepState("Cast Free Map", ConnectStepStatus.ACTIVE),
            ),
            buildConnectSteps(ConnStage.CONNECTED, needsWifiOn = false, freeMap = true),
        )
        assertEquals(
            listOf(
                ConnectStepState("Join Display Wi-Fi", ConnectStepStatus.DONE),
                ConnectStepState("Authenticate Link", ConnectStepStatus.DONE),
                ConnectStepState("Cast & Track Journey", ConnectStepStatus.ACTIVE),
            ),
            buildConnectSteps(ConnStage.CONNECTED, needsWifiOn = false, freeMap = true, trackJourney = true),
        )
    }

    @Test
    fun freeMapCastButtonLabel_reflectsStreamingAndTrackerState() {
        assertEquals("Cast Map", freeMapCastButtonLabel(active = false, trackerEnabled = false))
        assertEquals("Cast & Track", freeMapCastButtonLabel(active = false, trackerEnabled = true))
        assertEquals("Casting Map", freeMapCastButtonLabel(active = true, trackerEnabled = false))
        assertEquals("Tracking Ride", freeMapCastButtonLabel(active = true, trackerEnabled = true))
    }

    @Test
    fun isFreeMapCastStreaming_trueOnlyWhenStreamingWithoutDestinationOrRoute() {
        assertTrue(isFreeMapCastStreaming(ConnStage.STREAMING, destinationName = null, hasRoute = false))
        assertFalse(isFreeMapCastStreaming(ConnStage.CONNECTED, destinationName = null, hasRoute = false))
        assertFalse(isFreeMapCastStreaming(ConnStage.STREAMING, destinationName = "Office", hasRoute = false))
        assertFalse(isFreeMapCastStreaming(ConnStage.STREAMING, destinationName = null, hasRoute = true))
    }

    @Test
    fun shouldShowFloatingTravelModeToggle_returnsTrueForOsmAndConfiguredGoogleKeys() {
        assertTrue(shouldShowFloatingTravelModeToggle(MapProviderMode.ROUTES, "routes-key"))
        assertTrue(shouldShowFloatingTravelModeToggle(MapProviderMode.DIRECTIONS, "directions-key"))
        assertTrue(shouldShowFloatingTravelModeToggle(MapProviderMode.OSM, ""))
        assertFalse(shouldShowFloatingTravelModeToggle(MapProviderMode.ROUTES, "   "))
        assertFalse(shouldShowFloatingTravelModeToggle(MapProviderMode.DIRECTIONS, ""))
    }

    @Test
    fun shouldExpandRouteSheet_minimizesWhenQuickSettingsOpenOrSearchingStop() {
        assertTrue(shouldExpandRouteSheet(hasDestination = true, showQuickSettings = false, isSearchingStop = false))
        assertFalse(shouldExpandRouteSheet(hasDestination = true, showQuickSettings = true, isSearchingStop = false))
        assertFalse(shouldExpandRouteSheet(hasDestination = true, showQuickSettings = false, isSearchingStop = true))
        assertFalse(shouldExpandRouteSheet(hasDestination = false, showQuickSettings = false, isSearchingStop = false))
        assertFalse(shouldExpandRouteSheet(hasDestination = false, showQuickSettings = true, isSearchingStop = false))
    }

    @Test
    fun nextTravelMode_togglesBetweenTwoWheelerAndCar() {
        assertEquals(RouteTravelMode.CAR, nextTravelMode(RouteTravelMode.TWO_WHEELER))
        assertEquals(RouteTravelMode.TWO_WHEELER, nextTravelMode(RouteTravelMode.CAR))
    }

    @Test
    fun shouldShowFreeMapCastButton_hiddenWhenDestinationSelectedOrNoClearance() {
        assertTrue(shouldShowFreeMapCastButton(hasDestination = false, hasClearance = true))
        assertFalse(shouldShowFreeMapCastButton(hasDestination = false, hasClearance = false))
        assertFalse(shouldShowFreeMapCastButton(hasDestination = true, hasClearance = true))
    }
}
