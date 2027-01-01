package com.masterclock.app.logic

import org.junit.Test
import org.junit.Assert.*

/**
 * Covers the vendor-independent half of board support: what [BoardProtocols] picks for a given
 * board, and what [RawCaptureProtocol] makes of a payload.
 *
 * The BLE half -- discovering services and switching notifications on -- cannot be tested here; it
 * needs a real peripheral, and no board hardware exists for this project yet.
 */
class BoardProtocolTest {

    @Test
    fun `an unknown board falls back to raw capture`() {
        assertSame(RawCaptureProtocol, BoardProtocols.forDeviceName("Some Board 42"))
        assertSame(RawCaptureProtocol, BoardProtocols.forDeviceName(null))
        assertSame(RawCaptureProtocol, BoardProtocols.forDeviceName(""))
    }

    @Test
    fun `raw capture accepts any service and any notifying characteristic`() {
        // Both null is what makes the manager subscribe to everything that notifies, which is the
        // whole point of the fallback: it is how an unknown board gets reverse-engineered.
        // And an addressing there is: with none the two below are null just the same, and a protocol
        // with none is one that does not speak Bluetooth LE at all.
        val ble = RawCaptureProtocol.ble
        assertNotNull(ble)
        assertNull(ble?.serviceUuid)
        assertNull(ble?.notifyCharacteristicUuid)
    }

    @Test
    fun `an unknown USB board falls back to raw capture too`() {
        assertSame(RawCaptureProtocol, BoardProtocols.forUsbIds(vendorId = 0x1234, productId = 0x5678))
    }

    @Test
    fun `raw capture reports a payload as hex`() {
        assertEquals(BoardReport.Raw("01 a0 ff"), RawCaptureProtocol.decode(byteArrayOf(0x01, 0xA0.toByte(), 0xFF.toByte())))
    }

    @Test
    fun `high bytes are not sign-extended`() {
        // Kotlin's Byte is signed, so a naive formatter turns 0x80 into "ffffff80" and the trace
        // becomes unreadable exactly where a board's status bytes live.
        assertEquals(BoardReport.Raw("80 ff 7f 00"), RawCaptureProtocol.decode(byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0x7F, 0x00)))
    }

    @Test
    fun `what an unknown board sends never reaches the clock as a move`() {
        val report = RawCaptureProtocol.decode(byteArrayOf(0x01, 0x24, 0x58))
        assertEquals(emptyList<String>(), BoardMoveTracker().onReport(report))
    }

    @Test
    fun `an empty payload is not a move`() {
        assertEquals(BoardReport.Ignored, RawCaptureProtocol.decode(byteArrayOf()))
    }

    @Test
    fun `raw capture stays last so a real make always wins`() {
        assertSame(RawCaptureProtocol, BoardProtocols.known.last())
    }

    @Test
    fun `a make that claims a name is preferred over raw capture`() {
        // Through forDeviceName itself. This ran a copy of its rule over a list of its own, and
        // would have passed with the function returning raw capture for every board.
        assertSame(DgtProtocol, BoardProtocols.forDeviceName("DGT_BLUETOOTH_1234"))
        assertSame(ChessnutProtocol, BoardProtocols.forDeviceName("Chessnut Air"))
        assertSame(CertaboProtocol, BoardProtocols.forDeviceName("Certabo Chessboard"))
    }
}
