package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a game as it starts warns that the phone may not last it. See warnsOfLowBattery. */
class LowBatteryTest {

    private val hour = 60 * 60_000L

    @Test
    fun `a long game on a low battery, unplugged, is warned of`() {
        assertTrue(warnsOfLowBattery(startingClockMs = 2 * 90 * 60_000L, batteryPercent = 15, pluggedIn = false))
        assertTrue(warnsOfLowBattery(startingClockMs = hour, batteryPercent = LOW_BATTERY_PERCENT, pluggedIn = false))
    }

    @Test
    fun `plugged in, nothing is said`() {
        assertFalse(warnsOfLowBattery(startingClockMs = 3 * hour, batteryPercent = 5, pluggedIn = true))
    }

    @Test
    fun `a charge above the threshold is enough`() {
        assertFalse(warnsOfLowBattery(startingClockMs = 3 * hour, batteryPercent = LOW_BATTERY_PERCENT + 1, pluggedIn = false))
    }

    @Test
    fun `a short game is not warned of, however low the battery`() {
        // Two blitz clocks of 5 minutes, and two rapid ones of 25: under the hour between them.
        assertFalse(warnsOfLowBattery(startingClockMs = 2 * 5 * 60_000L, batteryPercent = 3, pluggedIn = false))
        assertFalse(warnsOfLowBattery(startingClockMs = 2 * 25 * 60_000L, batteryPercent = 3, pluggedIn = false))
    }

    @Test
    fun `a charge the phone does not report is not low`() {
        assertFalse(warnsOfLowBattery(startingClockMs = 3 * hour, batteryPercent = Int.MIN_VALUE, pluggedIn = false))
    }

    @Test
    fun `a game's clocks are its players' together, however many are seated`() {
        val four = ChessClockState(List(4) { PlayerState(90 * 60_000L) })
        assertEquals(2 * 90 * 60_000L, startingClockMs(four, ChessClockSettings(numberOfPlayers = 2)))
        assertEquals(4 * 90 * 60_000L, startingClockMs(four, ChessClockSettings(numberOfPlayers = 4)))
    }

    @Test
    fun `a table's Chrono is as long as the table's clock, not its players' fields`() {
        // The fields a Chrono never moves: five minutes each, under a three-hour clock.
        val state = ChessClockState(List(2) { PlayerState(5 * 60_000L) }, globalTimeMs = 3 * hour)
        val chrono = ChessClockSettings(main = PlayerSettings(mode = TimerMode.CHRONO_COUNTDOWN))
        assertEquals(3 * hour, startingClockMs(state, chrono))
        assertTrue(warnsOfLowBattery(startingClockMs(state, chrono), batteryPercent = 10, pluggedIn = false))
    }

    @Test
    fun `Phases last all their phases end to end`() {
        val phases = ChessClockSettings(main = PlayerSettings(mode = TimerMode.PHASES, phases = List(3) { GamePhase(timeMs = 30 * 60_000L) }))
        assertEquals(90 * 60_000L, startingClockMs(ChessClockState(List(2) { PlayerState(0) }, globalTimeMs = 30 * 60_000L), phases))
    }

    @Test
    fun `a Chrono counting up has no length to warn by`() {
        val up = ChessClockSettings(main = PlayerSettings(mode = TimerMode.CHRONO_COUNTUP))
        assertEquals(0L, startingClockMs(ChessClockState(List(2) { PlayerState(3 * hour) }), up))
    }
}
