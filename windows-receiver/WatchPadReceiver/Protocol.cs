using System.Globalization;

namespace WatchPadReceiver;

public enum PacketKind
{
    Move,
    Click,
    Down,
    Up,
    Scroll,
    Bezel,
    Hotkey,
    BezelMode,
    Heartbeat,
    Text,
    Zoom,
    PinchZoom
}

public enum MouseButtonKind
{
    Left,
    Right
}

public enum BezelMode
{
    Auto,
    Scroll,
    Volume,
    Slides,
    Off
}

public enum ActiveProfile
{
    Scroll,
    Volume,
    Slides,
    Off
}

public enum HotkeyAction
{
    Back,
    Fwd,
    AltTab,
    PlayPause,
    Next,
    Prev,
    Esc,
    Backspace,
    Enter,
    VidPlay,
    VidPlaySpace,
    VidSeekBack,
    VidSeekFwd,
    VidSeekBigBack,
    VidSeekBigFwd,
    VidMute,
    VidFullscreen,
    VidSubtitles,
    VidSubCycle,
    VidSpeedDown,
    VidSpeedUp,
    VidSpeedReset,
    VolUp,
    VolDown,
    BrightUp,
    BrightDown,
    VidFsFit,
    VidFsMid,
    VidFsFill,
    VidFsExit,
    VidFrameAnalyze
}

public readonly record struct WatchPacket(
    PacketKind Kind,
    double Dx = 0,
    double Dy = 0,
    MouseButtonKind Button = MouseButtonKind.Left,
    double ScrollDelta = 0,
    int BezelSteps = 0,
    HotkeyAction Hotkey = HotkeyAction.Esc,
    BezelMode Mode = BezelMode.Auto,
    string Text = "",
    double ZoomFactor = 1.0
);

public static class Protocol
{
    public static readonly Guid ServiceUuid = new("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40");
    public const string ServiceName = "WatchPadBT";

    public static readonly Guid AudioServiceUuid = new("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41");
    public const string AudioServiceName = "WatchPadAudio";

    public static bool TryParse(string? rawLine, out WatchPacket packet, out string? error)
    {
        packet = default;
        error = null;

        if (string.IsNullOrWhiteSpace(rawLine))
        {
            error = "Empty packet";
            return false;
        }

        string trimmed = rawLine.Trim();
        string[] parts = trimmed.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length == 0)
        {
            error = "Empty packet";
            return false;
        }

