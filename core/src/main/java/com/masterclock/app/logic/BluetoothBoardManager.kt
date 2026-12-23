package com.masterclock.app.logic

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattConnectionSettings
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.util.Log
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import com.masterclock.core.R as CoreR
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

sealed class ConnectionState {
    object Idle : ConnectionState()
    object Scanning : ConnectionState()
    object Connecting : ConnectionState()
    data class Connected(val deviceName: String) : ConnectionState()
    data class Error(val reason: BoardError) : ConnectionState()
}

/** Why a board could not be reached, in words the screens can translate. They were English in every language. */
enum class BoardError(@StringRes val text: Int) {
    CONNECT_PERMISSION(CoreR.string.board_error_connect_permission),
    SCAN_PERMISSION(CoreR.string.board_error_scan_permission),
    NO_CONNECTION(CoreR.string.board_error_no_connection),
    NO_SERVICES(CoreR.string.board_error_no_services),
    NOTHING_TO_HEAR(CoreR.string.board_error_nothing_to_hear),
    NO_BLUETOOTH(CoreR.string.board_error_no_bluetooth),
    BLUETOOTH_OFF(CoreR.string.board_error_bluetooth_off),
    LOCATION_OFF(CoreR.string.board_error_location_off),
    SCAN_FAILED(CoreR.string.board_error_scan_failed),
    NOT_PAIRED(CoreR.string.board_error_not_paired),
    USB_REFUSED(CoreR.string.board_error_usb_refused),
    UNPLUGGED(CoreR.string.board_error_unplugged),
    NEEDS_DRIVER(CoreR.string.board_error_needs_driver),
    CANNOT_OPEN(CoreR.string.board_error_cannot_open),
    IN_USE(CoreR.string.board_error_in_use),
    NOTHING_TO_READ(CoreR.string.board_error_nothing_to_read),
}

data class ScannedDevice(
    val device: BluetoothDevice,
    val rssi: Int
)

/** Client Characteristic Configuration, the descriptor every notification is switched on through. */
private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** How long a scan runs before stopping itself. Boards in range answer in seconds. */
private const val SCAN_TIMEOUT_MS = 30_000L

/**
 * How long one GATT operation may go unanswered before the queue moves on without it.
 *
 * Well beyond a healthy round trip, which is milliseconds: this is for the board that has stopped
 * answering, not for a slow one.
 */
private const val GATT_OPERATION_TIMEOUT_MS = 5_000L

/** BLE's default ATT MTU, and what a link keeps if a larger one is refused. */
private const val DEFAULT_MTU = 23

/** The largest MTU Android negotiates; boards answer with what they support. */
private const val REQUESTED_MTU = 517

/** What each write loses to the ATT header. */
private const val ATT_HEADER_BYTES = 3

/** How long to wait on the MTU's answer before discovering services anyway. */
private const val MTU_TIMEOUT_MS = 2_000L

/** Far more than a working board ever has outstanding: subscriptions plus a reply per move. */
private const val MAX_QUEUED_GATT_OPERATIONS = 64

/** Either flavour of server-pushed update; indication is the acknowledged one, and both are fine here. */
private const val NOTIFY_OR_INDICATE =
    BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE

/**
 * One thing to say to a board, queued because only one can be in flight at a time.
 *
 * Both kinds have to share a queue rather than have one each: the radio does not care which sort of
 * operation it is, only that there is exactly one.
 */
private sealed interface GattOperation {
    /** Turn on notifications for one characteristic, which is a write to its CCCD. */
    data class Subscribe(val characteristic: BluetoothGattCharacteristic) : GattOperation

    /** Send bytes to the make's nominated write characteristic. */
    data class Write(val bytes: ByteArray) : GattOperation
}

