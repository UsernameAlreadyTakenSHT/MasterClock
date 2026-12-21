package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tick-tock's metronome. See metronomeSound. */
class TickTockTest {

    private val on = ChessClockSettings(tickTock = true)
    private val running = PlayerState(300_000)

    /** One beat's worth of game time for [player], on the move in [mode] at a table of two. */
    private fun beat(
        beforeMs: Long,
        afterMs: Long,
        player: PlayerState,
        settings: ChessClockSettings,
        mode: TimerMode = TimerMode.SUDDEN_DEATH,
        tableMs: Long = 0,
    ) = metronomeSound(beforeMs, afterMs, ChessClockState(listOf(player, running), activePlayer = 1, isPaused = false, globalTimeMs = tableMs), player, mode, settings)

    private fun ticks(player: PlayerState, mode: TimerMode, tableMs: Long = 0) = beat(950, 1_050, player, on, mode, tableMs) == ClockSound.TICK

    @Test
    fun `off by default, and silent when off`() {
        assertEquals(false, ChessClockSettings().tickTock)
        assertNull(beat(950, 1_050, running, ChessClockSettings()))
    }

    @Test
    fun `a tick on an odd second of the game, a tock on an even one`() {
        assertEquals(ClockSound.TICK, beat(950, 1_050, running, on))
        assertEquals(ClockSound.TOCK, beat(1_990, 2_010, running, on))
    }

    @Test
    fun `only as the game's time passes a second`() {
        assertNull(beat(1_100, 1_900, running, on))
    }

    @Test
    fun `the beat goes by the game's time, whatever clock is on the move`() {
        // A move hands the clock over a fraction into the game's second: the other clock, at its own
        // fraction of a second, changes nothing, and the next beat falls a second after the last.
        val other = PlayerState(287_431)
        assertNull(beat(5_300, 5_310, other, on))
        assertEquals(ClockSound.TOCK, beat(5_990, 6_005, other, on))
    }

    @Test
    fun `the last seconds of the clock on the move are left to the countdown and the voice`() {
        assertEquals(ClockSound.TICK, beat(950, 1_050, PlayerState(11_500), on))
        assertNull(beat(950, 1_050, PlayerState(10_900), on))
        assertNull(beat(950, 1_050, PlayerState(3_000), on))
    }

    @Test
    fun `an Overtime reserve ticks, and falls silent in its own last seconds`() {
        // The move clock is spent and reads 0:00 while the reserve drains: that was ten seconds or
        // less, so the whole reserve was played in silence.
        assertTrue(ticks(PlayerState(0, secondaryTimeMs = 120_000), TimerMode.MOVE_TIMER_OVERTIME))
        assertFalse(ticks(PlayerState(0, secondaryTimeMs = 8_000), TimerMode.MOVE_TIMER_OVERTIME))
        assertFalse(ticks(PlayerState(7_000, secondaryTimeMs = 120_000), TimerMode.MOVE_TIMER_OVERTIME))
    }

    @Test
    fun `a table's clock is the one whose last seconds are left to the countdown`() {
        // Each player's own field never moves in these modes, so nothing ever silenced the tick-tock.
        for (mode in listOf(TimerMode.PHASES, TimerMode.CHRONO_COUNTDOWN)) {
            assertTrue(mode.name, ticks(running, mode, tableMs = 60_000))
            assertFalse(mode.name, ticks(running, mode, tableMs = 9_000))
        }
    }

    @Test
    fun `in Global the total running out silences it as the move clock does`() {
        for (mode in listOf(TimerMode.MOVE_TIMER_GLOBAL, TimerMode.MOVE_TIMER_GLOBAL_SHARED)) {
            assertTrue(mode.name, ticks(PlayerState(30_000, secondaryTimeMs = 600_000), mode))
            assertFalse(mode.name, ticks(PlayerState(30_000, secondaryTimeMs = 5_000), mode))
            assertFalse(mode.name, ticks(PlayerState(5_000, secondaryTimeMs = 600_000), mode))
        }
    }

    @Test
    fun `Hidden ticks to the flag, since stopping would say the ten seconds the screen withholds`() {
        assertTrue(ticks(PlayerState(4_000), TimerMode.HIDDEN))
        assertNull(beat(950, 1_050, PlayerState(0, isOutOfTime = true), on, TimerMode.HIDDEN))
    }

    @Test
    fun `where nothing counts down to an end it ticks on, and a move count stays silent`() {
        assertTrue(ticks(running, TimerMode.CHRONO_COUNTUP, tableMs = 3_000))
        assertTrue(ticks(PlayerState(300_000, isInInterPhasePause = true, pauseTimeRemainingMs = 3_000), TimerMode.PHASES, tableMs = 60_000))
        assertFalse(ticks(PlayerState(0, moveCount = 12), TimerMode.MOVE_COUNTS_UP))
        assertFalse(ticks(PlayerState(0, moveCount = 12), TimerMode.MOVE_COUNTS_DOWN))
    }

    @Test
    fun `the preview is a tick then a tock, as far apart as a game's beats`() {
        assertEquals(listOf(ClockSound.TICK, ClockSound.TOCK), TICK_TOCK_PREVIEW)
        // The gap is the game's own: the second after a tick is the one that brings the tock.
        assertEquals(ClockSound.TICK, beat(950, 1_050, running, on))
        assertEquals(ClockSound.TOCK, beat(950 + TICK_TOCK_PREVIEW_GAP_MS, 1_050 + TICK_TOCK_PREVIEW_GAP_MS, running, on))
    }

    @Test
    fun `a clock run out is silent`() {
        assertNull(beat(950, 1_050, PlayerState(-500, isOutOfTime = true), on))
    }
}
