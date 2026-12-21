package com.masterclock.app.ui.navigation

import androidx.navigation3.runtime.NavKey

class Navigator(val state: NavigationState) {
    fun navigate(route: NavKey) {
        if (route in state.backStacks.keys) {
            state.topLevelRoute = route
        } else {
            val stack = state.backStacks[state.topLevelRoute] ?: return
            // Not onto itself: two taps landing before the screen changed opened it twice, and
            // Back had to be pressed twice to leave it.
            if (stack.lastOrNull() != route) stack.add(route)
        }
    }

    /** The screen on show, on top of the tab in use. */
    val top: NavKey? get() = state.backStacks[state.topLevelRoute]?.lastOrNull()

    /**
     * Back, for a screen that closes itself once its work is done, and only while it is still the one
     * on show. Its result can arrive after Back has already closed it -- the scanner's comes from the
     * camera's thread, a frame after the press -- and a second step back then closed the screen it
     * had been opened from as well. Returns whether it was there to close.
     */
    inline fun <reified T : NavKey> close(): Boolean = top is T && goBack()

    fun goBack(): Boolean {
        val currentStack = state.backStacks[state.topLevelRoute] ?: return false
        val currentRoute = currentStack.lastOrNull() ?: return false

        if (currentRoute == state.topLevelRoute) {
            if (state.topLevelRoute != state.startRoute) {
                state.topLevelRoute = state.startRoute
                return true
            }
            return false
        } else {
            currentStack.removeLastOrNull()
            return true
        }
    }

}
