package com.watchpad.phone

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.watchpad.phone.bluetooth.BluetoothAudioStreamer
import com.watchpad.phone.bluetooth.BluetoothTrackpadClient
import com.watchpad.phone.bluetooth.ConnectionState
import com.watchpad.phone.bluetooth.MicState
import com.watchpad.phone.data.WatchPadPrefs
import com.watchpad.phone.protocol.WatchPadProtocol
import com.watchpad.phone.ui.DevicePickerScreen
import com.watchpad.phone.ui.KeyboardScreen
import com.watchpad.phone.ui.QuickDrawerScreen
import com.watchpad.phone.ui.TrackpadScreen
import com.watchpad.phone.ui.VideoControllerScreen
import com.watchpad.phone.ui.VideoZoomScreen

private enum class PhoneScreen {
    TRACKPAD,
    KEYBOARD,
    VIDEO,
    VIDEO_ZOOM,
    QUICK_DRAWER,
    DEVICE_PICKER
}

class MainActivity : ComponentActivity() {
    private lateinit var prefs: WatchPadPrefs
    private lateinit var btClient: BluetoothTrackpadClient
    private lateinit var audioStreamer: BluetoothAudioStreamer

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prefs = WatchPadPrefs(applicationContext)
        btClient = BluetoothTrackpadClient(applicationContext)
        audioStreamer = BluetoothAudioStreamer(applicationContext)

        val amoledScheme = darkColorScheme(
            background = Color.Black,
            surface = Color(0xFF141820),
            primary = Color(0xFF38BDF8),
            onBackground = Color(0xFFF1F5F9),
            onSurface = Color(0xFFF1F5F9)
        )

