package io.github.saltmango.navbeam.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigationTest {

    @Test
    fun `bottom nav stays visible on every bottom tab including AndroidAuto`() {
        bottomTabRoutes().forEach { route ->
            assertTrue("Expected bottom nav on tab route '$route'", shouldShowBottomNav(route))
        }
        assertTrue(shouldShowBottomNav(Screen.AndroidAuto.route))
        assertTrue(shouldShowBottomNav(Screen.Dash.route))
        assertTrue(shouldShowBottomNav(Screen.Rides.route))
        assertTrue(shouldShowBottomNav(Screen.SavedMaps.route))
    }

    @Test
    fun `bottom nav stays hidden on full-screen and onboarding destinations`() {
        assertFalse(shouldShowBottomNav(Screen.Login.route))
        assertFalse(shouldShowBottomNav(Screen.ProfileSetup.route))
        assertFalse(shouldShowBottomNav(Screen.AndroidAutoPreview.route))
        assertFalse(shouldShowBottomNav(Screen.OfflineMaps.route))
        assertFalse(shouldShowBottomNav(null))
    }

    @Test
    fun `bottomTabRoutes matches tab order including AndroidAuto`() {
        assertEquals(
            listOf(
                Screen.Home.route,
                Screen.Route.route,
                Screen.AndroidAuto.route,
                Screen.Menu.route,
            ),
            bottomTabRoutes(),
        )
    }
}
