package com.watchpad.wear

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.material.MaterialTheme
import com.watchpad.wear.bluetooth.BluetoothAudioStreamer
import com.watchpad.wear.bluetooth.BluetoothTrackpadClient
import com.watchpad.wear.bluetooth.ConnectionState
import com.watchpad.wear.bluetooth.MicState
import com.watchpad.wear.data.WatchPadPrefs
import com.watchpad.wear.protocol.WatchPadProtocol
import com.watchpad.wear.ui.DevicePickerScreen
import com.watchpad.wear.ui.KeyboardScreen
import com.watchpad.wear.ui.QuickDrawerScreen
import com.watchpad.wear.ui.TrackpadScreen
import com.watchpad.wear.ui.VideoControllerScreen
import com.watchpad.wear.ui.VideoZoomScreen

private enum class WatchPadScreen {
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
        super.onCreate(savedInstanceState)
        prefs = WatchPadPrefs(applicationContext)
        btClient = BluetoothTrackpadClient(applicationContext)
        audioStreamer = BluetoothAudioStreamer(applicationContext)

        setContent {
            MaterialTheme {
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
                val showRightClickPill = remember { prefs.showRightClickPill }

                var currentScreen by remember {
                    mutableStateOf(
                        if (prefs.lastDeviceMac.isNullOrBlank() || !hasBtPermission) {
                            WatchPadScreen.DEVICE_PICKER
                        } else {
                            WatchPadScreen.TRACKPAD
                        }
                    )
                }

                // Auto-reconnect on launch if a previous PC MAC is saved and permission is granted
                LaunchedEffect(Unit) {
                    val savedMac = prefs.lastDeviceMac
                    if (!savedMac.isNullOrBlank() && hasBtPermission && connectionState is ConnectionState.Disconnected) {
                        btClient.connect(
                            macAddress = savedMac,
                            fallbackName = prefs.lastDeviceName,
                            initialBezelMode = bezelMode
                        )
                    }
                }

                // Auto-stop mic stream if Bluetooth connection drops
                LaunchedEffect(connectionState) {
                    if (connectionState !is ConnectionState.Connected && micState != MicState.IDLE) {
                        audioStreamer.stop()
                    }
                }

                when (currentScreen) {
                    WatchPadScreen.TRACKPAD -> {
                        TrackpadScreen(
                            connectionState = connectionState,
                            micState = micState,
                            sensitivity = sensitivity,
                            twoFingerTapAction = twoFingerTapAction,
                            stealthDimEnabled = stealthDimEnabled,
                            onSendCommands = { cmds -> btClient.sendAll(cmds) },
                            onOpenKeyboard = {
                                audioStreamer.stop()
                                currentScreen = WatchPadScreen.KEYBOARD
                            },
                            onOpenVideo = {
                                audioStreamer.stop()
                                currentScreen = WatchPadScreen.VIDEO
                            },
                            onOpenQuickDrawer = { currentScreen = WatchPadScreen.QUICK_DRAWER },
                            onOpenDevicePicker = {
                                hasBtPermission = btClient.hasBluetoothPermission()
                                currentScreen = WatchPadScreen.DEVICE_PICKER
                            }
                        )
                    }

                    WatchPadScreen.KEYBOARD -> {
                        KeyboardScreen(
                            connectionState = connectionState,
                            micState = micState,
                            micRmsLevel = micRmsLevel,
                            onSendCommands = { cmds -> btClient.sendAll(cmds) },
                            onStartMic = {
                                val mac = (connectionState as? ConnectionState.Connected)?.macAddress
                                    ?: prefs.lastDeviceMac
                                if (!mac.isNullOrBlank()) {
                                    if (audioStreamer.hasRecordAudioPermission()) {
                                        audioStreamer.start(mac)
                                    } else {
                                        pendingMicMac = mac
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            onStopMic = { audioStreamer.stop() },
                            onOpenDevicePicker = {
                                hasBtPermission = btClient.hasBluetoothPermission()
                                currentScreen = WatchPadScreen.DEVICE_PICKER
                            },
                            onBackToTrackpad = {
                                audioStreamer.stop()
                                currentScreen = WatchPadScreen.TRACKPAD
                            }
                        )
                    }

                    WatchPadScreen.VIDEO -> {
                        VideoControllerScreen(
                            stealthDimEnabled = stealthDimEnabled,
                            isZoomActive = videoZoomFactor > 1.005f,
                            onOpenZoomScreen = { currentScreen = WatchPadScreen.VIDEO_ZOOM },
                            onSendCommands = { cmds -> btClient.sendAll(cmds) },
                            onBackToTrackpad = { currentScreen = WatchPadScreen.TRACKPAD }
                        )
                    }

                    WatchPadScreen.VIDEO_ZOOM -> {
                        VideoZoomScreen(
                            initialZoomFactor = videoZoomFactor,
                            onZoomFactorChanged = { factor -> videoZoomFactor = factor },
                            onSendCommands = { cmds -> btClient.sendAll(cmds) },
                            onBack = { currentScreen = WatchPadScreen.VIDEO }
                        )
                    }

                    WatchPadScreen.QUICK_DRAWER -> {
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
                                currentScreen = WatchPadScreen.DEVICE_PICKER
                            },
                            onBackToPad = { currentScreen = WatchPadScreen.TRACKPAD }
                        )
                    }

                    WatchPadScreen.DEVICE_PICKER -> {
                        DevicePickerScreen(
                            hasPermission = hasBtPermission,
                            connectionState = connectionState,
                            lastDeviceName = prefs.lastDeviceName,
                            lastDeviceMac = prefs.lastDeviceMac,
                            loadPairedDevices = { btClient.getPairedDevices() },
                            onPermissionResult = { granted -> hasBtPermission = granted },
                            onSelectDevice = { name, mac ->
                                prefs.lastDeviceName = name
                                prefs.lastDeviceMac = mac
                                btClient.connect(
                                    macAddress = mac,
                                    fallbackName = name,
                                    initialBezelMode = bezelMode
                                )
                                currentScreen = WatchPadScreen.TRACKPAD
                            },
                            onBackToPad = { currentScreen = WatchPadScreen.TRACKPAD }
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
