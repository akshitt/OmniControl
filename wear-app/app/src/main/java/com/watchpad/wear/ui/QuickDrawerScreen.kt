package com.watchpad.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.watchpad.wear.protocol.BezelMode
import com.watchpad.wear.protocol.Sensitivity
import com.watchpad.wear.protocol.TwoFingerTapAction

@Composable
fun QuickDrawerScreen(
    sensitivity: Sensitivity,
    bezelMode: BezelMode,
    twoFingerTapAction: TwoFingerTapAction,
    stealthDimEnabled: Boolean,
    onCycleSensitivity: () -> Unit,
    onCycleBezelMode: () -> Unit,
    onToggleTwoFingerTap: () -> Unit,
    onToggleStealthDim: () -> Unit,
    onDisconnectSwitchPc: () -> Unit,
    onBackToPad: () -> Unit
) {
    val listState = rememberScalingLazyListState()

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
                text = "Quick Drawer",
                color = Color(0xFF38BDF8),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }

        item {
            DrawerChip(
                label = "Sensitivity",
                value = sensitivity.label,
                onClick = onCycleSensitivity
            )
        }

        item {
            DrawerChip(
                label = "Bezel Mode",
                value = bezelMode.label,
                onClick = onCycleBezelMode
            )
        }

        item {
            DrawerChip(
                label = "2-Finger Tap",
                value = twoFingerTapAction.label,
                onClick = onToggleTwoFingerTap
            )
        }

        item {
            DrawerChip(
                label = "Stealth Dim",
                value = if (stealthDimEnabled) "On" else "Off",
                onClick = onToggleStealthDim
            )
        }

        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = onDisconnectSwitchPc,
                colors = ChipDefaults.chipColors(
                    backgroundColor = Color(0xFF2B1419),
                    contentColor = Color(0xFFFCA5A5)
                ),
                label = {
                    Text(
                        text = "Disconnect / Switch PC",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            )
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
                    Text(
                        text = "← Back to Trackpad",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            )
        }
    }
}

@Composable
private fun DrawerChip(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        colors = ChipDefaults.chipColors(
            backgroundColor = Color(0xFF141820),
            contentColor = Color(0xFFE2E8F0)
        ),
        label = {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        },
        secondaryLabel = {
            Text(
                text = value,
                color = Color(0xFF38BDF8),
                fontSize = 11.sp
            )
        }
    )
}