// Lint cannot see this file's permission handling, because none of it is shaped the way lint looks
// for. Every entry point goes through hasScanPermission() or hasConnectPermission(), which wrap
// ContextCompat.checkSelfPermission behind a version check rather than calling it inline; and the
// calls that have to survive a permission revoked mid-connection are wrapped in runCatching, which
// lint does not treat as handling a SecurityException. So MissingPermission reports every Bluetooth
// call in the class and none of the reports is actionable as written.
//
// The rule this file actually follows, and which a new call has to follow too: reach a Bluetooth
// API either behind one of the two permission helpers, or inside a runCatching that answers for the
// refusal. Suppressing here is what lets the rest of lint run over core at all -- and lint pointed
// at core is what found subscribe() and write() breaking that rule.
@SuppressLint("MissingPermission")
class BluetoothBoardManager(private val context: Context) {
    // The BLE ATT MTU already caps a single characteristic update well under this (~512 bytes max),
    // so this is defense-in-depth against a malicious/buggy peripheral, not a real-world-reachable limit.
    private val MAX_CHARACTERISTIC_BYTES = 1024

    /** Which make the connected board speaks. See [BoardProtocol]. */
    private var protocol: BoardProtocol = RawCaptureProtocol
    /** Where every frame crossing this link is written down, when the app keeps such a log; see [BoardFrameLog]. */
    var frameLog: BoardFrameLog? = null


    /** The game this round is, for makes that have to be told before play starts. */
    private var gameType: GameType = GameType.CHESS

    /** Holds the previous position, since boards report state rather than moves. */
    private val moveTracker = BoardMoveTracker()

    /**
     * Reassembles messages for makes that need it, even here.
     *
     * A notification is usually a whole message, which is why Chessnut needs nothing. But a default
     * BLE payload is 20 bytes, and a ChessLink board reply is 67 -- so on that make a reply arrives
     * in three notifications and decoding them one at a time yields three malformed frames.
     */
    private var assembler: StreamAssembler? = null

    /**
     * Everything waiting to be sent to the board, in order.
     *
     * Android allows exactly one outstanding GATT operation. A second issued before the first calls
     * back is dropped silently -- no exception, no error, nothing -- so subscriptions and writes
     * cannot each be serialised separately: they compete with one another. Turning on notifications
     * takes one descriptor write per characteristic, and the open protocol answers every move with
     * an acknowledgement, so those two are exactly what would collide, and a board that misses an
     * acknowledgement stops sending.
     *
     * Drained from the completion callbacks rather than in a loop, since the completion is the only
     * signal that the previous operation is done.
     */
    private val gattQueue = ArrayDeque<GattOperation>()

    /** Whether an operation has been issued and not yet called back. */
    private var operationInFlight = false

    /**
     * Where everything here runs: the GATT callbacks are posted to it (see [gattCallback]), and so
     * is everything scheduled. The queue and the scan state are touched from this thread alone, so
     * no locking is needed, and none would help.
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    private val scanTimeout = Runnable { stopScan() }

    /**
     * Gives up on an operation that never called back, so the queue is not stuck behind it.
     *
     * A board that stops answering mid-exchange, or a connection that drops without the stack
     * saying so, would otherwise leave [operationInFlight] true for good: every later
     * acknowledgement queues behind it and none is ever sent, which on the open protocol means the
     * board falls silent and the app looks connected.
     */
    private val operationTimeout = object : Runnable {
        override fun run() {
            // Once more before giving up. An answer that came after the first limit came after the
            // next write had gone, and was taken for that one's: refused, it was logged against the
            // wrong bytes, and its completion finished the next write early. Waited for once more,
            // a late answer is still the operation's own; one that never comes is given up as before.
            if (!timedOutOnce) {
                timedOutOnce = true
                mainHandler.postDelayed(this, GATT_OPERATION_TIMEOUT_MS)
                return
            }
            writeInFlight = null
            operationFinished()
        }
    }

    /** Whether the operation in flight has had its first limit; see [operationTimeout]. */
    private var timedOutOnce = false

    /** The negotiated ATT MTU; a write carries this less [ATT_HEADER_BYTES]. */
    private var mtu = DEFAULT_MTU

    /** Whether service discovery has been asked for on this connection; see [discoverServices]. */
    private var servicesRequested = false

    /** Goes ahead without a larger MTU when the board never answers the request. */
    private val mtuFallback = Runnable { activeGatt?.let { discoverServices(it) } }

