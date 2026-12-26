package com.watchpad.wear.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.watchpad.wear.bluetooth.ConnectionState
import com.watchpad.wear.bluetooth.PairedDeviceInfo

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
    val listState = rememberScalingLazyListState()
    var devices by remember { mutableStateOf<List<PairedDeviceInfo>>(emptyList()) }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = if (requiredPermissions.isEmpty()) {
            true
        } else {
            results[Manifest.permission.BLUETOOTH_CONNECT] == true
        }
        onPermissionResult(granted)
        if (granted) {
            devices = loadPairedDevices()
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            devices = loadPairedDevices()
        } else if (requiredPermissions.isNotEmpty()) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    ScalingLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        state = listState,
        contentPadding = PaddingValues(top = 24.dp, bottom = 32.dp, start = 10.dp, end = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Text(
                text = "Select PC",
                color = Color(0xFF38BDF8),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
        }

        if (connectionState is ConnectionState.Error) {
            item {
                Text(
                    text = connectionState.message,
                    color = Color(0xFFF59E0B),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }

        if (!hasPermission) {
            item {
                Text(
                    text = "Bluetooth permission required to list paired PCs.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (requiredPermissions.isNotEmpty()) {
                            permissionLauncher.launch(requiredPermissions)
                        }
                    },
                    colors = ChipDefaults.chipColors(
                        backgroundColor = Color(0xFF0C2A3B),
                        contentColor = Color(0xFF38BDF8)
                    ),
                    label = {
                        Text(
                            text = "Grant BT Permission",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        } else {
            // 1-tap auto-reconnect chip for last connected PC
            if (!lastDeviceMac.isNullOrBlank()) {
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onSelectDevice(lastDeviceName ?: lastDeviceMac, lastDeviceMac)
                        },
                        colors = ChipDefaults.chipColors(
                            backgroundColor = Color(0xFF0E2F23),
                            contentColor = Color(0xFF4ADE80)
                        ),
                        label = {
                            Text(
                                text = "Reconnect ${lastDeviceName ?: "PC"}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = lastDeviceMac,
                                color = Color(0xFF86EFAC),
                                fontSize = 10.sp
                            )
                        }
                    )
                }
            }

            if (devices.isEmpty()) {
                item {
                    Text(
                        text = "No paired devices found.\nPair your device with Windows in Bluetooth settings first.",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            } else {
                items(devices, key = { it.address }) { dev ->
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onSelectDevice(dev.name, dev.address) },
                        colors = ChipDefaults.chipColors(
                            backgroundColor = Color(0xFF141820),
                            contentColor = Color(0xFFE2E8F0)
                        ),
                        label = {
                            Text(
                                text = dev.name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = dev.address,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                    )
                }
            }

            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { devices = loadPairedDevices() },
                    colors = ChipDefaults.chipColors(
                        backgroundColor = Color(0xFF1E293B),
                        contentColor = Color(0xFFE2E8F0)
                    ),
                    label = {
                        Text(text = "Refresh List", fontSize = 12.sp)
                    }
                )
            }
        }

        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = onBackToPad,
                colors = ChipDefaults.chipColors(
                    backgroundColor = Color(0xFF0C2A3B),
                    contentColor = Color(0xFF38BDF8)
                ),
                label = {
                    Text(text = "← Back to Trackpad", fontSize = 12.sp)
                }
            )
        }
    }
}