        string cmd = parts[0].ToUpperInvariant();
        switch (cmd)
        {
            case "M":
                if (parts.Length != 3
                    || !double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double dx)
                    || !double.TryParse(parts[2], NumberStyles.Float, CultureInfo.InvariantCulture, out double dy)
                    || double.IsNaN(dx) || double.IsInfinity(dx)
                    || double.IsNaN(dy) || double.IsInfinity(dy))
                {
                    error = $"Invalid M packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Move, Dx: dx, Dy: dy);
                return true;

            case "C":
                if (parts.Length != 2 || !TryParseButton(parts[1], out MouseButtonKind clickBtn))
                {
                    error = $"Invalid C packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Click, Button: clickBtn);
                return true;

            case "D":
                if (parts.Length != 2 || !TryParseButton(parts[1], out MouseButtonKind downBtn))
                {
                    error = $"Invalid D packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Down, Button: downBtn);
                return true;

            case "U":
                if (parts.Length != 2 || !TryParseButton(parts[1], out MouseButtonKind upBtn))
                {
                    error = $"Invalid U packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Up, Button: upBtn);
                return true;

            case "S":
                if (parts.Length != 2
                    || !double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double delta)
                    || double.IsNaN(delta) || double.IsInfinity(delta))
                {
                    error = $"Invalid S packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Scroll, ScrollDelta: delta);
                return true;

            case "B":
                if (parts.Length != 2
                    || !int.TryParse(parts[1], NumberStyles.Integer, CultureInfo.InvariantCulture, out int steps))
                {
                    error = $"Invalid B packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Bezel, BezelSteps: steps);
                return true;

            case "K":
                if (parts.Length != 2 || !TryParseHotkey(parts[1], out HotkeyAction hotkey))
                {
                    error = $"Invalid K packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Hotkey, Hotkey: hotkey);
                return true;

            case "A":
                if (parts.Length != 2 || !TryParseBezelMode(parts[1], out BezelMode mode))
                {
                    error = $"Invalid A packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.BezelMode, Mode: mode);
                return true;

            case "H":
                if (parts.Length != 1)
                {
                    error = $"Invalid H packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Heartbeat);
                return true;

            case "T":
                if (parts.Length != 2)
                {
                    error = $"Invalid T packet: '{trimmed}'";
                    return false;
                }
                try
                {
                    byte[] raw = Convert.FromBase64String(parts[1]);
                    string decoded = System.Text.Encoding.UTF8.GetString(raw);
                    packet = new WatchPacket(PacketKind.Text, Text: decoded);
                    return true;
                }
                catch (FormatException)
                {
                    error = $"Invalid base64 in T packet: '{trimmed}'";
                    return false;
                }

            case "Z":
                if (parts.Length != 2
                    || !double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double zoomFactor)
                    || double.IsNaN(zoomFactor) || double.IsInfinity(zoomFactor))
                {
                    error = $"Invalid Z packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.Zoom, ZoomFactor: Math.Clamp(zoomFactor, 1.0, 1.75));
                return true;

            case "P":
                if (parts.Length != 2
                    || !double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double pinchDelta)
                    || double.IsNaN(pinchDelta) || double.IsInfinity(pinchDelta))
                {
                    error = $"Invalid P packet: '{trimmed}'";
                    return false;
                }
                packet = new WatchPacket(PacketKind.PinchZoom, ScrollDelta: pinchDelta);
                return true;

            default:
                error = $"Unknown command: '{cmd}'";
                return false;
        }
    }

    public static string FormatHeartbeatReply(ActiveProfile profile)
    {
        return $"OK {profile.ToString().ToUpperInvariant()}\n";
    }

    /// <summary>
    /// Computes Win32 MOUSEEVENTF_WHEEL dwData.
    /// Negative delta moves the Windows scrollbar DOWN; positive moves it UP.
    /// When naturalTwoFingerUpMovesScrollbarDown is true (default), watch sign is preserved.
    /// When false, sign is inverted.
    /// </summary>
    public static int ComputeScrollWheelDelta(double rawDelta, double scrollSpeed, bool naturalTwoFingerUpMovesScrollbarDown)
    {
        double signed = naturalTwoFingerUpMovesScrollbarDown ? rawDelta : -rawDelta;
        return (int)Math.Round(signed * scrollSpeed, MidpointRounding.AwayFromZero);
    }

    /// <summary>
    /// Computes Win32 MOUSEEVENTF_WHEEL dwData for bezel scroll mode.
    /// Positive steps (CW) produce negative wheel delta so CW scrolls DOWN.
    /// </summary>
    public static int ComputeBezelScrollWheelDelta(int steps, double scrollSpeed)
    {
        return (int)Math.Round(-steps * 120.0 * scrollSpeed, MidpointRounding.AwayFromZero);
    }

    public static int ComputeZoomStep(double factor)
    {
        double clamped = Math.Clamp(factor, 1.0, 1.75);
        return (int)Math.Round((clamped - 1.0) / 0.05, MidpointRounding.AwayFromZero);
    }

    private static bool TryParseButton(string token, out MouseButtonKind button)
    {
        switch (token.ToUpperInvariant())
        {
            case "L":
                button = MouseButtonKind.Left;
                return true;
            case "R":
                button = MouseButtonKind.Right;
                return true;
            default:
                button = MouseButtonKind.Left;
                return false;
        }
    }

    private static bool TryParseHotkey(string token, out HotkeyAction action)
    {
        switch (token.ToUpperInvariant())
        {
            case "BACK":
                action = HotkeyAction.Back;
                return true;
            case "FWD":
                action = HotkeyAction.Fwd;
                return true;
            case "ALTTAB":
                action = HotkeyAction.AltTab;
                return true;
            case "PLAYPAUSE":
                action = HotkeyAction.PlayPause;
                return true;
            case "NEXT":
                action = HotkeyAction.Next;
                return true;
            case "PREV":
                action = HotkeyAction.Prev;
                return true;
            case "ESC":
                action = HotkeyAction.Esc;
                return true;
            case "BACKSPACE":
                action = HotkeyAction.Backspace;
                return true;
            case "ENTER":
                action = HotkeyAction.Enter;
                return true;
            case "VID_PLAY":
                action = HotkeyAction.VidPlay;
                return true;
            case "VID_PLAY_SPACE":
                action = HotkeyAction.VidPlaySpace;
                return true;
            case "VID_SEEK_BACK":
                action = HotkeyAction.VidSeekBack;
                return true;
            case "VID_SEEK_FWD":
                action = HotkeyAction.VidSeekFwd;
                return true;
            case "VID_SEEK_BIG_BACK":
                action = HotkeyAction.VidSeekBigBack;
                return true;
            case "VID_SEEK_BIG_FWD":
                action = HotkeyAction.VidSeekBigFwd;
                return true;
            case "VID_MUTE":
                action = HotkeyAction.VidMute;
                return true;
            case "VID_FULLSCREEN":
                action = HotkeyAction.VidFullscreen;
                return true;
            case "VID_SUBTITLES":
                action = HotkeyAction.VidSubtitles;
                return true;
            case "VID_SUB_CYCLE":
                action = HotkeyAction.VidSubCycle;
                return true;
            case "VID_SPEED_DOWN":
                action = HotkeyAction.VidSpeedDown;
                return true;
            case "VID_SPEED_UP":
                action = HotkeyAction.VidSpeedUp;
                return true;
            case "VID_SPEED_RESET":
                action = HotkeyAction.VidSpeedReset;
                return true;
            case "VOL_UP":
                action = HotkeyAction.VolUp;
                return true;
            case "VOL_DOWN":
                action = HotkeyAction.VolDown;
                return true;
            case "BRIGHT_UP":
                action = HotkeyAction.BrightUp;
                return true;
            case "BRIGHT_DOWN":
                action = HotkeyAction.BrightDown;
                return true;
            case "VID_FS_FIT":
                action = HotkeyAction.VidFsFit;
                return true;
            case "VID_FS_MID":
                action = HotkeyAction.VidFsMid;
                return true;
            case "VID_FS_FILL":
                action = HotkeyAction.VidFsFill;
                return true;
            case "VID_FS_EXIT":
                action = HotkeyAction.VidFsExit;
                return true;
            case "VID_FRAME_ANALYZE":
                action = HotkeyAction.VidFrameAnalyze;
                return true;
            default:
                action = HotkeyAction.Esc;
                return false;
        }
    }

    private static bool TryParseBezelMode(string token, out BezelMode mode)
    {
        switch (token.ToUpperInvariant())
        {
            case "AUTO":
                mode = BezelMode.Auto;
                return true;
            case "SCROLL":
                mode = BezelMode.Scroll;
                return true;
            case "VOLUME":
                mode = BezelMode.Volume;
                return true;
            case "SLIDES":
                mode = BezelMode.Slides;
                return true;
            case "OFF":
                mode = BezelMode.Off;
                return true;
            default:
                mode = BezelMode.Auto;
                return false;
        }
    }
}

/// <summary>
/// Preserves fractional cursor movement across high-frequency touch packets.
/// </summary>
public sealed class CursorAccumulator
{
    private double _remX;
    private double _remY;

    public (int Dx, int Dy) Accumulate(double rawDx, double rawDy, double speedMultiplier)
    {
        double scaledX = rawDx * speedMultiplier + _remX;
        double scaledY = rawDy * speedMultiplier + _remY;

        int intX = (int)Math.Truncate(scaledX);
        int intY = (int)Math.Truncate(scaledY);

        _remX = scaledX - intX;
        _remY = scaledY - intY;

        return (intX, intY);
    }

    public void Reset()
    {
        _remX = 0;
        _remY = 0;
    }
}
