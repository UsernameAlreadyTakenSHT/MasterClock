package com.masterclock.app.logic

import com.masterclock.app.data.decodeStoredSettings
import com.masterclock.app.data.storedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The size of the digits is a matter of looks alone. The sizes themselves are pinned because the
 * setting promises them: Small is what the clock always drew, and whoever picks it is asking for
 * exactly that back. The rest holds through general rules, as the font's do.
 */
class DigitSizeSettingTest {

    private val fit = ChessClockSettings(digitSize = DigitSize.FIT)

    @Test
    fun `a new install draws the large digits`() {
        assertEquals(DigitSize.LARGE, ChessClockSettings().digitSize)
    }

    @Test
    fun `small is the 64sp the clock always drew, and large is half as big again`() {
        assertEquals(64, DigitSize.SMALL.twoPlayerSp())
        assertEquals(96, DigitSize.LARGE.twoPlayerSp())
    }

    @Test
    fun `fit starts from the large size, so that a reading it cannot grow is no smaller`() {
        assertEquals(DigitSize.LARGE.twoPlayerSp(), DigitSize.FIT.twoPlayerSp())
    }

    @Test
    fun `the size chosen reads back as it was stored`() {
        DigitSize.entries.forEach {
            val stored = storedJson.encodeToString(ChessClockSettings.serializer(), ChessClockSettings(digitSize = it))
            assertEquals(it, decodeStoredSettings(stored).digitSize)
        }
    }

    @Test
    fun `settings stored before there was a choice read back large`() {
        val stored = storedJson.encodeToString(ChessClockSettings.serializer(), fit.copy(confirmReset = false))
        val older = stored.replace(Regex(",?\"digitSize\":\"[A-Z_]+\""), "")
        assertFalse(older.contains("digitSize"))
        val read = decodeStoredSettings(older)
        assertEquals(DigitSize.LARGE, read.digitSize)
        assertFalse(read.confirmReset)
    }

    @Test
    fun `a size this version does not know falls back to large and keeps the rest`() {
        val stored = storedJson.encodeToString(ChessClockSettings.serializer(), fit.copy(confirmReset = false))
        val newer = stored.replace("\"FIT\"", "\"A_SIZE_FROM_LATER\"")
        assertTrue(newer.contains("A_SIZE_FROM_LATER"))
        val read = decodeStoredSettings(newer)
        assertEquals(DigitSize.LARGE, read.digitSize)
        assertFalse(read.confirmReset)
    }

    @Test
    fun `changing the size does not end the game on the clock`() {
        DigitSize.entries.forEach { assertFalse(settingsEndTheGame(fit, fit.copy(digitSize = it))) }
    }

    @Test
    fun `a preset changes the time control and keeps the size`() {
        val preset = ChessClockSettings(main = ChessClockSettings().main.copy(initialTimeMs = 180_000))
        assertEquals(DigitSize.FIT, applyPresetTimeControl(fit, preset).digitSize)
    }

    @Test
    fun `reset settings puts the large digits back`() {
        assertEquals(DigitSize.LARGE, settingsAfterReset(fit).digitSize)
    }
}
