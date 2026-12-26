package com.watchpad.phone.data

import android.content.Context
import com.watchpad.phone.protocol.BezelMode
import com.watchpad.phone.protocol.Sensitivity
import com.watchpad.phone.protocol.TwoFingerTapAction

class WatchPadPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("watchpad_prefs", Context.MODE_PRIVATE)

    var lastDeviceMac: String?
        get() = prefs.getString(KEY_LAST_MAC, null)
        set(value) = prefs.edit().putString(KEY_LAST_MAC, value).apply()

    var lastDeviceName: String?
        get() = prefs.getString(KEY_LAST_NAME, null)
        set(value) = prefs.edit().putString(KEY_LAST_NAME, value).apply()

    var sensitivity: Sensitivity
        get() = prefs.getString(KEY_SENSITIVITY, null)
            ?.let { runCatching { Sensitivity.valueOf(it) }.getOrNull() }
            ?: Sensitivity.MEDIUM
        set(value) = prefs.edit().putString(KEY_SENSITIVITY, value.name).apply()

    var bezelMode: BezelMode
        get() = prefs.getString(KEY_BEZEL_MODE, null)
            ?.let { runCatching { BezelMode.valueOf(it) }.getOrNull() }
            ?: BezelMode.AUTO
        set(value) = prefs.edit().putString(KEY_BEZEL_MODE, value.name).apply()

    var twoFingerTapAction: TwoFingerTapAction
        get() = prefs.getString(KEY_TWO_FINGER_TAP, null)
            ?.let { runCatching { TwoFingerTapAction.valueOf(it) }.getOrNull() }
            ?: TwoFingerTapAction.LEFT_CLICK
        set(value) = prefs.edit().putString(KEY_TWO_FINGER_TAP, value.name).apply()

    var stealthDimEnabled: Boolean
        get() = prefs.getBoolean(KEY_STEALTH_DIM, true)
        set(value) = prefs.edit().putBoolean(KEY_STEALTH_DIM, value).apply()

    var showRightClickPill: Boolean
        get() = prefs.getBoolean(KEY_SHOW_RCLICK_PILL, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_RCLICK_PILL, value).apply()

    companion object {
        private const val KEY_LAST_MAC = "last_mac"
        private const val KEY_LAST_NAME = "last_name"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_BEZEL_MODE = "bezel_mode"
        private const val KEY_TWO_FINGER_TAP = "two_finger_tap"
        private const val KEY_STEALTH_DIM = "stealth_dim"
        private const val KEY_SHOW_RCLICK_PILL = "show_rclick_pill"
    }
}