        setContent {
            MaterialTheme(colorScheme = amoledScheme) {
                val connectionState by btClient.state.collectAsState()
                val micState by audioStreamer.micState.collectAsState()
                val micRmsLevel by audioStreamer.rmsLevel.collectAsState()
                var hasBtPermission by remember { mutableStateOf(btClient.hasBluetoothPermission()) }
                var pendingMicMac by remember { mutableStateOf<String?>(null) }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    val targetMac = pendingMicMac
                    pendingMicMac = null
                    if (granted && !targetMac.isNullOrBlank()) {
                        audioStreamer.start(targetMac)
                    }
                }

                var sensitivity by remember { mutableStateOf(prefs.sensitivity) }
                var bezelMode by remember { mutableStateOf(prefs.bezelMode) }
                var twoFingerTapAction by remember { mutableStateOf(prefs.twoFingerTapAction) }
                var stealthDimEnabled by remember { mutableStateOf(prefs.stealthDimEnabled) }
                var videoZoomFactor by remember { mutableFloatStateOf(1.0f) }

                var currentScreen by remember {
                    mutableStateOf(
                        if (prefs.lastDeviceMac.isNullOrBlank() || !hasBtPermission) {
                            PhoneScreen.DEVICE_PICKER
                        } else {
                            PhoneScreen.TRACKPAD
                        }
                    )
                }

                fun startMicIfReady() {
                    val mac = (connectionState as? ConnectionState.Connected)?.macAddress ?: prefs.lastDeviceMac
                    if (!mac.isNullOrBlank()) {
                        if (audioStreamer.hasRecordAudioPermission()) {
                            audioStreamer.start(mac)
                        } else {
                            pendingMicMac = mac
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    val savedMac = prefs.lastDeviceMac
                    if (!savedMac.isNullOrBlank() && hasBtPermission && connectionState is ConnectionState.Disconnected) {
                        btClient.connect(savedMac, prefs.lastDeviceName, bezelMode)
                    }
                }

                LaunchedEffect(connectionState) {
                    if (connectionState !is ConnectionState.Connected && micState != MicState.IDLE) {
                        audioStreamer.stop()
                    }
                }

                when (currentScreen) {
                    PhoneScreen.TRACKPAD -> {
                        TrackpadScreen(
                            connectionState = connectionState,
                            micState = micState,
                            micRmsLevel = micRmsLevel,
                            sensitivity = sensitivity,
                            twoFingerTapAction = twoFingerTapAction,
                            stealthDimEnabled = stealthDimEnabled,
                            onSendCommands = { btClient.sendAll(it) },
                            onOpenKeyboard = {
                                audioStreamer.stop()
                                currentScreen = PhoneScreen.KEYBOARD
                            },
                            onOpenVideo = {
                                audioStreamer.stop()
                                currentScreen = PhoneScreen.VIDEO
                            },
                            onStartMic = { startMicIfReady() },
                            onStopMic = { audioStreamer.stop() },
                            onOpenQuickDrawer = { currentScreen = PhoneScreen.QUICK_DRAWER },
                            onOpenDevicePicker = {
                                hasBtPermission = btClient.hasBluetoothPermission()
                                currentScreen = PhoneScreen.DEVICE_PICKER
                            }
                        )
                    }

                    PhoneScreen.KEYBOARD -> {
                        KeyboardScreen(
                            connectionState = connectionState,
                            micState = micState,
                            micRmsLevel = micRmsLevel,
                            sensitivity = sensitivity,
                            twoFingerTapAction = twoFingerTapAction,
                            onSendCommands = { btClient.sendAll(it) },
                            onStartMic = { startMicIfReady() },
                            onStopMic = { audioStreamer.stop() },
                            onOpenDevicePicker = {
                                hasBtPermission = btClient.hasBluetoothPermission()
                                currentScreen = PhoneScreen.DEVICE_PICKER
                            },
                            onBackToTrackpad = {
                                audioStreamer.stop()
                                currentScreen = PhoneScreen.TRACKPAD
                            }
                        )
                    }

                    PhoneScreen.VIDEO -> {
                        VideoControllerScreen(
                            stealthDimEnabled = stealthDimEnabled,
                            isZoomActive = videoZoomFactor > 1.01f,
                            onSendCommands = { btClient.sendAll(it) },
                            onOpenZoomScreen = { currentScreen = PhoneScreen.VIDEO_ZOOM },
                            onBackToTrackpad = { currentScreen = PhoneScreen.TRACKPAD }
                        )
                    }

                    PhoneScreen.VIDEO_ZOOM -> {
                        VideoZoomScreen(
                            initialZoomFactor = videoZoomFactor,
                            onZoomFactorChanged = { videoZoomFactor = it },
                            onSendCommands = { btClient.sendAll(it) },
                            onBack = { currentScreen = PhoneScreen.VIDEO }
                        )
                    }

                    PhoneScreen.QUICK_DRAWER -> {
                        QuickDrawerScreen(
                            sensitivity = sensitivity,
                            bezelMode = bezelMode,
                            twoFingerTapAction = twoFingerTapAction,
                            stealthDimEnabled = stealthDimEnabled,
                            onCycleSensitivity = {
                                sensitivity = sensitivity.next()
                                prefs.sensitivity = sensitivity
                            },
                            onCycleBezelMode = {
                                bezelMode = bezelMode.next()
                                prefs.bezelMode = bezelMode
                                btClient.send(WatchPadProtocol.bezelMode(bezelMode))
                            },
                            onToggleTwoFingerTap = {
                                twoFingerTapAction = twoFingerTapAction.next()
                                prefs.twoFingerTapAction = twoFingerTapAction
                            },
                            onToggleStealthDim = {
                                stealthDimEnabled = !stealthDimEnabled
                                prefs.stealthDimEnabled = stealthDimEnabled
                            },
                            onDisconnectSwitchPc = {
                                audioStreamer.stop()
                                btClient.disconnect()
                                hasBtPermission = btClient.hasBluetoothPermission()
                                currentScreen = PhoneScreen.DEVICE_PICKER
                            },
                            onBackToPad = { currentScreen = PhoneScreen.TRACKPAD }
                        )
                    }

                    PhoneScreen.DEVICE_PICKER -> {
                        DevicePickerScreen(
                            hasPermission = hasBtPermission,
                            connectionState = connectionState,
                            lastDeviceName = prefs.lastDeviceName,
                            lastDeviceMac = prefs.lastDeviceMac,
                            loadPairedDevices = { btClient.getPairedDevices() },
                            onPermissionResult = { hasBtPermission = it },
                            onSelectDevice = { name, mac ->
                                prefs.lastDeviceName = name
                                prefs.lastDeviceMac = mac
                                btClient.connect(mac, name, bezelMode)
                                currentScreen = PhoneScreen.TRACKPAD
                            },
                            onBackToPad = { currentScreen = PhoneScreen.TRACKPAD }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        audioStreamer.stop()
        btClient.disconnect()
    }
}
