package com.masterclock.app.logic

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A board attached by cable, in USB host mode.
 *
 * The counterpart to [BluetoothBoardManager], and deliberately its sibling rather than its
 * subclass: the two share no mechanism at all. There are no services, characteristics or
 * descriptors here, only endpoints carrying a byte stream. What they do share is
 * [BoardProtocol.decode] and the [ChessTimerViewModel.recordBoardMove] they both feed, which is
 * where the per-make work lives and the reason it is worth keeping apart from either transport.
 *
 * This speaks USB CDC-ACM, the standard serial-over-USB class that needs no vendor driver. Boards
 * built on an FTDI, CP210x or CH340 chip instead expose a vendor-specific interface and will be
 * listed but refuse to open; supporting them means a driver per chip, which belongs with the work
 * on a specific make rather than here.
 *
 * None of this is verified against hardware -- there is no board to test with yet.
 */
/**
 * How long to wait after a read that brought nothing and took [tookMs] of the [timeoutMs] it may
 * block for. -1 is a timeout and a failure alike, and only the time tells them apart: a timeout has
 * already waited, and is read again at once; a read refused outright -- an endpoint stalled, a cable
 * half out before the detach is announced -- came back in no time, and read again at once it is
 * refused again, a core turning on nothing until the board is let go. So an empty read is made to
 * last what a timeout lasts, whichever it was.
 */
internal fun usbEmptyReadPauseMs(tookMs: Long, timeoutMs: Long): Long = (timeoutMs - tookMs.coerceAtLeast(0L)).coerceIn(0L, timeoutMs)

class UsbBoardManager(private val context: Context) {

    private companion object {
        /** Guard against a device claiming an implausible frame size; a serial frame is far smaller. */
        const val MAX_PAYLOAD_BYTES = 1024
        const val READ_BUFFER_BYTES = 256

        /**
         * Blocking read timeout. Short enough that disconnecting is not left waiting on it, long
         * enough not to spin: between moves a board sends nothing for minutes at a time.
         */
        const val READ_TIMEOUT_MS = 500

        const val ACTION_USB_PERMISSION = "com.masterclock.app.USB_PERMISSION"

        /** The makers of the serial bridges boards are built around: FTDI, Silicon Labs (CP210x), WCH (CH340), Prolific. */
        private val SERIAL_BRIDGE_VENDORS = setOf(0x0403, 0x10C4, 0x1A86, 0x067B)
    }

    /**
     * Null on a device whose system starts no USB service -- some television boxes, watches, car
     * units -- where the app still installs, usb.host not being required. A hard cast threw there,
     * and this manager is built as the ViewModel starts: Complete closed at every launch. The
     * Bluetooth manager guards the same lookup for the same reason.
     */
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _attachedDevices = MutableStateFlow<List<BoardCandidate>>(emptyList())
    val attachedDevices: StateFlow<List<BoardCandidate>> = _attachedDevices.asStateFlow()

    private val _lastMove = MutableStateFlow<String?>(null)
    val lastMove: StateFlow<String?> = _lastMove.asStateFlow()

    /** True while a tag-reading board is connected but has not been shown the starting position. */
    private val _needsCalibration = MutableStateFlow(false)
    val needsCalibration: StateFlow<Boolean> = _needsCalibration.asStateFlow()

    private var protocol: BoardProtocol = RawCaptureProtocol
    /** Where every frame crossing this link is written down, when the app keeps such a log; see [BoardFrameLog]. */
    var frameLog: BoardFrameLog? = null


    /** The game this round is, for makes that have to be told before play starts. */
    private var gameType: GameType = GameType.CHESS

    /**
     * Holds the previous position, since boards report state rather than moves.
     *
     * A new one per connection, as for [assembler]: a read loop keeps the ones it started with. Reset
     * in place, the tracker of a new connection was cleared on the main thread while the previous
     * loop, still inside its last read, could decode into it.
     */
    @Volatile
    private var moveTracker = BoardMoveTracker()

