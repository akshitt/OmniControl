package com.watchpad.phone.protocol

import java.util.Locale
import java.util.UUID

enum class Sensitivity(val label: String, val baseGain: Float, val maxGain: Float, val scrollGain: Float) {
    LOW("Low", baseGain = 0.425f, maxGain = 1.8f, scrollGain = 2.4f),
    MEDIUM("Med", baseGain = 0.625f, maxGain = 2.7f, scrollGain = 3.4f),
    HIGH("High", baseGain = 0.875f, maxGain = 3.8f, scrollGain = 4.6f);

    fun next(): Sensitivity = entries[(ordinal + 1) % entries.size]
}

enum class BezelMode(val wireValue: String, val label: String) {
    AUTO("AUTO", "Auto"),
    SCROLL("SCROLL", "Scroll"),
    VOLUME("VOLUME", "Volume"),
    SLIDES("SLIDES", "Slides"),
    OFF("OFF", "Off");

    fun next(): BezelMode = entries[(ordinal + 1) % entries.size]
}

enum class TwoFingerTapAction(val label: String) {
    LEFT_CLICK("Left"),
    RIGHT_CLICK("Right"),
    ALT_TAB("Alt+Tab");

    fun next(): TwoFingerTapAction = entries[(ordinal + 1) % entries.size]
}

enum class EdgeFlickAction(val wireValue: String) {
    BACK("BACK"),
    FWD("FWD"),
    ALTTAB("ALTTAB"),
    PLAYPAUSE("PLAYPAUSE"),
    BACKSPACE("BACKSPACE"),
    ENTER("ENTER"),
    VID_PLAY("VID_PLAY"),
    VID_PLAY_SPACE("VID_PLAY_SPACE"),
    VID_SEEK_BACK("VID_SEEK_BACK"),
    VID_SEEK_FWD("VID_SEEK_FWD"),
    VID_SEEK_BIG_BACK("VID_SEEK_BIG_BACK"),
    VID_SEEK_BIG_FWD("VID_SEEK_BIG_FWD"),
    VID_MUTE("VID_MUTE"),
    VID_FULLSCREEN("VID_FULLSCREEN"),
    VID_SUBTITLES("VID_SUBTITLES"),
    VID_SUB_CYCLE("VID_SUB_CYCLE"),
    VID_SPEED_DOWN("VID_SPEED_DOWN"),
    VID_SPEED_UP("VID_SPEED_UP"),
    VID_SPEED_RESET("VID_SPEED_RESET"),
    VOL_UP("VOL_UP"),
    VOL_DOWN("VOL_DOWN"),
    BRIGHT_UP("BRIGHT_UP"),
    BRIGHT_DOWN("BRIGHT_DOWN"),
    VID_FS_FIT("VID_FS_FIT"),
    VID_FS_MID("VID_FS_MID"),
    VID_FS_FILL("VID_FS_FILL"),
    VID_FS_EXIT("VID_FS_EXIT"),
    VID_FRAME_ANALYZE("VID_FRAME_ANALYZE")
}

object WatchPadProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40")
    val AUDIO_SERVICE_UUID: UUID = UUID.fromString("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41")

    fun move(dx: Int, dy: Int): String = "M $dx $dy\n"

    fun clickLeft(): String = "C L\n"

    fun clickRight(): String = "C R\n"

    fun downLeft(): String = "D L\n"

    fun upLeft(): String = "U L\n"

    fun scroll(delta: Int): String = "S $delta\n"

    fun pinchZoom(delta: Int): String = "P $delta\n"

    fun bezel(steps: Int): String = "B $steps\n"

    fun keyAction(action: EdgeFlickAction): String = "K ${action.wireValue}\n"

    fun text(value: String): String {
        val encoded = java.util.Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))
        return "T $encoded\n"
    }

    fun bezelMode(mode: BezelMode): String = "A ${mode.wireValue}\n"

    fun zoom(factor: Float): String = String.format(Locale.US, "Z %.2f\n", factor.coerceIn(1.0f, 1.75f))

    fun heartbeat(): String = "H\n"

    /**
     * Parses heartbeat response lines of the form `OK <PROFILE>`.
     * Returns the trimmed uppercase profile badge or null if the line is not a valid reply.
     */
    fun parseHeartbeatReply(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("OK")) return null
        val rest = trimmed.removePrefix("OK").trim()
        return if (rest.isEmpty()) "DEFAULT" else rest
    }
}
