package com.masterclock.app.logic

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
}
