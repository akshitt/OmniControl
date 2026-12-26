package com.watchpad.phone.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import com.watchpad.phone.protocol.WatchPadProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.sqrt

enum class MicState {
    IDLE,
    CONNECTING,
    STREAMING,
    ERROR
}

class BluetoothAudioStreamer(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _micState = MutableStateFlow(MicState.IDLE)
    val micState: StateFlow<MicState> = _micState.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter
    }

    private var streamJob: Job? = null
    @Volatile private var activeSocket: BluetoothSocket? = null
    @Volatile private var activeRecorder: AudioRecord? = null

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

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
    fun start(macAddress: String) {
        if (!hasRecordAudioPermission() || !hasBluetoothPermission()) {
            _micState.value = MicState.ERROR
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _micState.value = MicState.ERROR
            return
        }

        stop()
        _micState.value = MicState.CONNECTING
        _rmsLevel.value = 0f

        streamJob = scope.launch {
            var socket: BluetoothSocket? = null
            var recorder: AudioRecord? = null
            try {
                val device = adapter.getRemoteDevice(macAddress)
                runCatching { adapter.cancelDiscovery() }
                socket = device.createRfcommSocketToServiceRecord(WatchPadProtocol.AUDIO_SERVICE_UUID)
                activeSocket = socket
                socket.connect()

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_BYTES * 8)

                recorder = createAudioRecord(minBuf)
                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    _micState.value = MicState.ERROR
                    return@launch
                }
                activeRecorder = recorder
                recorder.startRecording()
                _micState.value = MicState.STREAMING

                val out = socket.outputStream
                val pcmBuffer = ByteArray(FRAME_BYTES)

                while (isActive) {
                    val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read > 0) {
                        out.write(pcmBuffer, 0, read)
                        _rmsLevel.value = computeNormalizedRms(pcmBuffer, read)
                    } else if (read < 0) {
                        break
                    }
                }
                runCatching { out.flush() }
            } catch (_: IOException) {
                if (_micState.value != MicState.IDLE) {
                    _micState.value = MicState.ERROR
                }
            } catch (_: SecurityException) {
                _micState.value = MicState.ERROR
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { socket?.close() }
                activeRecorder = null
                activeSocket = null
                _rmsLevel.value = 0f
                if (_micState.value != MicState.ERROR) {
                    _micState.value = MicState.IDLE
                }
            }
        }
    }

    fun stop() {
        _micState.value = MicState.IDLE
        _rmsLevel.value = 0f
        streamJob?.cancel()
        streamJob = null
        runCatching { activeRecorder?.stop() }
        runCatching { activeRecorder?.release() }
        runCatching { activeSocket?.close() }
        activeRecorder = null
        activeSocket = null
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferSizeBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            runCatching { candidate?.release() }
        }
        return null
    }

    private fun computeNormalizedRms(pcm: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 5.0f).coerceIn(0f, 1f)
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_BYTES = 640 // 20ms of 16kHz 16-bit mono PCM
    }
}
