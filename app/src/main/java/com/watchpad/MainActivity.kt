package com.watchpad

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class MainActivity : ComponentActivity() {

    companion object {
        private const val PREFS_NAME = "watchpad_prefs"
        private const val KEY_LAST_HOST = "last_host_address"

        // Settings Keys
        private const val KEY_CURSOR_SPEED = "cursor_speed"
        private const val KEY_SCROLL_SPEED = "scroll_speed"
        private const val KEY_PINCH_SENSITIVITY = "pinch_sensitivity"
        private const val KEY_ZOOM_MODE = "zoom_mode"
        private const val KEY_NATURAL_SCROLL = "natural_scroll"
        private const val KEY_THREE_FINGER_ACTION = "three_finger_action"
        private const val KEY_TWO_FINGER_FALLBACK = "two_finger_fallback"
        private const val KEY_HAPTICS = "haptics_enabled"

        // Mouse HID Report Descriptor (Report ID 1, 57 bytes)
        // Payload: [buttons, dx, dy, wheel, pan] (5 bytes)
        private val MOUSE_DESCRIPTOR = byteArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
            0x09, 0x01, 0xA1.toByte(), 0x00, 0x05, 0x09, 0x19, 0x01,
            0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03,
            0x75, 0x01, 0x81.toByte(), 0x02, 0x95.toByte(), 0x01, 0x75, 0x05,
            0x81.toByte(), 0x03, 0x05, 0x01, 0x09, 0x30, 0x09, 0x31,
            0x09, 0x38, 0x15, 0x81.toByte(), 0x25, 0x7F, 0x75, 0x08,
            0x95.toByte(), 0x03, 0x81.toByte(), 0x06, 0x05, 0x0C, 0x0A, 0x38,
            0x02, 0x95.toByte(), 0x01, 0x81.toByte(), 0x06, 0xC0.toByte(), 0xC0.toByte()
        )

        // Keyboard HID Report Descriptor (Report ID 2, 47 bytes)
        // Payload: [modifiers, 0, key1..key6] (8 bytes)
        private val KEYBOARD_DESCRIPTOR = byteArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x02,
            0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(), 0x15, 0x00,
            0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x03, 0x95.toByte(), 0x06,
            0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
            0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00, 0xC0.toByte()
        )

        private val COMPOSITE_DESCRIPTOR = MOUSE_DESCRIPTOR + KEYBOARD_DESCRIPTOR
    }

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var hidDevice: BluetoothHidDevice? = null
    private var connectedDevice: BluetoothDevice? = null

    // App Screens
    enum class Screen {
        Trackpad,
        Hosts,
        Settings
    }

    // Default directly to Trackpad
    private var currentScreen by mutableStateOf(Screen.Trackpad)
    private var statusText by mutableStateOf("Initializing...")
    private var isRegisteredState by mutableStateOf(false)
    private var isConnectedState by mutableStateOf(false)
    private var connectedDeviceName by mutableStateOf("")
    private var lastHostAddress by mutableStateOf<String?>(null)
    private var hasPermissionsState by mutableStateOf(false)

    // Observable Bonded Devices List
    val bondedDevicesList = mutableStateListOf<BluetoothDevice>()

    // Settings States
    private var cursorSpeed by mutableFloatStateOf(1.2f)
    private var scrollSpeed by mutableFloatStateOf(1.0f)
    private var pinchSensitivity by mutableIntStateOf(30)
    private var zoomMode by mutableStateOf("A") // "A" or "B"
    private var naturalScroll by mutableStateOf(true)
    private var threeFingerAction by mutableStateOf("NAV") // "NAV" (Alt+Left/Right) or "TAB" (Ctrl+Tab)
    private var twoFingerFallback by mutableStateOf(false)
    private var hapticsEnabled by mutableStateOf(true)

    // Throttling Movement Dispatcher (~80 Hz)
    private val movementLock = Any()
    private var accumulatedDx = 0f
    private var accumulatedDy = 0f
    private var pendingWheel = 0
    private var pendingPan = 0
    private var currentMouseButton: Byte = 0
    private var buttonChanged = false

    // Zoom Ctrl Auto-Release Job
    private var ctrlReleaseJob: Job? = null
    private var isCtrlHeld = false

    // Sender Loop Job
    private var senderJob: Job? = null

    private val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_SCAN
        )
    } else {
        arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN
        )
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        hasPermissionsState = allGranted
        if (allGranted) {
            initBluetooth()
        } else {
            statusText = "BT Permissions required"
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_ON) {
                        if (checkAllPermissions()) initBluetooth()
                    } else if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                        statusText = "Bluetooth is OFF"
                        isRegisteredState = false
                        isConnectedState = false
                        connectedDevice = null
                        connectedDeviceName = ""
                        resetGestureEngine()
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    refreshBondedDevices()
                    if (bondState == BluetoothDevice.BOND_BONDED && device != null) {
                        // Newly paired device -> Auto connect immediately!
                        statusText = "Paired! Connecting..."
                        connectToDevice(device)
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    refreshBondedDevices()
                    if (device != null && !isConnectedState) {
                        // PC connected ACL -> connect HID profile if not already
                        connectToDevice(device)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null && connectedDevice?.address == device.address) {
                        connectedDevice = null
                        isConnectedState = false
                        connectedDeviceName = ""
                        statusText = "Disconnected"
                        resetGestureEngine()
                    }
                }
            }
        }
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = proxy as BluetoothHidDevice
                registerHidApp()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                isRegisteredState = false
                isConnectedState = false
                connectedDevice = null
                connectedDeviceName = ""
                statusText = "HID Disconnected"
                resetGestureEngine()
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            super.onAppStatusChanged(pluggedDevice, registered)
            runOnUiThread {
                isRegisteredState = registered
                if (registered) {
                    checkAndAutoConnect()
                } else {
                    statusText = "Registration failed"
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            super.onConnectionStateChanged(device, state)
            runOnUiThread {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connectedDevice = device
                        val devName = getDeviceDisplayName(device)
                        connectedDeviceName = devName
                        isConnectedState = true
                        statusText = "Connected: $devName"
                        saveLastHost(device.address)
                        vibrateTick()
                        startThrottledSender()
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        statusText = "Connecting..."
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (connectedDevice?.address == device.address) {
                            connectedDevice = null
                            isConnectedState = false
                            connectedDeviceName = ""
                        }
                        statusText = if (isRegisteredState) "Ready / Disconnected" else "Not registered"
                        resetGestureEngine()
                    }
                    BluetoothProfile.STATE_DISCONNECTING -> {
                        statusText = "Disconnecting..."
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }

        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {
            hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Always keep screen on while in foreground
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        loadSettings()

        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(bluetoothReceiver, filter)

        setContent {
            MaterialTheme {
                when (currentScreen) {
                    Screen.Trackpad -> {
                        TrackpadScreen(
                            isConnected = isConnectedState,
                            status = statusText,
                            connectedDeviceName = connectedDeviceName,
                            bondedDevices = bondedDevicesList,
                            onConnectDevice = { connectToDevice(it) },
                            onMakeDiscoverable = { makeDiscoverable() },
                            onOpenHosts = { currentScreen = Screen.Hosts },
                            onOpenSettings = { currentScreen = Screen.Settings },
                            onGestureEvent = { handleGestureEvent(it) }
                        )
                    }
                    Screen.Hosts -> {
                        HostsScreen(
                            status = statusText,
                            isRegistered = isRegisteredState,
                            isConnected = isConnectedState,
                            connectedDeviceName = connectedDeviceName,
                            bondedDevices = bondedDevicesList,
                            hasPermissions = hasPermissionsState,
                            onRequestPermissions = { requestPermissions() },
                            onMakeDiscoverable = { makeDiscoverable() },
                            onConnect = { connectToDevice(it) },
                            onDisconnect = { disconnectCurrent() },
                            onTestClick = { sendTestClick() },
                            onBackToTrackpad = { currentScreen = Screen.Trackpad }
                        )
                    }
                    Screen.Settings -> {
                        SettingsScreen(
                            cursorSpeed = cursorSpeed,
                            onCursorSpeedChange = { cursorSpeed = it; saveSetting(KEY_CURSOR_SPEED, it) },
                            scrollSpeed = scrollSpeed,
                            onScrollSpeedChange = { scrollSpeed = it; saveSetting(KEY_SCROLL_SPEED, it) },
                            pinchSensitivity = pinchSensitivity,
                            onPinchSensitivityChange = { pinchSensitivity = it; saveSetting(KEY_PINCH_SENSITIVITY, it) },
                            zoomMode = zoomMode,
                            onZoomModeChange = { zoomMode = it; saveSetting(KEY_ZOOM_MODE, it) },
                            naturalScroll = naturalScroll,
                            onNaturalScrollChange = { naturalScroll = it; saveSetting(KEY_NATURAL_SCROLL, it) },
                            threeFingerAction = threeFingerAction,
                            onThreeFingerActionChange = { threeFingerAction = it; saveSetting(KEY_THREE_FINGER_ACTION, it) },
                            twoFingerFallback = twoFingerFallback,
                            onTwoFingerFallbackChange = { twoFingerFallback = it; saveSetting(KEY_TWO_FINGER_FALLBACK, it) },
                            hapticsEnabled = hapticsEnabled,
                            onHapticsEnabledChange = { hapticsEnabled = it; saveSetting(KEY_HAPTICS, it) },
                            onBack = { currentScreen = Screen.Trackpad },
                            onOpenHosts = { currentScreen = Screen.Hosts }
                        )
                    }
                }
            }
        }

        checkAndRequestPermissions()
    }

    override fun onResume() {
        super.onResume()
        refreshBondedDevices()
        if (isRegisteredState && !isConnectedState) {
            checkAndAutoConnect()
        }
        if (isConnectedState) {
            startThrottledSender()
        }
    }

    override fun onPause() {
        super.onPause()
        resetGestureEngine()
    }

    override fun onDestroy() {
        super.onDestroy()
        senderJob?.cancel()
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (e: Exception) {
            // ignore
        }
        try {
            if (isRegisteredState) {
                hidDevice?.unregisterApp()
            }
            val adapter = bluetoothAdapter
            if (adapter != null && hidDevice != null) {
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice)
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun loadSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        lastHostAddress = prefs.getString(KEY_LAST_HOST, null)
        cursorSpeed = prefs.getFloat(KEY_CURSOR_SPEED, 1.2f)
        scrollSpeed = prefs.getFloat(KEY_SCROLL_SPEED, 1.0f)
        pinchSensitivity = prefs.getInt(KEY_PINCH_SENSITIVITY, 30)
        zoomMode = prefs.getString(KEY_ZOOM_MODE, "A") ?: "A"
        naturalScroll = prefs.getBoolean(KEY_NATURAL_SCROLL, true)
        threeFingerAction = prefs.getString(KEY_THREE_FINGER_ACTION, "NAV") ?: "NAV"
        twoFingerFallback = prefs.getBoolean(KEY_TWO_FINGER_FALLBACK, false)
        hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true)
    }

    private fun saveSetting(key: String, value: Any) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        when (value) {
            is Float -> prefs.putFloat(key, value)
            is Int -> prefs.putInt(key, value)
            is Boolean -> prefs.putBoolean(key, value)
            is String -> prefs.putString(key, value)
        }
        prefs.apply()
    }

    private fun saveLastHost(address: String) {
        saveSetting(KEY_LAST_HOST, address)
        lastHostAddress = address
    }

    private fun checkAllPermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun checkAndRequestPermissions() {
        val granted = checkAllPermissions()
        hasPermissionsState = granted
        if (granted) {
            initBluetooth()
        } else {
            requestPermissions()
        }
    }

    private fun requestPermissions() {
        requestPermissionLauncher.launch(requiredPermissions)
    }

    private fun initBluetooth() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (adapter == null) {
            statusText = "Bluetooth not supported"
            return
        }
        bluetoothAdapter = adapter
        if (!adapter.isEnabled) {
            statusText = "Bluetooth is OFF"
            return
        }
        statusText = "Connecting HID..."
        refreshBondedDevices()
        adapter.getProfileProxy(this, serviceListener, BluetoothProfile.HID_DEVICE)
    }

    private fun refreshBondedDevices() {
        try {
            val adapter = bluetoothAdapter ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val bonded = adapter.bondedDevices ?: emptySet()
            bondedDevicesList.clear()
            bondedDevicesList.addAll(bonded)
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun registerHidApp() {
        val hid = hidDevice ?: return
        if (isRegisteredState) return

        val sdp = BluetoothHidDeviceAppSdpSettings(
            "WatchPad",
            "WatchPad Trackpad & Keyboard",
            "WatchPad",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            COMPOSITE_DESCRIPTOR
        )

        // Pass null for QoS: standard for Wear OS 5 / Samsung to avoid QoS rejection
        try {
            hid.unregisterApp()
        } catch (e: Exception) {
            // ignore
        }

        statusText = "Registering HID app..."
        val registered = hid.registerApp(sdp, null, null, ContextCompat.getMainExecutor(this), hidCallback)
        if (!registered) {
            statusText = "Registration failed"
        }
    }

    private fun checkAndAutoConnect() {
        val hid = hidDevice ?: return

        // 1. Check if already connected in HID profile
        val alreadyConnected = hid.connectedDevices?.firstOrNull()
        if (alreadyConnected != null) {
            connectedDevice = alreadyConnected
            val devName = getDeviceDisplayName(alreadyConnected)
            connectedDeviceName = devName
            isConnectedState = true
            statusText = "Connected: $devName"
            startThrottledSender()
            return
        }

        // 2. Check last connected host
        refreshBondedDevices()
        val lastAddr = lastHostAddress
        if (!lastAddr.isNullOrEmpty()) {
            val dev = bondedDevicesList.firstOrNull { it.address == lastAddr }
            if (dev != null) {
                connectToDevice(dev)
                return
            }
        }

        // 3. If there is only one bonded device, auto-connect to it!
        if (bondedDevicesList.size == 1) {
            connectToDevice(bondedDevicesList.first())
            return
        }

        statusText = if (bondedDevicesList.isNotEmpty()) {
            "Ready (${bondedDevicesList.size} paired host${if (bondedDevicesList.size > 1) "s" else ""})"
        } else {
            "Make Discoverable to Pair"
        }
    }

    fun connectToDevice(device: BluetoothDevice) {
        val hid = hidDevice
        if (hid == null) {
            statusText = "HID stack not ready"
            return
        }
        val devName = getDeviceDisplayName(device)
        statusText = "Connecting to $devName..."
        saveLastHost(device.address)

        try {
            val ok = hid.connect(device)
            if (!ok) {
                statusText = "Connect call rejected"
            }
        } catch (e: Exception) {
            statusText = "Connect error: ${e.message}"
        }
    }

    private fun disconnectCurrent() {
        val dev = connectedDevice ?: return
        val hid = hidDevice ?: return
        try {
            hid.disconnect(dev)
            statusText = "Disconnected"
            connectedDevice = null
            isConnectedState = false
            connectedDeviceName = ""
            resetGestureEngine()
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun makeDiscoverable() {
        try {
            val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
            }
            startActivity(discoverableIntent)
            statusText = "Discoverable (120s)"
        } catch (e: Exception) {
            statusText = "Discoverable error: ${e.message}"
        }
    }

    fun getDeviceDisplayName(device: BluetoothDevice?): String {
        if (device == null) return "Unknown"
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                device.name ?: device.address
            } else {
                device.address
            }
        } catch (e: SecurityException) {
            device.address
        }
    }

    // ---------------- HID Report Dispatching ----------------

    fun sendMouseReport(buttons: Byte, dx: Byte, dy: Byte, wheel: Byte, pan: Byte): Boolean {
        val dev = connectedDevice ?: hidDevice?.connectedDevices?.firstOrNull() ?: return false
        val hid = hidDevice ?: return false
        val report = byteArrayOf(buttons, dx, dy, wheel, pan)
        return hid.sendReport(dev, 1, report)
    }

    fun sendKeyboardReport(modifiers: Byte, key: Byte = 0): Boolean {
        val dev = connectedDevice ?: hidDevice?.connectedDevices?.firstOrNull() ?: return false
        val hid = hidDevice ?: return false
        val report = byteArrayOf(modifiers, 0, key, 0, 0, 0, 0, 0)
        return hid.sendReport(dev, 2, report)
    }

    private fun startThrottledSender() {
        if (senderJob?.isActive == true) return
        senderJob = lifecycleScope.launch {
            while (isActive) {
                delay(12) // ~83 Hz rate limit

                // Fallback auto-detection if callback was missed
                if (connectedDevice == null) {
                    val active = hidDevice?.connectedDevices?.firstOrNull()
                    if (active != null) {
                        connectedDevice = active
                        connectedDeviceName = getDeviceDisplayName(active)
                        isConnectedState = true
                        statusText = "Connected: $connectedDeviceName"
                    }
                }

                var dxToSend = 0
                var dyToSend = 0
                var wheelToSend = 0
                var panToSend = 0
                var hasPayload = false
                val btn: Byte
                var btnChg = false

                synchronized(movementLock) {
                    if (accumulatedDx != 0f || accumulatedDy != 0f || pendingWheel != 0 || pendingPan != 0) {
                        val intDx = accumulatedDx.toInt()
                        val intDy = accumulatedDy.toInt()

                        val clampedDx = intDx.coerceIn(-127, 127)
                        val clampedDy = intDy.coerceIn(-127, 127)

                        accumulatedDx -= clampedDx
                        accumulatedDy -= clampedDy

                        val clampedWheel = pendingWheel.coerceIn(-127, 127)
                        val clampedPan = pendingPan.coerceIn(-127, 127)

                        pendingWheel -= clampedWheel
                        pendingPan -= clampedPan

                        dxToSend = clampedDx
                        dyToSend = clampedDy
                        wheelToSend = clampedWheel
                        panToSend = clampedPan

                        hasPayload = (dxToSend != 0 || dyToSend != 0 || wheelToSend != 0 || panToSend != 0)
                    }

                    if (buttonChanged) {
                        btnChg = true
                        buttonChanged = false
                    }
                    btn = currentMouseButton
                }

                if (hasPayload || btnChg) {
                    sendMouseReport(
                        btn,
                        dxToSend.toByte(),
                        dyToSend.toByte(),
                        wheelToSend.toByte(),
                        panToSend.toByte()
                    )
                }
            }
        }
    }

    private fun resetGestureEngine() {
        synchronized(movementLock) {
            accumulatedDx = 0f
            accumulatedDy = 0f
            pendingWheel = 0
            pendingPan = 0
            currentMouseButton = 0
            buttonChanged = true
        }
        ctrlReleaseJob?.cancel()
        ctrlReleaseJob = null
        if (isCtrlHeld) {
            sendKeyboardReport(0, 0)
            isCtrlHeld = false
        }
        sendMouseReport(0, 0, 0, 0, 0)
    }

    fun sendTestClick() {
        if (!isConnectedState && connectedDevice == null) {
            statusText = "Not connected"
            return
        }
        lifecycleScope.launch {
            sendMouseReport(0x01, 0, 0, 0, 0)
            delay(50)
            sendMouseReport(0x00, 0, 0, 0, 0)
            vibrateTick()
            statusText = "Left Click Sent!"
        }
    }

    fun vibrateTick() {
        if (!hapticsEnabled) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(18)
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---------------- Gesture Actions ----------------

    sealed class GestureEvent {
        data class CursorMove(val dx: Float, val dy: Float) : GestureEvent()
        object Tap : GestureEvent()
        object DoubleTap : GestureEvent()
        data class DragStart(val initialDx: Float, val initialDy: Float) : GestureEvent()
        data class DragMove(val dx: Float, val dy: Float) : GestureEvent()
        object DragEnd : GestureEvent()
        data class Scroll(val deltaX: Float, val deltaY: Float) : GestureEvent()
        data class Pinch(val deltaDistance: Float) : GestureEvent()
        data class Swipe(val directionRight: Boolean) : GestureEvent()
    }

    private fun handleGestureEvent(event: GestureEvent) {
        if (!isConnectedState && connectedDevice == null) {
            // If not connected and there is a paired host, try connecting on touch!
            if (bondedDevicesList.isNotEmpty()) {
                connectToDevice(bondedDevicesList.first())
            }
            return
        }

        when (event) {
            is GestureEvent.CursorMove -> {
                val speed = hypot(event.dx, event.dy)
                val accel = 1f + (speed / 35f).coerceAtMost(1.8f)
                val finalDx = event.dx * cursorSpeed * accel
                val finalDy = event.dy * cursorSpeed * accel

                synchronized(movementLock) {
                    accumulatedDx += finalDx
                    accumulatedDy += finalDy
                }
            }
            is GestureEvent.Tap -> {
                vibrateTick()
                lifecycleScope.launch {
                    synchronized(movementLock) {
                        currentMouseButton = 0x01
                        buttonChanged = true
                    }
                    delay(40)
                    synchronized(movementLock) {
                        currentMouseButton = 0x00
                        buttonChanged = true
                    }
                }
            }
            is GestureEvent.DoubleTap -> {
                vibrateTick()
                lifecycleScope.launch {
                    synchronized(movementLock) {
                        currentMouseButton = 0x01
                        buttonChanged = true
                    }
                    delay(40)
                    synchronized(movementLock) {
                        currentMouseButton = 0x00
                        buttonChanged = true
                    }
                    delay(50)
                    synchronized(movementLock) {
                        currentMouseButton = 0x01
                        buttonChanged = true
                    }
                    delay(40)
                    synchronized(movementLock) {
                        currentMouseButton = 0x00
                        buttonChanged = true
                    }
                }
            }
            is GestureEvent.DragStart -> {
                vibrateTick()
                synchronized(movementLock) {
                    currentMouseButton = 0x01
                    buttonChanged = true
                    accumulatedDx += event.initialDx * cursorSpeed
                    accumulatedDy += event.initialDy * cursorSpeed
                }
            }
            is GestureEvent.DragMove -> {
                val speed = hypot(event.dx, event.dy)
                val accel = 1f + (speed / 35f).coerceAtMost(1.5f)
                val finalDx = event.dx * cursorSpeed * accel
                val finalDy = event.dy * cursorSpeed * accel

                synchronized(movementLock) {
                    accumulatedDx += finalDx
                    accumulatedDy += finalDy
                }
            }
            is GestureEvent.DragEnd -> {
                vibrateTick()
                synchronized(movementLock) {
                    currentMouseButton = 0x00
                    buttonChanged = true
                }
            }
            is GestureEvent.Scroll -> {
                val vertFactor = if (naturalScroll) -1f else 1f
                val horizFactor = if (naturalScroll) -1f else 1f

                val deltaY = (event.deltaY * vertFactor * scrollSpeed * 0.18f).toInt()
                val deltaX = (event.deltaX * horizFactor * scrollSpeed * 0.18f).toInt()

                if (deltaY != 0 || deltaX != 0) {
                    synchronized(movementLock) {
                        pendingWheel += deltaY
                        pendingPan += deltaX
                    }
                }
            }
            is GestureEvent.Pinch -> {
                handlePinchZoom(event.deltaDistance)
            }
            is GestureEvent.Swipe -> {
                vibrateTick()
                fireSwipeAction(event.directionRight)
            }
        }
    }

    private var pinchAccumulator = 0f

    private fun handlePinchZoom(deltaDist: Float) {
        pinchAccumulator += deltaDist

        val stepThreshold = if (zoomMode == "A") {
            pinchSensitivity.toFloat()
        } else {
            (pinchSensitivity / 3.5f).coerceAtLeast(6f)
        }

        if (abs(pinchAccumulator) >= stepThreshold) {
            val ticks = (pinchAccumulator / stepThreshold).toInt()
            pinchAccumulator -= ticks * stepThreshold

            if (!isCtrlHeld) {
                sendKeyboardReport(0x01, 0)
                isCtrlHeld = true
            }

            synchronized(movementLock) {
                pendingWheel += ticks
            }

            ctrlReleaseJob?.cancel()
            ctrlReleaseJob = lifecycleScope.launch {
                delay(150)
                if (isCtrlHeld) {
                    sendKeyboardReport(0, 0)
                    isCtrlHeld = false
                }
            }
        }
    }

    private fun fireSwipeAction(isRight: Boolean) {
        lifecycleScope.launch {
            if (threeFingerAction == "NAV") {
                val key = if (isRight) 0x4F.toByte() else 0x50.toByte()
                sendKeyboardReport(0x04, key)
                delay(50)
                sendKeyboardReport(0, 0)
            } else {
                if (isRight) {
                    sendKeyboardReport(0x01, 0x2B)
                } else {
                    sendKeyboardReport(0x03, 0x2B)
                }
                delay(50)
                sendKeyboardReport(0, 0)
            }
        }
    }
}

// ---------------- UI & Gesture Tracking Composables ----------------

private enum class GestureLock {
    NONE,
    ONE_FINGER_MOVE,
    ONE_FINGER_DRAG,
    TWO_FINGER_SCROLL,
    TWO_FINGER_PINCH,
    THREE_FINGER_SWIPE
}

@Composable
fun TrackpadScreen(
    isConnected: Boolean,
    status: String,
    connectedDeviceName: String,
    bondedDevices: List<BluetoothDevice>,
    onConnectDevice: (BluetoothDevice) -> Unit,
    onMakeDiscoverable: () -> Unit,
    onOpenHosts: () -> Unit,
    onOpenSettings: () -> Unit,
    onGestureEvent: (MainActivity.GestureEvent) -> Unit
) {
    var gestureLock by remember { mutableStateOf(GestureLock.NONE) }

    // Pointer state tracking
    val activePointers = remember { mutableMapOf<PointerId, Offset>() }
    var touchDownTime by remember { mutableStateOf(0L) }
    var singleFingerStartPos by remember { mutableStateOf(Offset.Zero) }
    var singleFingerPrevPos by remember { mutableStateOf(Offset.Zero) }

    // Double tap & Drag state
    var lastTapUpTime by remember { mutableStateOf(0L) }
    var lastTapUpPos by remember { mutableStateOf(Offset.Zero) }
    var candidateDrag by remember { mutableStateOf(false) }

    // Two finger state
    var initialInterFingerDist by remember { mutableStateOf(0f) }
    var prevInterFingerDist by remember { mutableStateOf(0f) }
    var twoFingerCenterStart by remember { mutableStateOf(Offset.Zero) }
    var twoFingerCenterPrev by remember { mutableStateOf(Offset.Zero) }

    // Three finger swipe state
    var threeFingerStartX by remember { mutableStateOf(0f) }
    var swipeFired by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F0F12))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val currentPointers = event.changes.filter { it.pressed }
                        val pointerCount = currentPointers.size

                        val width = size.width.toFloat()
                        val height = size.height.toFloat()
                        val centerX = width / 2f
                        val centerY = height / 2f
                        val radius = min(width, height) / 2f

                        fun isPalm(offset: Offset): Boolean {
                            return hypot(offset.x - centerX, offset.y - centerY) > radius * 0.92f
                        }

                        if (pointerCount == 0) {
                            val liftTime = System.currentTimeMillis()
                            val duration = liftTime - touchDownTime

                            when (gestureLock) {
                                GestureLock.NONE -> {
                                    if (candidateDrag) {
                                        if (duration < 220) {
                                            onGestureEvent(MainActivity.GestureEvent.DoubleTap)
                                            lastTapUpTime = 0L
                                        }
                                    } else if (duration < 200 && hypot(
                                            singleFingerPrevPos.x - singleFingerStartPos.x,
                                            singleFingerPrevPos.y - singleFingerStartPos.y
                                        ) < 14f
                                    ) {
                                        onGestureEvent(MainActivity.GestureEvent.Tap)
                                        lastTapUpTime = liftTime
                                        lastTapUpPos = singleFingerPrevPos
                                    }
                                }
                                GestureLock.ONE_FINGER_DRAG -> {
                                    onGestureEvent(MainActivity.GestureEvent.DragEnd)
                                    lastTapUpTime = 0L
                                }
                                else -> {}
                            }

                            gestureLock = GestureLock.NONE
                            candidateDrag = false
                            swipeFired = false
                            activePointers.clear()
                        } else if (pointerCount == 1) {
                            val pointer = currentPointers[0]
                            val pos = pointer.position

                            if (isPalm(pos) && gestureLock == GestureLock.NONE) {
                                continue
                            }

                            if (activePointers.isEmpty()) {
                                touchDownTime = System.currentTimeMillis()
                                singleFingerStartPos = pos
                                singleFingerPrevPos = pos
                                activePointers[pointer.id] = pos

                                val timeSinceLastTap = touchDownTime - lastTapUpTime
                                val distFromLastTap = hypot(pos.x - lastTapUpPos.x, pos.y - lastTapUpPos.y)

                                if (timeSinceLastTap < 260 && distFromLastTap < 35f) {
                                    candidateDrag = true
                                } else {
                                    candidateDrag = false
                                }
                            } else {
                                val dx = pos.x - singleFingerPrevPos.x
                                val dy = pos.y - singleFingerPrevPos.y
                                val totalTravel = hypot(pos.x - singleFingerStartPos.x, pos.y - singleFingerStartPos.y)

                                if (gestureLock == GestureLock.NONE) {
                                    if (candidateDrag) {
                                        if (totalTravel > 8f) {
                                            gestureLock = GestureLock.ONE_FINGER_DRAG
                                            candidateDrag = false
                                            onGestureEvent(MainActivity.GestureEvent.DragStart(dx, dy))
                                        }
                                    } else if (totalTravel > 10f) {
                                        gestureLock = GestureLock.ONE_FINGER_MOVE
                                        onGestureEvent(MainActivity.GestureEvent.CursorMove(dx, dy))
                                    }
                                } else if (gestureLock == GestureLock.ONE_FINGER_MOVE) {
                                    onGestureEvent(MainActivity.GestureEvent.CursorMove(dx, dy))
                                } else if (gestureLock == GestureLock.ONE_FINGER_DRAG) {
                                    onGestureEvent(MainActivity.GestureEvent.DragMove(dx, dy))
                                }
                                singleFingerPrevPos = pos
                            }
                            pointer.consume()
                        } else if (pointerCount == 2) {
                            val p0 = currentPointers[0].position
                            val p1 = currentPointers[1].position

                            val currentDist = hypot(p0.x - p1.x, p0.y - p1.y)
                            val center = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)

                            if (gestureLock == GestureLock.NONE || gestureLock == GestureLock.ONE_FINGER_MOVE) {
                                initialInterFingerDist = currentDist
                                prevInterFingerDist = currentDist
                                twoFingerCenterStart = center
                                twoFingerCenterPrev = center

                                val centerTravel = hypot(center.x - twoFingerCenterStart.x, center.y - twoFingerCenterStart.y)
                                val distChange = abs(currentDist - initialInterFingerDist)

                                if (distChange > 16f && distChange > centerTravel * 1.3f) {
                                    gestureLock = GestureLock.TWO_FINGER_PINCH
                                } else if (centerTravel > 10f) {
                                    gestureLock = GestureLock.TWO_FINGER_SCROLL
                                }
                            } else if (gestureLock == GestureLock.TWO_FINGER_SCROLL) {
                                val dx = center.x - twoFingerCenterPrev.x
                                val dy = center.y - twoFingerCenterPrev.y
                                twoFingerCenterPrev = center
                                onGestureEvent(MainActivity.GestureEvent.Scroll(dx, dy))
                            } else if (gestureLock == GestureLock.TWO_FINGER_PINCH) {
                                val deltaDist = currentDist - prevInterFingerDist
                                prevInterFingerDist = currentDist
                                onGestureEvent(MainActivity.GestureEvent.Pinch(deltaDist))
                            }

                            currentPointers[0].consume()
                            currentPointers[1].consume()
                        } else if (pointerCount >= 3) {
                            val avgX = (currentPointers[0].position.x + currentPointers[1].position.x + currentPointers[2].position.x) / 3f

                            if (gestureLock != GestureLock.THREE_FINGER_SWIPE) {
                                gestureLock = GestureLock.THREE_FINGER_SWIPE
                                threeFingerStartX = avgX
                                swipeFired = false
                            } else if (!swipeFired) {
                                val travelX = avgX - threeFingerStartX
                                if (travelX > 40f) {
                                    swipeFired = true
                                    onGestureEvent(MainActivity.GestureEvent.Swipe(directionRight = true))
                                } else if (travelX < -40f) {
                                    swipeFired = true
                                    onGestureEvent(MainActivity.GestureEvent.Swipe(directionRight = false))
                                }
                            }

                            currentPointers.forEach { it.consume() }
                        }
                    }
                }
            }
    ) {
        // Top Status & Host Pill (1-Tap Connect!)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 16.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x33FFFFFF))
                .clickable {
                    if (!isConnected && bondedDevices.isNotEmpty()) {
                        onConnectDevice(bondedDevices.first())
                    } else {
                        onOpenHosts()
                    }
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (isConnected) Color(0xFF00E676) else Color(0xFFFF5252))
            )
            Spacer(modifier = Modifier.width(6.dp))

            val pillLabel = when {
                isConnected -> connectedDeviceName.ifEmpty { "Connected" }
                bondedDevices.isNotEmpty() -> "Tap to Connect"
                else -> "Pair Device"
            }

            Text(
                text = pillLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isConnected) Color(0xFFE0E0E0) else Color(0xFFFFCC80)
            )
        }

        // Settings Gear Icon at Top Right
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 14.dp, end = 16.dp)
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(0x22FFFFFF))
                .clickable { onOpenSettings() },
            contentAlignment = Alignment.Center
        ) {
            Text("⚙", fontSize = 15.sp, color = Color.White)
        }

        // Host selector button at bottom if disconnected
        if (!isConnected) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = status,
                    fontSize = 10.sp,
                    color = Color(0xFFAAAAAA),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (bondedDevices.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1E88E5))
                                .clickable { onConnectDevice(bondedDevices.first()) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Connect PC", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x44FFFFFF))
                            .clickable { onOpenHosts() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Hosts", fontSize = 11.sp, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun HostsScreen(
    status: String,
    isRegistered: Boolean,
    isConnected: Boolean,
    connectedDeviceName: String,
    bondedDevices: List<BluetoothDevice>,
    hasPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onMakeDiscoverable: () -> Unit,
    onConnect: (BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onTestClick: () -> Unit,
    onBackToTrackpad: () -> Unit
) {
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(top = 26.dp, bottom = 28.dp)
        ) {
            item {
                Text(
                    text = "Bluetooth Hosts",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Status Badge
            item {
                val statusBg = when {
                    isConnected -> Color(0xFF1B5E20)
                    isRegistered -> Color(0xFFE65100)
                    else -> Color(0xFFB71C1C)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(statusBg)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = status,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = Color.White
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }

            if (!hasPermissions) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(0.92f),
                        onClick = onRequestPermissions,
                        label = { Text("Grant BT Permissions", fontSize = 11.sp) },
                        colors = ChipDefaults.primaryChipColors()
                    )
                }
            } else {
                if (isConnected) {
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(0.92f),
                            onClick = onDisconnect,
                            label = { Text("Disconnect", fontSize = 11.sp) },
                            secondaryLabel = { Text(connectedDeviceName, fontSize = 9.sp) },
                            colors = ChipDefaults.secondaryChipColors()
                        )
                    }

                    item { Spacer(modifier = Modifier.height(4.dp)) }

                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(0.92f),
                            onClick = onTestClick,
                            label = { Text("Test Left Click", fontSize = 11.sp) },
                            colors = ChipDefaults.secondaryChipColors()
                        )
                    }

                    item { Spacer(modifier = Modifier.height(4.dp)) }
                }

                // List of Paired/Bonded Devices with 1-tap Connect
                if (bondedDevices.isNotEmpty()) {
                    item {
                        Text(
                            text = "Paired Devices:",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFAAAAAA)
                        )
                    }

                    bondedDevices.forEach { device ->
                        item {
                            val name = try { device.name ?: device.address } catch (e: SecurityException) { device.address }
                            val isThisConnected = isConnected && connectedDeviceName == name

                            Chip(
                                modifier = Modifier.fillMaxWidth(0.92f),
                                onClick = { onConnect(device) },
                                label = { Text(name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                secondaryLabel = { Text(if (isThisConnected) "Connected" else "Tap to Connect", fontSize = 9.sp) },
                                colors = ChipDefaults.primaryChipColors(
                                    backgroundColor = if (isThisConnected) Color(0xFF2E7D32) else Color(0xFF1565C0)
                                )
                            )
                        }
                        item { Spacer(modifier = Modifier.height(3.dp)) }
                    }
                }

                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(0.92f),
                        onClick = onMakeDiscoverable,
                        label = { Text("Make Discoverable", fontSize = 11.sp) },
                        secondaryLabel = { Text("Pair new PC (120s)", fontSize = 9.sp) },
                        colors = ChipDefaults.secondaryChipColors()
                    )
                }

                item { Spacer(modifier = Modifier.height(6.dp)) }

                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(0.92f),
                        onClick = onBackToTrackpad,
                        label = { Text("Back to Trackpad", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                        colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF0D47A1))
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    cursorSpeed: Float,
    onCursorSpeedChange: (Float) -> Unit,
    scrollSpeed: Float,
    onScrollSpeedChange: (Float) -> Unit,
    pinchSensitivity: Int,
    onPinchSensitivityChange: (Int) -> Unit,
    zoomMode: String,
    onZoomModeChange: (String) -> Unit,
    naturalScroll: Boolean,
    onNaturalScrollChange: (Boolean) -> Unit,
    threeFingerAction: String,
    onThreeFingerActionChange: (String) -> Unit,
    twoFingerFallback: Boolean,
    onTwoFingerFallbackChange: (Boolean) -> Unit,
    hapticsEnabled: Boolean,
    onHapticsEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenHosts: () -> Unit
) {
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(top = 26.dp, bottom = 28.dp)
        ) {
            item {
                Text(
                    text = "Settings",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }

            // Cursor Speed
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = {
                        val next = when {
                            cursorSpeed < 1.0f -> 1.2f
                            cursorSpeed < 1.5f -> 1.8f
                            cursorSpeed < 2.2f -> 2.5f
                            else -> 0.8f
                        }
                        onCursorSpeedChange(next)
                    },
                    label = { Text("Cursor Speed", fontSize = 12.sp) },
                    secondaryLabel = { Text("${"%.1f".format(cursorSpeed)}x", fontSize = 10.sp) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Scroll Speed
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = {
                        val next = when {
                            scrollSpeed < 1.0f -> 1.2f
                            scrollSpeed < 1.6f -> 2.0f
                            else -> 0.8f
                        }
                        onScrollSpeedChange(next)
                    },
                    label = { Text("Scroll Speed", fontSize = 12.sp) },
                    secondaryLabel = { Text("${"%.1f".format(scrollSpeed)}x", fontSize = 10.sp) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Pinch Sensitivity
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = {
                        val next = when (pinchSensitivity) {
                            20 -> 30
                            30 -> 45
                            45 -> 60
                            else -> 20
                        }
                        onPinchSensitivityChange(next)
                    },
                    label = { Text("Pinch Sensitivity", fontSize = 12.sp) },
                    secondaryLabel = { Text("$pinchSensitivity px / tick", fontSize = 10.sp) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Zoom Mode
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = {
                        onZoomModeChange(if (zoomMode == "A") "B" else "A")
                    },
                    label = { Text("Zoom Mode", fontSize = 12.sp) },
                    secondaryLabel = {
                        Text(
                            if (zoomMode == "A") "Mode A (Standard)" else "Mode B (Smooth)",
                            fontSize = 10.sp
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Natural Scroll Toggle
            item {
                ToggleChip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    checked = naturalScroll,
                    onCheckedChange = onNaturalScrollChange,
                    label = { Text("Natural Scroll", fontSize = 12.sp) },
                    toggleControl = {
                        Switch(
                            checked = naturalScroll,
                            onCheckedChange = null
                        )
                    },
                    colors = ToggleChipDefaults.toggleChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // 3-Finger Action
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = {
                        onThreeFingerActionChange(if (threeFingerAction == "NAV") "TAB" else "NAV")
                    },
                    label = { Text("3-Finger Action", fontSize = 12.sp) },
                    secondaryLabel = {
                        Text(
                            if (threeFingerAction == "NAV") "Back / Forward (Alt+←/→)" else "Switch Tabs (Ctrl+Tab)",
                            fontSize = 10.sp
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // 2-Finger Fallback Toggle
            item {
                ToggleChip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    checked = twoFingerFallback,
                    onCheckedChange = onTwoFingerFallbackChange,
                    label = { Text("2-Finger Flick Fallback", fontSize = 11.sp) },
                    toggleControl = {
                        Switch(
                            checked = twoFingerFallback,
                            onCheckedChange = null
                        )
                    },
                    colors = ToggleChipDefaults.toggleChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Haptics Toggle
            item {
                ToggleChip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    checked = hapticsEnabled,
                    onCheckedChange = onHapticsEnabledChange,
                    label = { Text("Haptic Feedback", fontSize = 12.sp) },
                    toggleControl = {
                        Switch(
                            checked = hapticsEnabled,
                            onCheckedChange = null
                        )
                    },
                    colors = ToggleChipDefaults.toggleChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }

            // Hosts Screen
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = onOpenHosts,
                    label = { Text("Bluetooth Hosts", fontSize = 12.sp) },
                    colors = ChipDefaults.secondaryChipColors()
                )
            }

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Return to Trackpad
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(0.92f),
                    onClick = onBack,
                    label = { Text("Back to Trackpad", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF1E88E5))
                )
            }
        }
    }
}
