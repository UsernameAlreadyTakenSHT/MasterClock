package com.masterclock.app.logic

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * A board reached over Bluetooth Classic, as a virtual serial port.
 *
 * The third transport, and it exists for one make: DGT's Bluetooth e-Boards are not BLE
 * peripherals. They present a Serial Port Profile, which Windows shows as a COM port and Android
 * reaches through an RFCOMM socket -- so [BluetoothBoardManager] and its GATT services cannot see
 * them at all. DGT stopped selling them, but a board that is no longer made is still a board
 * someone owns.
 *
 * What arrives here is the same byte protocol as over USB, framing included, which is why this is
 * only a transport: [BoardProtocol] needs nothing new for it.
 *
 * There is no scanning. An SPP board is paired once in the system's Bluetooth settings and shows up
 * here afterwards; discovering an unpaired one would not help, since pairing cannot be completed
 * from inside an app anyway.
 */
// Same as BluetoothBoardManager: every entry point checks hasConnectPermission() and openAndRead
// catches SecurityException outright, but neither shape is one lint recognises, so it reports each
// Bluetooth call in the class. The two inline @Suppress("MissingPermission") this file already
// carried were the same admission, made twice.
@SuppressLint("MissingPermission")
class BluetoothSerialBoardManager(private val context: Context) {

    private companion object {
        /** The well-known Serial Port Profile service. Every SPP device answers on it. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val READ_BUFFER_BYTES = 256
    }

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<BoardCandidate>>(emptyList())
    val pairedDevices: StateFlow<List<BoardCandidate>> = _pairedDevices.asStateFlow()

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
    // Written from the IO thread that opens it and read from the main thread that closes it, so the
    // identity check above needs this to be seeing the same value both sides.
    @Volatile
    private var socket: BluetoothSocket? = null

    /**
     * The socket still connecting, which is the only way to stop it: connect() blocks for seconds and
     * cancelling a coroutine cannot interrupt it, but closing the socket makes it throw. Without this
     * a second tap, or leaving the screen, could not reach an attempt in progress. It went on to open
     * a link nobody held, which kept the board busy for the life of the process.
     */
    @Volatile
    private var opening: BluetoothSocket? = null
    private var readJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun hasConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true // BLUETOOTH is an install-time permission below Android 12.
        }

    fun refreshPairedDevices() {
        if (!hasConnectPermission()) {
            _pairedDevices.value = emptyList()
            return
        }
        _pairedDevices.value = adapter?.bondedDevices.orEmpty().map { device ->
            BoardCandidate(
                id = device.address,
                label = device.name ?: device.address,
                detail = device.address,
                kind = BoardTransportKind.BLUETOOTH_SERIAL,
            )
        }
    }

    fun connect(candidateId: String, gameType: GameType, onMoveReceived: (String) -> Unit) {
        this.gameType = gameType
        if (!hasConnectPermission()) {
            _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
            return
        }
        // Said before the list of paired boards is read: with Bluetooth off that list comes back
        // empty, and a board still paired was reported as no longer being.
        val bluetooth = adapter
        if (bluetooth == null) {
            _connectionState.value = ConnectionState.Error(BoardError.NO_BLUETOOTH)
            return
        }
        if (!bluetooth.isEnabled) {
            _connectionState.value = ConnectionState.Error(BoardError.BLUETOOTH_OFF)
            return
        }
        val device = bluetooth.bondedDevices.orEmpty().firstOrNull { it.address == candidateId }
        if (device == null) {
            _connectionState.value = ConnectionState.Error(BoardError.NOT_PAIRED)
            return
        }

        // Closing the old socket is what actually stops the old loop: cancelling its job cannot
        // interrupt a thread parked in a blocking read, but closing the stream underneath it makes
        // that read throw, which is the exit it is written to take.
        disconnect()

        protocol = BoardProtocols.forDeviceName(device.name)
        // Its own for each connection, as over USB: a read loop keeps the ones it started with.
        // They were this manager's, reset here on the main thread while the loop of the connection
        // before, still inside its last read, could decode into them.
        val session = Session(protocol, protocol.framing?.let { StreamAssembler(it) }, BoardMoveTracker())
        _needsCalibration.value = protocol.needsPieceCalibration
        _connectionState.value = ConnectionState.Connecting

        readJob = scope.launch { openAndRead(device, session, onMoveReceived) }
    }

    /** What one connection decodes with; see [connect]. */
    private class Session(val protocol: BoardProtocol, val assembler: StreamAssembler?, val tracker: BoardMoveTracker)

