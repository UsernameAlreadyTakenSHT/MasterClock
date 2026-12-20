package com.masterclock.app.logic

import com.masterclock.app.data.decodeStoredSettings
import com.masterclock.app.data.storedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The interface's colours are a matter of looks alone. The first two tests are the decision itself,
 * and the one a later hand is most likely to undo: the app wears its own blue unless told otherwise,
 * and so does every install from before there was a choice -- which wore the wallpaper's. The rest
 * holds through general rules, as the font's do, and nothing else would notice one of them giving way.
 */
class ColorsSettingTest {

    private val dynamic = ChessClockSettings(appColors = AppColors.DYNAMIC)

    @Test
    fun `a new install wears the app's own blue`() {
        assertEquals(AppColors.BLUE, ChessClockSettings().appColors)
    }

    @Test
    fun `settings stored before there was a choice read back in blue`() {
        val stored = storedJson.encodeToString(ChessClockSettings.serializer(), dynamic.copy(confirmReset = false))
        val older = stored.replace(Regex(",?\"appColors\":\"[A-Z_]+\""), "")
        assertFalse(older.contains("appColors"))
        val read = decodeStoredSettings(older)
        assertEquals(AppColors.BLUE, read.appColors)
        assertFalse(read.confirmReset)
    }

    @Test
    fun `the colours chosen read back as they were stored`() {
        AppColors.entries.forEach {
            val stored = storedJson.encodeToString(ChessClockSettings.serializer(), ChessClockSettings(appColors = it))
            assertEquals(it, decodeStoredSettings(stored).appColors)
        }
    }

    @Test
    fun `colours this version does not know fall back to blue and keep the rest`() {
        val stored = storedJson.encodeToString(ChessClockSettings.serializer(), dynamic.copy(confirmReset = false))
        val newer = stored.replace("\"DYNAMIC\"", "\"COLOURS_FROM_LATER\"")
        val read = decodeStoredSettings(newer)
        assertEquals(AppColors.BLUE, read.appColors)
        assertFalse(read.confirmReset)
    }

    @Test
    fun `changing the colours does not end the game on the clock`() {
        AppColors.entries.forEach { assertFalse(settingsEndTheGame(dynamic, dynamic.copy(appColors = it))) }
    }

    @Test
    fun `a preset changes the time control and keeps the colours`() {
        val preset = ChessClockSettings(main = ChessClockSettings().main.copy(initialTimeMs = 180_000))
        val after = applyPresetTimeControl(dynamic, preset)
        assertEquals(180_000L, after.main.initialTimeMs)
        assertEquals(AppColors.DYNAMIC, after.appColors)
    }

    @Test
    fun `changing the theme keeps the colours`() {
        AppThemeMode.entries.forEach { assertEquals(AppColors.DYNAMIC, dynamic.withThemeMode(it).appColors) }
    }

    @Test
    fun `reset settings puts the blue back, as it does the theme`() {
        assertEquals(AppColors.BLUE, settingsAfterReset(dynamic).appColors)
    }
}
