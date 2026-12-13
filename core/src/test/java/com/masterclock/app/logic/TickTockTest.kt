package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The tick-tock of a running clock. See tickTockSound. */
class TickTockTest {

    private val on = ChessClockSettings(tickTock = true)

    private fun heard(beforeMs: Long, afterMs: Long, s: ChessClockSettings = on) =
        tickTockSound(PlayerState(beforeMs), PlayerState(afterMs), s)

    @Test
    fun `off by default, and silent when off`() {
        assertEquals(false, ChessClockSettings().tickTock)
        assertNull(heard(61_050, 60_950, ChessClockSettings()))
    }

    @Test
    fun `a tick on an even second, a tock on an odd one`() {
        assertEquals(ClockSound.TICK, heard(61_050, 60_950))
        assertEquals(ClockSound.TOCK, heard(60_050, 59_950))
    }

    @Test
    fun `only as the clock passes a second`() {
        assertNull(heard(60_900, 60_400))
    }

    @Test
    fun `nothing as a move hands the clock over, until the new clock turns its own second`() {
        // The first tick of the clock just started, a fraction into its second: nothing is passed,
        // so nothing sounds. It sounded at once, and the next a moment later.
        assertNull(heard(300_700, 300_690))
        assertEquals(ClockSound.TOCK, heard(300_010, 299_990))
    }

    @Test
    fun `the last seconds are left to the countdown and the voice`() {
        assertEquals(ClockSound.TOCK, heard(12_050, 11_950))
        assertNull(heard(11_050, 10_950))
        assertNull(heard(4_050, 3_950))
    }

    @Test
    fun `a clock run out is silent`() {
        assertNull(tickTockSound(PlayerState(50), PlayerState(-950, isOutOfTime = true), on))
    }
}
