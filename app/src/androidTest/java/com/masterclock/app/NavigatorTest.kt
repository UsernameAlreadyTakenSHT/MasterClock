package com.masterclock.app

import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.masterclock.app.ui.navigation.NavigationState
import com.masterclock.app.ui.navigation.Navigator
import com.masterclock.app.ui.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The navigator's own rules, on a stack built by hand. No screen is drawn: what is pinned here is a
 * race between Back and a result from another thread, which no finger on an emulator lands twice.
 */
@RunWith(AndroidJUnit4::class)
class NavigatorTest {

    private fun navigatorOn(vararg screens: NavKey): Pair<Navigator, NavBackStack<NavKey>> {
        val stack = NavBackStack<NavKey>(Route.Timer, *screens)
        val state = NavigationState(Route.Timer, mutableStateOf(Route.Timer), mapOf(Route.Timer to stack))
        return Navigator(state) to stack
    }

    @Test
    fun aScreenClosesItselfOnceAndNotTheOneBehindIt() {
        val (navigator, stack) = navigatorOn(Route.Settings("MORE"), Route.QRReceive)

        assertTrue(navigator.close<Route.QRReceive>())
        assertEquals(listOf(Route.Timer, Route.Settings("MORE")), stack.toList())

        // The scan arriving a frame after Back: the scanner is gone, and the settings stay.
        assertFalse(navigator.close<Route.QRReceive>())
        assertEquals(listOf(Route.Timer, Route.Settings("MORE")), stack.toList())
    }

    @Test
    fun theStartScreenIsNeverClosedForAnother() {
        val (navigator, stack) = navigatorOn()

        assertFalse(navigator.close<Route.QRReceive>())
        assertEquals(listOf<NavKey>(Route.Timer), stack.toList())
    }
}
