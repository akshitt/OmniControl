package com.watchpad.phone.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchpad.phone.bluetooth.ConnectionState
import com.watchpad.phone.bluetooth.PairedDeviceInfo

@Composable
fun DevicePickerScreen(
    hasPermission: Boolean,
    connectionState: ConnectionState,
    lastDeviceName: String?,
    lastDeviceMac: String?,
    loadPairedDevices: () -> List<PairedDeviceInfo>,
    onPermissionResult: (Boolean) -> Unit,
    onSelectDevice: (name: String, mac: String) -> Unit,
    onBackToPad: () -> Unit
) {
    var devices by remember { mutableStateOf<List<PairedDeviceInfo>>(emptyList()) }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        else emptyArray()
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = if (requiredPermissions.isEmpty()) true else results[Manifest.permission.BLUETOOTH_CONNECT] == true
        onPermissionResult(granted)
        if (granted) devices = loadPairedDevices()
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) devices = loadPairedDevices()
        else if (requiredPermissions.isNotEmpty()) launcher.launch(requiredPermissions)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "Connect to Desktop",
                color = SkyCyan,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Uses your existing WatchPadReceiver over Bluetooth RFCOMM.",
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
            )
        }

        if (connectionState is ConnectionState.Error) {
            item {
                Text(connectionState.message, color = StandbyAmber, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        if (!hasPermission) {
            item {
                ActionCard("Grant Bluetooth Permission", SkyCyan, Color(0xFF0C2A3B), SkyCyan) {
                    if (requiredPermissions.isNotEmpty()) launcher.launch(requiredPermissions)
                }
            }
        } else {
            if (!lastDeviceMac.isNullOrBlank()) {
                item {
                    DeviceCard(
                        title = "Reconnect ${lastDeviceName ?: "PC"}",
                        subtitle = lastDeviceMac,
                        bg = Color(0xFF0E2F23),
                        border = ConnectedGreen,
                        titleColor = Color(0xFF4ADE80),
                        onClick = { onSelectDevice(lastDeviceName ?: lastDeviceMac, lastDeviceMac) }
                    )
                }
            }

            if (devices.isEmpty()) {
                item {
                    Text(
                        "No paired Bluetooth devices found.\nPair your Moto Edge 40 with Windows in Bluetooth settings first.",
                        color = TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                items(devices, key = { it.address }) { dev ->
                    DeviceCard(
                        title = dev.name,
                        subtitle = dev.address,
                        bg = SurfaceDark,
                        border = BorderDark,
                        titleColor = TextPrimary,
                        onClick = { onSelectDevice(dev.name, dev.address) }
                    )
                }
            }

            item {
                ActionCard("Refresh Paired List", TextPrimary, SurfaceDark, BorderDark) {
                    devices = loadPairedDevices()
                }
            }
        }

        item {
            ActionCard("← Back to Trackpad", SkyCyan, Color(0xFF0C2A3B), SkyCyan, onBackToPad)
        }
    }
}

@Composable
private fun DeviceCard(
    title: String,
    subtitle: String,
    bg: Color,
    border: Color,
    titleColor: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(title, color = titleColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ActionCard(text: String, textColor: Color, bg: Color, border: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
