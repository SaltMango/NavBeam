package io.github.saltmango.navbeam.ui.screens

import io.github.saltmango.navbeam.aa.AaConnectionState
import io.github.saltmango.navbeam.aa.AaSessionConfig
import io.github.saltmango.navbeam.aa.AaUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAaActivityModelTest {

    @Test
    fun inactiveStatesReturnNull() {
        assertNull(buildHomeAaActivityModel(AaUiState(connectionState = AaConnectionState.IDLE)))
        assertNull(
            buildHomeAaActivityModel(
                AaUiState(connectionState = AaConnectionState.ERROR, errorMessage = "Stopped"),
            ),
        )
    }

    @Test
    fun waitingAndConnectingStatesShowProgressAndRouteToAutoTab() {
        val waiting = buildHomeAaActivityModel(
            AaUiState(
                connectionState = AaConnectionState.WAITING_FOR_SERVER,
                statusDetail = "Waiting for head unit server",
                config = AaSessionConfig(host = "127.0.0.1", port = 5277),
            ),
        )
        assertNotNull(waiting)
        assertEquals("WAITING", waiting!!.badgeLabel)
        assertEquals("127.0.0.1:5277", waiting.endpoint)
        assertFalse(waiting.isLiveOrConnected)
        assertTrue(waiting.showIndeterminateProgress)
        assertEquals("Open Auto", waiting.actionLabel)
        assertEquals("android_auto", waiting.targetRoute)

        val connecting = buildHomeAaActivityModel(
            AaUiState(
                connectionState = AaConnectionState.CONNECTING,
                statusDetail = "TLS handshake",
            ),
        )
        assertNotNull(connecting)
        assertEquals("CONNECTING", connecting!!.badgeLabel)
        assertTrue(connecting.showIndeterminateProgress)
        assertEquals("android_auto", connecting.targetRoute)
    }

    @Test
    fun connectedAndProjectingStatesShowLiveCardAndRouteToPreview() {
        val connected = buildHomeAaActivityModel(
            AaUiState(
                connectionState = AaConnectionState.CONNECTED,
                statusDetail = "Connected · video paused (preview closed)",
            ),
        )
        assertNotNull(connected)
        assertEquals("CONNECTED", connected!!.badgeLabel)
        assertTrue(connected.isLiveOrConnected)
        assertFalse(connected.showIndeterminateProgress)
        assertEquals("Open Preview", connected.actionLabel)
        assertEquals("android_auto_preview", connected.targetRoute)

        val projecting = buildHomeAaActivityModel(
            AaUiState(
                connectionState = AaConnectionState.PROJECTING,
                statusDetail = "Projecting",
            ),
        )
        assertNotNull(projecting)
        assertEquals("LIVE", projecting!!.badgeLabel)
        assertTrue(projecting.isLiveOrConnected)
        assertFalse(projecting.showIndeterminateProgress)
        assertEquals("Open Live Screen", projecting.actionLabel)
        assertEquals("android_auto_preview", projecting.targetRoute)
    }
}
