package com.watchpad.phone.bluetooth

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
import com.watchpad.phone.protocol.BezelMode
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream

data class PairedDeviceInfo(
    val name: String,
    val address: String
)

sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data class Connecting(val deviceName: String) : ConnectionState()
    data class Connected(
        val deviceName: String,
        val macAddress: String,
        val activeProfile: String = "DEFAULT"
    ) : ConnectionState()

    data class Error(val message: String) : ConnectionState()
}

class BluetoothTrackpadClient(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter
    }

    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var connectionJob: Job? = null
    private var writerJob: Job? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    private val outboundQueue = Channel<String>(
        capacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<PairedDeviceInfo> {
        if (!hasBluetoothPermission()) return emptyList()
        val adapter = bluetoothAdapter ?: return emptyList()
        return runCatching {
            adapter.bondedDevices
                .orEmpty()
                .map { device ->
                    PairedDeviceInfo(
                        name = device.name?.takeIf { it.isNotBlank() } ?: device.address,
                        address = device.address
                    )
                }
                .sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun connect(macAddress: String, fallbackName: String? = null, initialBezelMode: BezelMode = BezelMode.AUTO) {
        if (!hasBluetoothPermission()) {
            _state.value = ConnectionState.Error("BT permission needed")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = ConnectionState.Error("Bluetooth is off")
            return
        }

        disconnect(resetState = false)

        connectionJob = scope.launch {
            val device: BluetoothDevice = try {
                adapter.getRemoteDevice(macAddress)
            } catch (e: IllegalArgumentException) {
                _state.value = ConnectionState.Error("Invalid MAC")
                return@launch
            }

            val label = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: fallbackName
                ?: macAddress

            _state.value = ConnectionState.Connecting(label)

            try {
                runCatching { adapter.cancelDiscovery() }
                val rfcomm = device.createRfcommSocketToServiceRecord(WatchPadProtocol.SERVICE_UUID)
                socket = rfcomm
                rfcomm.connect()
                outputStream = rfcomm.outputStream

                _state.value = ConnectionState.Connected(
                    deviceName = label,
                    macAddress = macAddress,
                    activeProfile = "DEFAULT"
                )

                // Drain stale queued messages before starting session
                while (outboundQueue.tryReceive().isSuccess) { /* discard */ }

                startWriter(rfcomm.outputStream)
                startReader(rfcomm)
                startHeartbeat()

                // Sync current bezel mode immediately
                send(WatchPadProtocol.bezelMode(initialBezelMode))
                send(WatchPadProtocol.heartbeat())
            } catch (e: IOException) {
                closeSocketQuietly()
                _state.value = ConnectionState.Error("Connect failed")
            } catch (e: SecurityException) {
                closeSocketQuietly()
                _state.value = ConnectionState.Error("BT permission denied")
            }
        }
    }

    fun send(command: String) {
        if (_state.value is ConnectionState.Connected) {
            outboundQueue.trySend(command)
        }
    }

    fun sendAll(commands: List<String>) {
        if (_state.value !is ConnectionState.Connected) return
        for (cmd in commands) {
            outboundQueue.trySend(cmd)
        }
    }

    fun disconnect(resetState: Boolean = true) {
        connectionJob?.cancel()
        writerJob?.cancel()
        readerJob?.cancel()
        heartbeatJob?.cancel()
        closeSocketQuietly()
        if (resetState) {
            _state.value = ConnectionState.Disconnected
        }
    }

    private fun startWriter(out: OutputStream) {
        writerJob?.cancel()
        writerJob = scope.launch {
            try {
                for (cmd in outboundQueue) {
                    out.write(cmd.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            } catch (_: IOException) {
                handleLinkDrop()
            }
        }
    }

    private fun startReader(rfcomm: BluetoothSocket) {
        readerJob?.cancel()
        readerJob = scope.launch {
            try {
                val reader = BufferedReader(InputStreamReader(rfcomm.inputStream, Charsets.UTF_8))
                while (isActive) {
                    val line = reader.readLine() ?: break
                    val profile = WatchPadProtocol.parseHeartbeatReply(line)
                    if (profile != null) {
                        val current = _state.value
                        if (current is ConnectionState.Connected && current.activeProfile != profile) {
                            _state.value = current.copy(activeProfile = profile)
                        }
                    }
                }
            } catch (_: IOException) {
                // Socket closed or dropped
            } finally {
                handleLinkDrop()
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _state.value is ConnectionState.Connected) {
                delay(4_000L)
                send(WatchPadProtocol.heartbeat())
            }
        }
    }

    private fun handleLinkDrop() {
        if (_state.value is ConnectionState.Connected) {
            closeSocketQuietly()
            writerJob?.cancel()
            heartbeatJob?.cancel()
            _state.value = ConnectionState.Disconnected
        }
    }

    private fun closeSocketQuietly() {
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        outputStream = null
        socket = null
    }
}
