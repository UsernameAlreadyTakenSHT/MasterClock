package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The tick-tock's metronome. See metronomeSound. */
class TickTockTest {

    private val on = ChessClockSettings(tickTock = true)
    private val running = PlayerState(300_000)

    @Test
    fun `off by default, and silent when off`() {
        assertEquals(false, ChessClockSettings().tickTock)
        assertNull(metronomeSound(950, 1_050, running, ChessClockSettings()))
    }

    @Test
    fun `a tick on an odd second of the game, a tock on an even one`() {
        assertEquals(ClockSound.TICK, metronomeSound(950, 1_050, running, on))
        assertEquals(ClockSound.TOCK, metronomeSound(1_990, 2_010, running, on))
    }

    @Test
    fun `only as the game's time passes a second`() {
        assertNull(metronomeSound(1_100, 1_900, running, on))
    }

    @Test
    fun `the beat goes by the game's time, whatever clock is on the move`() {
        // A move hands the clock over a fraction into the game's second: the other clock, at its own
        // fraction of a second, changes nothing, and the next beat falls a second after the last.
        val other = PlayerState(287_431)
        assertNull(metronomeSound(5_300, 5_310, other, on))
        assertEquals(ClockSound.TOCK, metronomeSound(5_990, 6_005, other, on))
    }

    @Test
    fun `the last seconds of the clock on the move are left to the countdown and the voice`() {
        assertEquals(ClockSound.TICK, metronomeSound(950, 1_050, PlayerState(11_500), on))
        assertNull(metronomeSound(950, 1_050, PlayerState(10_900), on))
        assertNull(metronomeSound(950, 1_050, PlayerState(3_000), on))
    }

    @Test
    fun `the preview is a tick then a tock, as far apart as a game's beats`() {
        assertEquals(listOf(ClockSound.TICK, ClockSound.TOCK), TICK_TOCK_PREVIEW)
        // The gap is the game's own: the second after a tick is the one that brings the tock.
        assertEquals(ClockSound.TICK, metronomeSound(950, 1_050, running, on))
        assertEquals(ClockSound.TOCK, metronomeSound(950 + TICK_TOCK_PREVIEW_GAP_MS, 1_050 + TICK_TOCK_PREVIEW_GAP_MS, running, on))
    }

    @Test
    fun `a clock run out is silent`() {
        assertNull(metronomeSound(950, 1_050, PlayerState(-500, isOutOfTime = true), on))
    }
}
