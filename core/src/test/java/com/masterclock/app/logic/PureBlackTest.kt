package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** What choosing the Black theme, or leaving it, does to the waiting player's half. See withThemeMode. */
class PureBlackTest {

    private val grey = ChessClockSettings().inactiveColor
    private val blue = 0xFF2196F3

    @Test
    fun `black turns the default grey half black`() {
        val s = ChessClockSettings().withThemeMode(AppThemeMode.BLACK)
        assertEquals(AppThemeMode.BLACK, s.themeMode)
        assertEquals(PURE_BLACK, s.inactiveColor)
    }

    @Test
    fun `leaving black gives the grey back`() {
        for (mode in listOf(AppThemeMode.LIGHT, AppThemeMode.DARK, AppThemeMode.AUTO)) {
            val s = ChessClockSettings().withThemeMode(AppThemeMode.BLACK).withThemeMode(mode)
            assertEquals(mode, s.themeMode)
            assertEquals(grey, s.inactiveColor)
        }
    }

    @Test
    fun `a black half chosen in another theme is the player's, and stays`() {
        val chosen = ChessClockSettings(themeMode = AppThemeMode.DARK, inactiveColor = PURE_BLACK)
        assertEquals(PURE_BLACK, chosen.withThemeMode(AppThemeMode.LIGHT).inactiveColor)
    }

    @Test
    fun `a colour the player chose is left alone, either way`() {
        val chosen = ChessClockSettings(inactiveColor = blue)
        assertEquals(blue, chosen.withThemeMode(AppThemeMode.BLACK).inactiveColor)
        assertEquals(blue, chosen.withThemeMode(AppThemeMode.BLACK).withThemeMode(AppThemeMode.DARK).inactiveColor)
    }

    @Test
    fun `auto by default, and the default half stays grey`() {
        assertEquals(AppThemeMode.AUTO, ChessClockSettings().themeMode)
        assertEquals(0xFF9E9E9EL, grey)
    }
}