    /**
     * Reassembles messages for makes that need it. Null for the ones whose reads are already whole
     * messages, which is every HID board.
     */
    @Volatile
    private var assembler: StreamAssembler? = null
    private var connection: UsbDeviceConnection? = null

    /** The device being opened or open, to tell its unplugging from another's. */
    private var connectedDevice: UsbDevice? = null
    private var claimedInterface: UsbInterface? = null
    private var readJob: Job? = null

    /** A read loop on its way out, whose connection closes behind it; see [disconnect]. */
    private var closingJob: Job? = null

    /** Counts attempts to open, so one a disconnect has overtaken lets its connection go. */
    @Volatile
    private var openAttempt = 0

    /**
     * Counts connections, so a departing read loop can tell it is no longer the current one.
     *
     * Cancelling a coroutine cannot interrupt a thread parked in bulkTransfer, which blocks for up
     * to half a second. In that window the old loop is still running while the new one starts, and
     * both would otherwise feed the same move tracker and assembler -- one connection's frames
     * decoded into another's position.
     */
    @Volatile
    private var readSession = 0
    private var onMoveReceived: ((String) -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Waits for the user's answer to the system permission dialog, which is the only way to reach a
     * USB device. Unlike Bluetooth's, this permission is granted per device and not remembered
     * across replugs unless the user ticks the box, so it is asked at connect time rather than up
     * front.
     */
    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(receivedContext: Context?, intent: Intent?) {
            if (intent?.action != ACTION_USB_PERMISSION) return
            val device = intent.getUsbDevice() ?: return
            // The dialog outlives whatever happened behind it: answered after a disconnect, it
            // opened a board nobody was asking for any more.
            if (device.deviceName != connectedDevice?.deviceName) return
            if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                openDevice(device)
            } else {
                connectedDevice = null
                _connectionState.value = ConnectionState.Error(BoardError.USB_REFUSED)
            }
        }
    }

    /**
     * Ends the connection when its board is unplugged.
     *
     * Nothing watched for it. Once the cable was out, every read failed at once rather than after its
     * timeout, so the loop spun as fast as the processor allowed, for as long as the app was open, on
     * a screen still saying "Connected". The device list is refreshed too, so the board leaves it.
     */
    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(receivedContext: Context?, intent: Intent?) {
            if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
            val device = intent.getUsbDevice() ?: return
            if (device.deviceName == connectedDevice?.deviceName) disconnect()
            refreshDevices()
        }
    }

    init {
        ContextCompat.registerReceiver(
            context,
            permissionReceiver,
            IntentFilter(ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // A system broadcast, delivered whatever the export flag says.
        ContextCompat.registerReceiver(
            context,
            detachReceiver,
            IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** USB needs no scanning: what is plugged in is already known. */
    fun refreshDevices() {
        _attachedDevices.value = usbManager?.deviceList?.values.orEmpty().map { it.toCandidate() }
    }

    fun connect(candidateId: String, gameType: GameType, onMoveReceived: (String) -> Unit) {
        this.gameType = gameType
        val usb = usbManager
        val device = usb?.deviceList?.values?.firstOrNull { it.deviceName == candidateId }
        if (usb == null || device == null) {
            _connectionState.value = ConnectionState.Error(BoardError.UNPLUGGED)
            return
        }

        // Connecting again used to overwrite the open connection without releasing the interface or
        // closing it, leaving the device claimed and unusable until the app was killed.
        disconnect()

        this.onMoveReceived = onMoveReceived
        protocol = BoardProtocols.forUsbDevice(
            device.vendorId,
            device.productId,
            device.productName,
            device.manufacturerName,
        )
        assembler = protocol.framing?.let { StreamAssembler(it) }
        moveTracker = BoardMoveTracker()
        _needsCalibration.value = protocol.needsPieceCalibration
        _connectionState.value = ConnectionState.Connecting
        // Known from here on, so that unplugging it during the attempt is noticed.
        connectedDevice = device

        if (usb.hasPermission(device)) {
            openDevice(device)
        } else {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val intent = PendingIntent.getBroadcast(
                context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags
            )
            usb.requestPermission(device, intent)
        }
    }

    /**
     * Opens [device] off the main thread: its control transfers and first write can each block for
     * [CONTROL_TRANSFER_TIMEOUT_MS], and a board that ignored them froze the screen for six seconds,
     * from a broadcast receiver as often as not.
     */
    private fun openDevice(device: UsbDevice) {
        val attempt = ++openAttempt
        val previous = closingJob
        scope.launch {
            // The interface is not free until the previous session has let go of it.
            previous?.join()
            if (attempt == openAttempt) openAndStart(device, attempt)
        }
    }

    private suspend fun openAndStart(device: UsbDevice, attempt: Int) {
        suspend fun failed(reason: BoardError) = withContext(Dispatchers.Main) {
            if (attempt == openAttempt) {
                connectedDevice = null
                _connectionState.value = ConnectionState.Error(reason)
            }
        }
        val serialInterface = device.findCdcDataInterface()
        // A serial bridge -- FTDI, Silicon Labs, WCH, Prolific -- shows a vendor's interface with an
        // endpoint to read, and was opened as if that were enough: its line never set, its own
        // requests never made, the screen said Connected and the board said nothing, for ever. It
        // needs a driver this app does not have, and the error for that says so.
        if (serialInterface == null ||
            (serialInterface.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC && device.vendorId in SERIAL_BRIDGE_VENDORS)
        ) {
            failed(BoardError.NEEDS_DRIVER)
            return
        }

        val opened = usbManager?.openDevice(device)
        if (opened == null) {
            failed(BoardError.CANNOT_OPEN)
            return
        }
        if (!opened.claimInterface(serialInterface, true)) {
            opened.close()
            failed(BoardError.IN_USE)
            return
        }

        val endpointIn = serialInterface.findEndpoint(UsbConstants.USB_DIR_IN)
        if (endpointIn == null) {
            opened.releaseInterface(serialInterface)
            opened.close()
            failed(BoardError.NOTHING_TO_READ)
            return
        }

        // Only a serial line has a baud rate to set; asking a HID interface for one achieves
        // nothing and can upset devices that answer control requests strictly.
        if (serialInterface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA) {
            opened.configureCdcLine(device.cdcControlInterfaceId() ?: serialInterface.id, protocol.usbBaudRate)
        }
        // Several makes report nothing until asked; Chessnut is one of them.
        protocol.initCommandsFor(gameType).forEach { command ->
            // With no way out of the phone the command is not sent either, and is logged so: it left no
            // line at all, and the log read as if the board had never been meant to be asked.
            val endpointOut = serialInterface.findEndpoint(UsbConstants.USB_DIR_OUT)
            val sent = endpointOut != null && opened.bulkTransfer(endpointOut, command, command.size, CONTROL_TRANSFER_TIMEOUT_MS) >= 0
            frameLog?.record(
                if (sent) BoardFrameLog.Direction.TO_BOARD else BoardFrameLog.Direction.NOT_SENT, "USB", protocol.name, command
            )
        }

        // NonCancellable: the connection is open, and has to reach someone who will close it.
        withContext(NonCancellable + Dispatchers.Main) {
            if (attempt != openAttempt) {
                opened.releaseInterface(serialInterface)
                opened.close()
                return@withContext
            }
            connection = opened
            claimedInterface = serialInterface
            _connectionState.value = ConnectionState.Connected(device.productName ?: device.deviceName)
            startReading(opened, endpointIn)
        }
    }

    private fun startReading(connection: UsbDeviceConnection, endpoint: UsbEndpoint) {
        readJob?.cancel()
        val session = ++readSession
        val tracker = moveTracker
        val assembler = assembler
        val protocol = protocol
        readJob = scope.launch {
            val buffer = ByteArray(READ_BUFFER_BYTES)
            while (isActive && session == readSession) {
                // bulkTransfer blocks up to the timeout and returns -1 when it expires, which is the
                // normal state between moves rather than an error.
                val asked = SystemClock.elapsedRealtime()
                val read = connection.bulkTransfer(endpoint, buffer, buffer.size, READ_TIMEOUT_MS)
                // Checked again after the read, which can outlast the session it began in: what it
                // returns then belongs to a board that has since been let go.
                if (session != readSession) break
                if (read <= 0) {
                    // Nothing at all is a packet the board did send, and it sets the pace of those.
                    if (read < 0) delay(usbEmptyReadPauseMs(SystemClock.elapsedRealtime() - asked, READ_TIMEOUT_MS.toLong()))
                    continue
                }

                val chunk = buffer.copyOf(minOf(read, MAX_PAYLOAD_BYTES))
                frameLog?.record(BoardFrameLog.Direction.FROM_BOARD, "USB", protocol.name, chunk)
                // A serial read is a slice of a byte stream, not a message. Where the make says how
                // its messages are delimited, put them back together first.
                val payloads = assembler?.offer(chunk) ?: listOf(chunk)
                val reports = payloads.map { protocol.decode(it) }
                reports.filterIsInstance<BoardReport.Raw>().lastOrNull()?.let { _lastMove.value = it.hex }
                val moves = reports.flatMap { tracker.onReport(it) }
                if (tracker.takeLostTrack()) protocol.positionRequest?.let { request ->
                    val out = claimedInterface?.findEndpoint(UsbConstants.USB_DIR_OUT)
                    val sent = out != null && connection.bulkTransfer(out, request, request.size, CONTROL_TRANSFER_TIMEOUT_MS) >= 0
                    frameLog?.record(if (sent) BoardFrameLog.Direction.TO_BOARD else BoardFrameLog.Direction.NOT_SENT, "USB", protocol.name, request)
                }
                // The hint disappears the moment the board has been shown its pieces, which is the
                // only feedback the player gets that the setup worked.
                _needsCalibration.value = protocol.needsPieceCalibration && tracker.needsCalibration
                if (moves.isEmpty()) continue
                withContext(Dispatchers.Main) {
                    moves.forEach { move ->
                        _lastMove.value = move
                        onMoveReceived?.invoke(move)
                    }
                }
            }
        }
    }

    /** Clears a failed attempt without disturbing a live one. See [BluetoothBoardManager.clearError]. */
    fun clearError() {
        if (_connectionState.value is ConnectionState.Error) _connectionState.value = ConnectionState.Idle
    }

    fun disconnect() {
        openAttempt++
        readSession++
        val job = readJob
        readJob = null
        job?.cancel()
        val closing = connection
        val claimed = claimedInterface
        val letGo = { claimed?.let { closing?.releaseInterface(it) }; closing?.close(); Unit }
        // Not while a read is in progress: closing a connection under a running bulkTransfer pulls
        // its native handle away, and the read is back within its timeout anyway. invokeOnCompletion
        // rather than a coroutine, since release() cancels the scope right after this.
        if (job != null) {
            closingJob = job
            job.invokeOnCompletion { letGo() }
        } else letGo()
        connection = null
        connectedDevice = null
        claimedInterface = null
        // The callback holds the view model; there is no reason to keep it after the board it was
        // given for has gone. The calibration flag belongs to that board too.
        onMoveReceived = null
        _needsCalibration.value = false
        _connectionState.value = ConnectionState.Idle
    }

    /** Call when the owner is destroyed; the receiver outlives a plain [disconnect] otherwise. */
    fun release() {
        disconnect()
        scope.cancel()
        runCatching { context.unregisterReceiver(permissionReceiver) }
        runCatching { context.unregisterReceiver(detachReceiver) }
    }

    private fun UsbDevice.toCandidate(): BoardCandidate = BoardCandidate(
        id = deviceName,
        label = productName ?: manufacturerName ?: deviceName,
        // Vendor and product ids are what a future make is recognised by, so they are worth showing:
        // they are exactly what someone would report when asking for their board to be supported.
        detail = "USB %04x:%04x".format(vendorId, productId),
        kind = BoardTransportKind.USB,
    )
}

/**
 * The CDC data interface, the one carrying the byte stream.
 *
 * A CDC device exposes two: a control interface (class 0x02) that carries no data, and this one.
 * Some cheaper boards declare the whole device as vendor-specific instead, which is why the
 * fallback below accepts a bulk-carrying vendor interface rather than giving up.
 */
private fun UsbDevice.findCdcDataInterface(): UsbInterface? {
    val interfaces = (0 until interfaceCount).map { getInterface(it) }
    return interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
    // Chessnut's boards are HID over USB rather than serial, and HID carries its reports on
    // interrupt endpoints. Same bytes, different plumbing.
        ?: interfaces.firstOrNull {
            it.interfaceClass == UsbConstants.USB_CLASS_HID && it.findEndpoint(UsbConstants.USB_DIR_IN) != null
        }
        ?: interfaces.firstOrNull {
            it.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC && it.findEndpoint(UsbConstants.USB_DIR_IN) != null
        }
}

/**
 * The CDC communication interface, the one class requests are addressed to.
 *
 * The line coding and DTR/RTS were sent to the data interface's number, which the CDC specification
 * does not address them to: a device that holds to it ignored both, and opened at the wrong speed
 * and silent -- the very failure configureCdcLine exists to prevent. A device without one keeps the
 * data interface, as before.
 */
private fun UsbDevice.cdcControlInterfaceId(): Int? =
    (0 until interfaceCount).map { getInterface(it) }
        .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM }?.id

/** Bulk for serial, interrupt for HID; [UsbDeviceConnection.bulkTransfer] drives both. */
private fun UsbInterface.findEndpoint(direction: Int): UsbEndpoint? =
    (0 until endpointCount).map { getEndpoint(it) }
        .firstOrNull {
            it.direction == direction &&
                (it.type == UsbConstants.USB_ENDPOINT_XFER_BULK || it.type == UsbConstants.USB_ENDPOINT_XFER_INT)
        }

/**
 * Sets the line speed and raises DTR/RTS.
 *
 * Both are best-effort: a vendor-specific interface will reject them, and a device that ignores
 * them usually still works. Skipping the DTR/RTS one, though, is a common reason a CDC board opens
 * cleanly and then never says anything.
 */
private fun UsbDeviceConnection.configureCdcLine(interfaceId: Int, baudRate: Int) {
    val lineCoding = byteArrayOf(
        (baudRate and 0xff).toByte(),
        ((baudRate shr 8) and 0xff).toByte(),
        ((baudRate shr 16) and 0xff).toByte(),
        ((baudRate shr 24) and 0xff).toByte(),
        0, // 1 stop bit
        0, // no parity
        8, // 8 data bits
    )
    controlTransfer(
        CDC_REQUEST_TYPE_CLASS_INTERFACE_OUT, CDC_SET_LINE_CODING, 0, interfaceId,
        lineCoding, lineCoding.size, CONTROL_TRANSFER_TIMEOUT_MS,
    )
    controlTransfer(
        CDC_REQUEST_TYPE_CLASS_INTERFACE_OUT, CDC_SET_CONTROL_LINE_STATE, CDC_DTR_AND_RTS, interfaceId,
        null, 0, CONTROL_TRANSFER_TIMEOUT_MS,
    )
}

// CDC-ACM class requests, USB CDC spec section 6.2.
private const val CDC_REQUEST_TYPE_CLASS_INTERFACE_OUT = 0x21
private const val CDC_SET_LINE_CODING = 0x20
private const val CDC_SET_CONTROL_LINE_STATE = 0x22

/** DTR and RTS both asserted. Many CDC devices stay silent until they see this. */
private const val CDC_DTR_AND_RTS = 0x03
private const val CONTROL_TRANSFER_TIMEOUT_MS = 2000

@Suppress("DEPRECATION")
private fun Intent.getUsbDevice(): UsbDevice? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
