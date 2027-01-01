package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers [usbEmptyReadPauseMs]: a read that fails at once is not asked again at once. */
class UsbEmptyReadTest {

    @Test
    fun `a read that timed out is asked again at once`() {
        assertEquals(0L, usbEmptyReadPauseMs(tookMs = 500, timeoutMs = 500))
        assertEquals(0L, usbEmptyReadPauseMs(tookMs = 730, timeoutMs = 500))
    }

    @Test
    fun `a read refused outright waits what a timeout would have`() {
        assertEquals(500L, usbEmptyReadPauseMs(tookMs = 0, timeoutMs = 500))
        assertEquals(380L, usbEmptyReadPauseMs(tookMs = 120, timeoutMs = 500))
    }

    @Test
    fun `a clock that went backwards does not make the wait longer than a timeout`() {
        assertEquals(500L, usbEmptyReadPauseMs(tookMs = -4_000, timeoutMs = 500))
    }
}
