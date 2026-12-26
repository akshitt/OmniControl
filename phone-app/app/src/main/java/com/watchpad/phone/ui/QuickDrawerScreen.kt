package com.watchpad.phone.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchpad.phone.protocol.BezelMode
import com.watchpad.phone.protocol.Sensitivity
import com.watchpad.phone.protocol.TwoFingerTapAction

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
                text = "Quick Settings",
                color = SkyCyan,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        item { SettingCard("Cursor Sensitivity", sensitivity.label, onCycleSensitivity) }
        item { SettingCard("Desktop Bezel Profile", bezelMode.label, onCycleBezelMode) }
        item { SettingCard("2-Finger Tap", twoFingerTapAction.label, onToggleTwoFingerTap) }
        item { SettingCard("Stealth Dim (4s / 1h awake)", if (stealthDimEnabled) "On" else "Off", onToggleStealthDim) }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF2B1419))
                    .border(1.dp, Color(0xFF7F1D1D), RoundedCornerShape(14.dp))
                    .clickable(onClick = onDisconnectSwitchPc)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Disconnect / Switch PC", color = Color(0xFFFCA5A5), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0C2A3B))
                    .border(1.dp, SkyCyan, RoundedCornerShape(14.dp))
                    .clickable(onClick = onBackToPad)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("← Back to Trackpad", color = SkyCyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SettingCard(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceDark)
            .border(1.dp, BorderDark, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        Text(value, color = SkyCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