    // `as?`, not `as`, and for a reason that has nothing to do with boards. ChessTimerViewModel
    // constructed this manager as an eager field for every consumer -- all four app flavours and
    // paper -- so the cast ran on first composition even in builds whose manifests strip every
    // Bluetooth permission and which ship no board screen at all. A device with no Bluetooth
    // returns null here, and a hard cast turned that into an NPE inside the ViewModel's field
    // initialisers, i.e. a crash before the first frame. BluetoothSerialBoardManager had always
    // done this lookup safely; this one had not.
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun hasScanPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasConnectPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        // BLUETOOTH / BLUETOOTH_ADMIN are normal (install-time) permissions pre-S.
        true
    }

    /**
     * Hands a GATT client back, whatever the permission state says.
     *
     * close() is the only call that returns one, and Android has a fixed number. Guarding it behind
     * hasConnectPermission() -- which is what every call site used to do -- meant that a permission
     * revoked while connected turned a throw into a client leaked for good: the field was cleared
     * either way, so nothing could ever close it afterwards.
     *
     * Attempting it and swallowing the refusal is the better trade in both directions. With the
     * permission it recovers the client; without it, nothing was going to be recovered anyway.
     */
    private fun closeGattQuietly(gatt: BluetoothGatt?) {
        if (gatt == null) return
        runCatching { gatt.close() }
            .onFailure { Log.w("BluetoothBoardManager", "Could not close the GATT client", it) }
    }
    
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()
    
    private val _scannedDevices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedDevice>> = _scannedDevices.asStateFlow()
    
    private val _lastMove = MutableStateFlow<String?>(null)

    /**
     * True while a connected board reads tags and has not been shown its pieces; see
     * [BoardMoveTracker.needsCalibration]. The cable and the paired boards said so and this one did
     * not: a Certabo over Bluetooth LE, connected mid-game, read "Connected" and gave no move, with
     * nothing on screen to say why.
     */
    private val _needsCalibration = MutableStateFlow(false)
    val needsCalibration: StateFlow<Boolean> = _needsCalibration.asStateFlow()
    val lastMove: StateFlow<String?> = _lastMove.asStateFlow()

    private var activeGatt: BluetoothGatt? = null
    private var _onMoveReceivedCallback: ((String) -> Unit)? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            // Reading the name needs BLUETOOTH_CONNECT from API 31, and this arrives on a callback
            // thread on a scan that started while the permission was still held -- so revoking it
            // mid-scan reached an uncaught SecurityException here. Every other callback in this
            // class already answers for that window, two of them with an explicit
            // hasConnectPermission() check; this was the one left. A board whose name cannot be
            // read is simply not offered, which is what the null case below already does.
            val name = runCatching { device.name }.getOrNull()
            if (name != null) {
                val existing = _scannedDevices.value.find { it.device.address == device.address }
                if (existing == null) {
                    _scannedDevices.value = _scannedDevices.value + ScannedDevice(device, result.rssi)
                } else {
                    // Update RSSI if it changed significantly
                    if (kotlin.math.abs(existing.rssi - result.rssi) > 5) {
                        _scannedDevices.value = _scannedDevices.value.map {
                            if (it.device.address == device.address) it.copy(rssi = result.rssi) else it
                        }
                    }
                }
            }
        }

        // A scan Android refuses says so here and nowhere else: startScan returns nothing. The
        // usual refusal is its limit of five starts in thirty seconds, reached by pressing Refresh
        // a few times. Unheard, it left "Scanning" turning for the full half minute, then "none
        // found" beside a board in range.
        override fun onScanFailed(errorCode: Int) {
            Log.w("BluetoothBoardManager", "BLE scan failed: $errorCode")
            // A scan already running with this callback is a scan running: nothing to report.
            if (errorCode == SCAN_FAILED_ALREADY_STARTED) return
            mainHandler.post {
                mainHandler.removeCallbacks(scanTimeout)
                if (_connectionState.value is ConnectionState.Scanning) {
                    _connectionState.value = ConnectionState.Error(BoardError.SCAN_FAILED)
                }
            }
        }
    }

    /**
     * Every callback is handed to the main thread before it does anything.
     *
     * The comment on [mainHandler] said they arrived there, and everything here was written for it:
     * the queue, [operationInFlight], the protocol, the move tracker, and the call into the clock.
     * That is true of the API 37 route alone, which passes the main executor. The route every device
     * takes today, connectGatt without a handler, calls back on a Binder thread -- so the timeout
     * on the main thread and a completion on that one could both start an operation, two went out
     * at once and the radio dropped one, an acknowledgement among them; and each move from the board
     * pressed the clock from off the main thread, racing its own tick. USB and Bluetooth serial
     * already moved to the main thread before passing a move on. A payload is copied before the hop,
     * since the characteristic it was read from may be reused for the next one.
     */
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post { connectionStateChanged(gatt, status, newState) }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            mainHandler.post { servicesDiscovered(gatt, status) }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mainHandler.post { mtuChanged(gatt, mtu, status) }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            // Failures are not fatal in raw-capture mode: a board may expose characteristics it will
            // not actually let us subscribe to, and the others still work.
            // The connection in hand alone: a completion arriving late from one let go ended the
            // operation in flight on the next, and two went out together -- what the queue is for.
            mainHandler.post { if (gatt === activeGatt) operationFinished() }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) Log.w("BluetoothBoardManager", "The board refused a write, status $status")
            mainHandler.post {
                if (gatt !== activeGatt) return@post
                // Taken by the phone, refused by the board: the log had it down as sent and nothing
                // after, which reads as a board that was asked and kept silent. The same bytes
                // again, marked as not having got there.
                val refused = writeInFlight.takeIf { status != BluetoothGatt.GATT_SUCCESS }
                writeInFlight = null
                refused?.let { frameLog?.record(BoardFrameLog.Direction.NOT_SENT, "BLE", protocol.name, it) }
                operationFinished()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val copy = characteristic.value?.copyOf()
            mainHandler.post { handlePayload(gatt, copy) }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            val copy = value.copyOf()
            mainHandler.post { handlePayload(gatt, copy) }
        }
    }

    private fun connectionStateChanged(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            // One let go before it had connected, and connecting all the same: closed, and nothing
            // said of it. Every later step has this guard; without it here the screen read
            // "Connected" under the first board's name while the second was being reached, and a
            // second that then failed went back to idle with no error, the state no longer being
            // "connecting".
            if (gatt !== activeGatt) {
                closeGattQuietly(gatt)
                return
            }
            if (!hasConnectPermission()) {
                // Bailing out used to leave this client open with nothing holding a reference
                // that could ever close it.
                if (activeGatt === gatt) activeGatt = null
                closeGattQuietly(gatt)
                _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
                return
            }
            _connectionState.value = ConnectionState.Connected(runCatching { gatt.device.name }.getOrNull() ?: "Unknown Board")
            // A larger MTU first, then the services. At the default of 23 a write carries 20 bytes,
            // and the open protocol's opening is longer -- 52 bytes for chess, some 130 for
            // draughts -- which the stack can only send as a long write, one many boards built on
            // small modules refuse: the game never began. A board that does not answer the request
            // is not waited on for long.
            mtu = DEFAULT_MTU
            servicesRequested = false
            val requested = runCatching { gatt.requestMtu(REQUESTED_MTU) }.getOrDefault(false)
            if (requested) mainHandler.postDelayed(mtuFallback, MTU_TIMEOUT_MS) else discoverServices(gatt)
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            // A connection already let go of, whose farewell arrives late: disconnect() closed it,
            // and it says nothing of the one that took its place. It set the state to disconnected
            // over a board that was connected. One that failed before it connected is still the
            // active one, and goes on below.
            if (gatt !== activeGatt) return
            mainHandler.removeCallbacks(mtuFallback)
            // An attempt that never connected says so. It went back to Idle as quietly as a board
            // switched off mid-game: the button's spinner stopped, and nothing said the board was
            // out of range or refused -- status 133, Android's catch-all, being the usual answer.
            val failedToConnect = status != BluetoothGatt.GATT_SUCCESS && _connectionState.value is ConnectionState.Connecting
            // Android hands out a fixed number of GATT clients and only close() gives one back.
            // A board that goes out of range or is switched off arrives here, and without this
            // the client is kept forever: a handful of those and no further connection succeeds
            // at all, in this app or any other, until it is restarted.
            //
            // Only when we did not close it ourselves. disconnect() clears activeGatt after
            // closing, so this comparison is what tells an unsolicited drop from a deliberate
            // one and keeps the object from being closed twice.
            if (activeGatt === gatt) {
                closeGattQuietly(gatt)
                activeGatt = null
                clearGattQueue()
            }
            _connectionState.value = if (failedToConnect) ConnectionState.Error(BoardError.NO_CONNECTION) else ConnectionState.Idle
        }
    }

    private fun mtuChanged(gatt: BluetoothGatt, newMtu: Int, status: Int) {
        // The answer of a connection let go says nothing of the one in hand.
        if (gatt !== activeGatt) return
        if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
        mainHandler.removeCallbacks(mtuFallback)
        discoverServices(gatt)
    }

    /** Once per connection, whichever comes first: the MTU's answer or its fallback. */
    private fun discoverServices(gatt: BluetoothGatt) {
        if (servicesRequested || activeGatt !== gatt) return
        servicesRequested = true
        if (runCatching { gatt.discoverServices() }.getOrDefault(false) != true) {
            failConnected(BoardError.NO_SERVICES)
        }
    }

    /**
     * Reports a failure on a link that is up, and lets the link go. These set the error alone: the
     * phone stayed connected to a board that accepts one client, with a GATT client held, and the
     * screen offers Disconnect only when connected, so nothing could end it short of another connect.
     */
    private fun failConnected(reason: BoardError) {
        disconnect()
        _connectionState.value = ConnectionState.Error(reason)
    }

    private fun servicesDiscovered(gatt: BluetoothGatt, status: Int) {
        // Board A's services, arriving once board B has been tapped, queued A's characteristics and
        // B's opening against B's connection.
        if (gatt !== activeGatt) return
        if (!hasConnectPermission()) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failConnected(BoardError.NO_SERVICES)
            return
        }

        // A service the board exposes is a fact; its advertised name is a guess. So if any make
        // names a service and this board has it, that make wins over whatever the name suggested.
        BoardProtocols.forAdvertisedServices(gatt.services.map { it.uuid })?.let { byService ->
            if (byService !== protocol) {
                protocol = byService
                _needsCalibration.value = protocol.needsPieceCalibration && moveTracker.needsCalibration
                assembler = protocol.framing?.let { StreamAssembler(it) }
            }
        }

        val services = protocol.ble?.serviceUuid
            ?.let { listOfNotNull(gatt.getService(it)) }
            ?: gatt.services
        val characteristics = services
            .flatMap { it.characteristics }
            .filter { protocol.ble?.notifyCharacteristicUuid == null || it.uuid == protocol.ble?.notifyCharacteristicUuid }
            .filter { it.properties and NOTIFY_OR_INDICATE != 0 }

        if (characteristics.isEmpty()) {
            failConnected(BoardError.NOTHING_TO_HEAR)
            return
        }

        clearGattQueue()
        characteristics.forEach { gattQueue += GattOperation.Subscribe(it) }
        // Queued behind the subscriptions on purpose: a board asked to report before it has
        // been subscribed to would answer into a void.
        protocol.initCommandsFor(gameType).forEach { gattQueue += writesOf(it) }
        runNextOperation()
    }

    /**
     * [bytes] as writes the link can carry each in one: no longer than the MTU allows, in order.
     * Short messages -- every acknowledgement, every vendor make's command -- stay one write.
     */
    private fun writesOf(bytes: ByteArray): List<GattOperation.Write> {
        // Whole, where a write is a command: longer than the link carries in one, it goes as a long
        // write, which some small modules refuse -- and cut to fit it was three commands, none of
        // them the one meant, on every board. See the MTU asked for on connecting.
        if (protocol.writesAreCommands) return listOf(GattOperation.Write(bytes))
        val size = (mtu - ATT_HEADER_BYTES).coerceAtLeast(1)
        return (bytes.indices step size).map { GattOperation.Write(bytes.copyOfRange(it, minOf(it + size, bytes.size))) }
    }

    private fun handlePayload(gatt: BluetoothGatt, payload: ByteArray?) {
        // The board connected now, not the one before it: its last notification could still be on
        // its way here when the next connection had taken its place, and was decoded as the new
        // board's, into the new board's position.
        if (gatt !== activeGatt) return
        val bytes = payload?.take(MAX_CHARACTERISTIC_BYTES)?.toByteArray() ?: return
        frameLog?.record(BoardFrameLog.Direction.FROM_BOARD, "BLE", protocol.name, bytes)
        val payloads = assembler?.offer(bytes) ?: listOf(bytes)
        payloads.forEach { message ->
            // Answer before acting on it: a board waiting for an acknowledgement sends nothing more
            // until it arrives, so a slow reply costs the next move, not just this one.
            protocol.replyTo(message)?.let { reply -> writesOf(reply).forEach { enqueue(it) } }
            val report = protocol.decode(message)
            if (report is BoardReport.Raw) _lastMove.value = report.hex
            moveTracker.onReport(report).forEach { move ->
                _lastMove.value = move
                _onMoveReceivedCallback?.invoke(move)
            }
            _needsCalibration.value = protocol.needsPieceCalibration && moveTracker.needsCalibration
        }
    }

    /**
     * One acknowledgement is queued per message a board sends, and each operation ahead of it can
     * take up to [GATT_OPERATION_TIMEOUT_MS] to clear. A board notifying faster than the radio can
     * answer therefore grows this queue for as long as it stays connected.
     *
     * Dropping the newest rather than the oldest is deliberate: what is already queued is what the
     * board has been waiting on longest, and a queue this deep means the acknowledgements have
     * stopped being useful anyway.
     */
    private fun enqueue(operation: GattOperation) {
        if (gattQueue.size >= MAX_QUEUED_GATT_OPERATIONS) {
            Log.w("BluetoothBoardManager", "GATT queue full, dropping an operation")
            return
        }
        gattQueue += operation
        if (!operationInFlight) runNextOperation()
    }

    private fun operationFinished() {
        mainHandler.removeCallbacks(operationTimeout)
        timedOutOnce = false
        operationInFlight = false
        runNextOperation()
    }

    /**
     * Forgets everything queued, in flight, and waited on.
     *
     * The pending timeout has to go with the queue: left scheduled, it would fire later against a
     * connection that no longer exists and drain a queue nobody asked for.
     */
    private fun clearGattQueue() {
        mainHandler.removeCallbacks(operationTimeout)
        timedOutOnce = false
        gattQueue.clear()
        operationInFlight = false
    }

    /**
     * Issues queued operations until one is accepted, or the queue empties.
     *
     * A loop rather than recursion: an operation the stack refuses returns immediately and never
     * calls back, and a board that refuses many in a row would otherwise pile up stack frames for
     * each one.
     */
    private fun runNextOperation() {
        if (!hasConnectPermission()) return
        val gatt = activeGatt ?: return

        while (!operationInFlight) {
            val operation = gattQueue.removeFirstOrNull() ?: return
            operationInFlight = when (operation) {
                is GattOperation.Subscribe -> subscribe(gatt, operation.characteristic)
                is GattOperation.Write -> write(gatt, operation.bytes)
            }
            if (operationInFlight) {
                mainHandler.postDelayed(operationTimeout, GATT_OPERATION_TIMEOUT_MS)
            }
        }
    }

    /**
     * Returns whether the operation was accepted and a callback should be expected.
     *
     * These two were the only GATT calls in this file that were neither behind a permission check
     * nor inside a runCatching. Every entry point checks hasConnectPermission(), but that is
     * checked when the user starts something; these run later, driven by the board's own callbacks
     * on a connection that is already open. Revoking Bluetooth from the system settings while a
     * board is connected is enough for the next frame to reach an uncaught SecurityException --
     * which is a crash, from a background thread, in a feature nobody was touching. The whole file
     * is written around that revocation window; these two had been missed.
     *
     * Returning false is already the "refused, expect no callback" answer that runNextOperation
     * handles, so a refusal costs the queue nothing.
     */
    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean = runCatching {
        gatt.setCharacteristicNotification(characteristic, true)
        // setCharacteristicNotification only routes callbacks locally; the board is not told
        // anything until its CCCD is written, and it is that write which is the GATT operation.
        val cccd = characteristic.getDescriptor(CCCD_UUID) ?: return@runCatching false

        val enable = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(cccd, enable) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { cccd.value = enable; gatt.writeDescriptor(cccd) }
        }
    }.getOrElse {
        Log.w("BluetoothBoardManager", "Could not subscribe to the board's notifications", it)
        false
    }

    /** Returns whether the operation was accepted and a callback should be expected. */
    private fun write(gatt: BluetoothGatt, bytes: ByteArray): Boolean {
        // Written down whichever way it ends: a write given up before it was made -- no such
        // characteristic, a permission taken back -- left no line at all, and the log read as if
        // the board had never been asked.
        val accepted = runCatching { writeNow(gatt, bytes) }.getOrElse {
            Log.w("BluetoothBoardManager", "Could not write to the board", it)
            false
        }
        frameLog?.record(
            if (accepted) BoardFrameLog.Direction.TO_BOARD else BoardFrameLog.Direction.NOT_SENT, "BLE", protocol.name, bytes
        )
        writeInFlight = bytes.takeIf { accepted }
        return accepted
    }

    /** The write the board has yet to answer, for the log should it refuse; see onCharacteristicWrite. */
    private var writeInFlight: ByteArray? = null

    private fun writeNow(gatt: BluetoothGatt, bytes: ByteArray): Boolean {
        val uuid = protocol.ble?.writeCharacteristicUuid ?: return false
        val characteristic = gatt.services.flatMap { it.characteristics }.firstOrNull { it.uuid == uuid } ?: return false
        // The characteristic's own way of being written: forced to a write with response, a board
        // that takes writes without one refused every command on Android 13 and after, and took
        // them on Android 12. Except for what does not fit one write: without a response Android
        // cuts it to the link's size and says nothing, so it goes with one where the board takes
        // that -- a long write -- and is not sent at all where it does not.
        val fits = bytes.size <= mtu - ATT_HEADER_BYTES
        val takesResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        if (!fits && !takesResponse) return false
        val type = if (fits) characteristic.writeType else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, bytes, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { characteristic.writeType = type; characteristic.value = bytes; gatt.writeCharacteristic(characteristic) }
        }
    }

    fun startScan() {
        if (adapter == null) {
            _connectionState.value = ConnectionState.Error(BoardError.NO_BLUETOOTH)
            return
        }
        if (!adapter.isEnabled) {
            _connectionState.value = ConnectionState.Error(BoardError.BLUETOOTH_OFF)
            return
        }
        if (!hasScanPermission()) {
            _connectionState.value = ConnectionState.Error(BoardError.SCAN_PERMISSION)
            return
        }
        // Up to Android 11 a BLE scan needs location turned on as well as the permission. With it
        // off the scan starts, finds nothing and says nothing: "none found" beside a board in range.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !isLocationOn()) {
            // The screen scans each time it opens, which can be with a board already connected.
            if (activeGatt == null) {
                _connectionState.value = ConnectionState.Error(BoardError.LOCATION_OFF)
            }
            return
        }
        _scannedDevices.value = emptyList()
        // The permission can go away between the check above and this call, and the scanner answers
        // that with a SecurityException rather than a return value. Setting Scanning only once the
        // scan is actually running keeps the screen from waiting forever on one that never started.
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            // No scanner is what the adapter gives while Bluetooth is turning off or on.
            _connectionState.value = ConnectionState.Error(BoardError.BLUETOOTH_OFF)
            return
        }
        // The one before, if it is still running: a second start with the same callback is refused.
        runCatching { scanner.stopScan(scanCallback) }
        val started = runCatching { scanner.startScan(scanCallback) }
        if (started.isFailure) {
            Log.w("BluetoothBoardManager", "Could not start the BLE scan", started.exceptionOrNull())
            _connectionState.value = ConnectionState.Error(BoardError.SCAN_PERMISSION)
            return
        }
        _connectionState.value = ConnectionState.Scanning
        // A BLE scan does not stop by itself, and one left running keeps the radio busy and drains
        // the battery for as long as the app is open. Boards in range announce themselves within a
        // few seconds; half a minute is generous, and the button offers another go.
        mainHandler.removeCallbacks(scanTimeout)
        mainHandler.postDelayed(scanTimeout, SCAN_TIMEOUT_MS)
    }

    private fun isLocationOn(): Boolean =
        (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
            ?.let { LocationManagerCompat.isLocationEnabled(it) } ?: true

    fun stopScan() {
        mainHandler.removeCallbacks(scanTimeout)
        // Not gated on the permission any more: returning early left the state stuck on Scanning
        // when a revocation was exactly the thing that had ended the scan.
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        if (_connectionState.value is ConnectionState.Scanning) {
            _connectionState.value = ConnectionState.Idle
        }
    }

    fun connect(device: BluetoothDevice, gameType: GameType, onMoveReceived: (String) -> Unit) {
        this.gameType = gameType
        if (!hasConnectPermission()) {
            _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
            return
        }
        // Tapping a second board without leaving the first used to overwrite activeGatt and lose
        // the old client for good. Nothing here is a no-op when there is nothing to close.
        disconnect()
        _connectionState.value = ConnectionState.Connecting
        _onMoveReceivedCallback = onMoveReceived
        // By name for now; the services found on connecting can still overrule it.
        protocol = BoardProtocols.forBleDeviceName(device.name, gameType)
        assembler = protocol.framing?.let { StreamAssembler(it) }
        moveTracker.reset()
        _needsCalibration.value = protocol.needsPieceCalibration
        clearGattQueue()

        // Same revocation window as the scan, and the same reason to report it: without this the
        // screen would sit on Connecting with nothing connecting.
        val opened = runCatching { openGatt(device) }
        activeGatt = opened.getOrNull()
        if (activeGatt == null) {
            Log.w("BluetoothBoardManager", "Could not open a GATT connection", opened.exceptionOrNull())
            _onMoveReceivedCallback = null
            _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
        }
    }

    /**
     * Opens the GATT client, by whichever route the device running us actually has.
     *
     * `BluetoothGattConnectionSettings` and the `connectGatt` overload that takes it were both added
     * in API 37, and this module builds against 37 but ships to minSdk 24 -- so the settings-based
     * call resolved at compile time and threw `NoClassDefFoundError` on every device below 37, which
     * today is every device. Splitting the new call into its own `@RequiresApi` method keeps the
     * class off the verification path on the old branch rather than merely off the execution path.
     */
    private fun openGatt(device: BluetoothDevice): BluetoothGatt? =
        if (Build.VERSION.SDK_INT >= 37) {
            openGattWithConnectionSettings(device)
        } else {
            // Deprecated in favour of the API 37 call above, which is the branch this device does
            // not have. Deprecated is the whole point of the fallback.
            @Suppress("DEPRECATION")
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }

    @RequiresApi(37)
    private fun openGattWithConnectionSettings(device: BluetoothDevice): BluetoothGatt? {
        val connectionSettings = BluetoothGattConnectionSettings.Builder()
            .setTransport(BluetoothDevice.TRANSPORT_LE)
            .setAutoConnectEnabled(false)
            .build()
        return device.connectGatt(connectionSettings, ContextCompat.getMainExecutor(context), gattCallback)
    }

    /**
     * Puts a failed attempt behind us, so the screen stops reporting it.
     *
     * Only an error is cleared: a scan or a live connection must survive this untouched. Without
     * it, a failure -- "Bluetooth is disabled" being the usual one -- stays on screen after the user
     * has gone and fixed exactly what it asked for.
     */
    fun clearError() {
        if (_connectionState.value is ConnectionState.Error) _connectionState.value = ConnectionState.Idle
    }

    fun disconnect() {
        // The search goes with the board. Letting go of Bluetooth is how the screen makes room for a
        // board on another transport -- USB, a paired serial one -- and the scan it had started on
        // opening ran on behind that board, the radio busy for up to half a minute for nothing.
        stopScan()
        val gatt = activeGatt
        activeGatt = null
        if (gatt != null) {
            runCatching { gatt.disconnect() }
            closeGattQuietly(gatt)
        }
        clearGattQueue()
        mainHandler.removeCallbacks(mtuFallback)
        // The callback holds the view model; there is no reason to keep it once the board it was
        // given for has gone.
        _onMoveReceivedCallback = null
        _needsCalibration.value = false
        _connectionState.value = ConnectionState.Idle
    }
}
