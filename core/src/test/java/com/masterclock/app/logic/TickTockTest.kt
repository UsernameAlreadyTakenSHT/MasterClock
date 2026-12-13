package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The tick-tock of a running clock. See tickTockSound. */
class TickTockTest {

    private val on = ChessClockSettings(tickTock = true)

    @Test
    fun `off by default, and silent when off`() {
        assertEquals(false, ChessClockSettings().tickTock)
        assertNull(tickTockSound(PlayerState(60_000), ChessClockSettings(), lastBeepSecond = -1))
    }

    @Test
    fun `a tick on an even second, a tock on an odd one`() {
        assertEquals(ClockSound.TICK, tickTockSound(PlayerState(60_500), on, lastBeepSecond = 61))
        assertEquals(ClockSound.TOCK, tickTockSound(PlayerState(59_500), on, lastBeepSecond = 60))
    }

    @Test
    fun `each second once`() {
        assertNull(tickTockSound(PlayerState(60_400), on, lastBeepSecond = 60))
    }

    @Test
    fun `the last seconds are left to the countdown and the voice`() {
        assertEquals(ClockSound.TOCK, tickTockSound(PlayerState(11_900), on, lastBeepSecond = 12))
        assertNull(tickTockSound(PlayerState(10_900), on, lastBeepSecond = 11))
        assertNull(tickTockSound(PlayerState(3_000), on, lastBeepSecond = 4))
    }

    @Test
    fun `a clock run out is silent`() {
        assertNull(tickTockSound(PlayerState(-20_000, isOutOfTime = true), on, lastBeepSecond = -1))
    }
}