    private suspend fun openAndRead(device: BluetoothDevice, session: Session, onMoveReceived: (String) -> Unit) {
        val opened = try {
            // Discovery is expensive and slows every connection attempt down while it runs; Android
            // asks for it to be stopped before opening a socket.
            adapter?.cancelDiscovery()
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        } catch (e: IOException) {
            withContext(Dispatchers.Main) {
                _connectionState.value = ConnectionState.Error(BoardError.CANNOT_OPEN)
            }
            return
        } catch (e: SecurityException) {
            withContext(Dispatchers.Main) {
                _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
            }
            return
        }

        // Closed on the way out whichever way that is. Each failed attempt left its socket open, and
        // an attempt cancelled just as it connected held the board with nothing to let it go.
        try {
            opening = opened
            try {
                opened.connect()
            } catch (e: IOException) {
                withContext(Dispatchers.Main) {
                    _connectionState.value = ConnectionState.Error(BoardError.CANNOT_OPEN)
                }
                return
            } catch (e: SecurityException) {
                withContext(Dispatchers.Main) {
                    _connectionState.value = ConnectionState.Error(BoardError.CONNECT_PERMISSION)
                }
                return
            } finally {
                if (opening === opened) opening = null
            }
            if (!currentCoroutineContext().isActive) return
            readUntilDone(device, opened, session, onMoveReceived)
        } finally {
            runCatching { opened.close() }
            if (socket === opened) socket = null
        }
    }

    private suspend fun readUntilDone(device: BluetoothDevice, opened: BluetoothSocket, session: Session, onMoveReceived: (String) -> Unit) {
        val protocol = session.protocol
        socket = opened
        withContext(Dispatchers.Main) {
            _connectionState.value = ConnectionState.Connected(device.name ?: device.address)
        }



        // Several makes report nothing until asked; DGT wants a dump before update mode.
        protocol.initCommandsFor(gameType).forEach { command ->
            val sent = runCatching { opened.outputStream.write(command); opened.outputStream.flush() }.isSuccess
            frameLog?.record(
                if (sent) BoardFrameLog.Direction.TO_BOARD else BoardFrameLog.Direction.NOT_SENT, "BT-serial", protocol.name, command
            )
        }

        val input = opened.inputStream
        val buffer = ByteArray(READ_BUFFER_BYTES)
        // Ask this coroutine whether it is still wanted, rather than looking up the field that is
        // supposed to hold it. `readJob` is assigned after launch() returns, on another thread and
        // behind no memory barrier, so a loop that started first could read null -- or the previous,
        // just-cancelled job -- and stop before its first read. The board would connect and then
        // say nothing, intermittently, which is the hardest shape of failure to chase.
        while (currentCoroutineContext().isActive) {
            val read = try {
                input.read(buffer)
            } catch (e: IOException) {
                // The board went out of range or was switched off; that is a disconnect, not a bug.
                break
            }
            if (read <= 0) break

            val chunk = buffer.copyOf(read)
            frameLog?.record(BoardFrameLog.Direction.FROM_BOARD, "BT-serial", protocol.name, chunk)
            val payloads = session.assembler?.offer(chunk) ?: listOf(chunk)
            val reports = payloads.map { protocol.decode(it) }
            reports.filterIsInstance<BoardReport.Raw>().lastOrNull()?.let { _lastMove.value = it.hex }
            val moves = reports.flatMap { session.tracker.onReport(it) }
            if (session.tracker.takeLostTrack()) protocol.positionRequest?.let { request ->
                val sent = runCatching { opened.outputStream.write(request); opened.outputStream.flush() }.isSuccess
                frameLog?.record(if (sent) BoardFrameLog.Direction.TO_BOARD else BoardFrameLog.Direction.NOT_SENT, "BT-serial", protocol.name, request)
            }
            // The hint disappears the moment the board has been shown its pieces, which is the only
            // feedback the player gets that the setup worked.
            _needsCalibration.value = protocol.needsPieceCalibration && session.tracker.needsCalibration
            if (moves.isEmpty()) continue
            withContext(Dispatchers.Main) {
                moves.forEach { move ->
                    _lastMove.value = move
                    onMoveReceived(move)
                }
            }
        }

        // End this session, and only this one; openAndRead closes the socket. Calling disconnect()
        // here would cancel
        // whatever `readJob` currently holds and close whatever `socket` currently holds -- which,
        // if the user has reconnected while this loop was winding down, is the new connection. The
        // identity check is what tells "I am the current session" from "I am its predecessor".
        withContext(Dispatchers.Main) {
            if (socket === opened) {
                socket = null
                _connectionState.value = ConnectionState.Idle
                // With the board: it stayed up after a Certabo dropped, asking for a calibration
                // of a board no longer there. disconnect() and the USB manager already cleared it.
                _needsCalibration.value = false
            }
        }
    }

    /** Clears a failed attempt without disturbing a live one. See [BluetoothBoardManager.clearError]. */
    fun clearError() {
        if (_connectionState.value is ConnectionState.Error) _connectionState.value = ConnectionState.Idle
    }

    fun disconnect() {
        readJob?.cancel()
        readJob = null
        runCatching { opening?.close() }
        opening = null
        runCatching { socket?.close() }
        socket = null
        // Belongs to the board that has just gone; keeping it would have the next connection start
        // with the previous one's answer.
        _needsCalibration.value = false
        _connectionState.value = ConnectionState.Idle
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
