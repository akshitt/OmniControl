using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

namespace WatchPadReceiver;

public enum VideoTargetApp
{
    Mpv,
    Browser,
    Other
}

public static class ForegroundAppDetector
{
    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

    [DllImport("user32.dll")]
    private static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);

    [DllImport("user32.dll")]
    private static extern IntPtr MonitorFromWindow(IntPtr hwnd, uint dwFlags);

    [DllImport("user32.dll", CharSet = CharSet.Auto)]
    private static extern bool GetMonitorInfo(IntPtr hMonitor, ref MONITORINFO lpmi);

    private const uint MONITOR_DEFAULTTONEAREST = 2;

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT
    {
        public int Left;
        public int Top;
        public int Right;
        public int Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MONITORINFO
    {
        public int cbSize;
        public RECT rcMonitor;
        public RECT rcWork;
        public uint dwFlags;
    }

    public static (string ProcessName, string WindowTitle) GetForegroundWindowInfo()
    {
        IntPtr hwnd = GetForegroundWindow();
        if (hwnd == IntPtr.Zero)
        {
            return (string.Empty, string.Empty);
        }

        string title = string.Empty;
        try
        {
            var sb = new StringBuilder(512);
            int len = GetWindowText(hwnd, sb, sb.Capacity);
            if (len > 0)
            {
                title = sb.ToString();
            }
        }
        catch
        {
            // Ignore window title read failures
        }

        string procName = string.Empty;
        try
        {
            _ = GetWindowThreadProcessId(hwnd, out uint pid);
            if (pid != 0)
            {
                using Process proc = Process.GetProcessById((int)pid);
                procName = proc.ProcessName ?? string.Empty;
            }
        }
        catch
        {
            // Ignore elevated or exited process lookup failures
        }

        return (procName, title);
    }

    public static ActiveProfile DetectActiveProfile(BezelMode mode, bool appAwareEnabled)
    {
        if (mode != BezelMode.Auto)
        {
            return ResolveProfile(mode, appAwareEnabled, null, null);
        }

        if (!appAwareEnabled)
        {
            return ActiveProfile.Scroll;
        }

        var (procName, title) = GetForegroundWindowInfo();
        return ResolveProfile(mode, appAwareEnabled, procName, title);
    }

    public static ActiveProfile ResolveProfile(BezelMode mode, bool appAwareEnabled, string? processName, string? windowTitle)
    {
        switch (mode)
        {
            case BezelMode.Off:
                return ActiveProfile.Off;
            case BezelMode.Scroll:
                return ActiveProfile.Scroll;
            case BezelMode.Volume:
                return ActiveProfile.Volume;
            case BezelMode.Slides:
                return ActiveProfile.Slides;
            case BezelMode.Auto:
            default:
                if (!appAwareEnabled)
                {
                    return ActiveProfile.Scroll;
                }
                break;
        }

        string proc = (processName ?? string.Empty).Trim().ToLowerInvariant();
        string title = (windowTitle ?? string.Empty).Trim().ToLowerInvariant();

        // 1. Presentation / Slides apps & web slide decks
        if (proc is "powerpnt" or "wps" or "wpp"
            || title.Contains("powerpoint")
            || title.Contains("google slides")
            || title.Contains(" - slides")
            || title.Contains("slide show")
            || title.Contains("libreoffice impress"))
        {
            return ActiveProfile.Slides;
        }

        // 2. Media players & streaming tabs (checked before generic browser scroll)
        if (proc is "vlc" or "spotify" or "mpv" or "mpv.net" or "mpc-hc" or "mpc-hc64" or "potplayermini64" or "wmplayer" or "music.ui" or "foobar2000" or "itunes"
            || title.Contains("youtube")
            || title.Contains("prime video")
            || title.Contains("spotify")
            || title.Contains("vlc media player")
            || title.Contains("netflix")
            || title.Contains("twitch")
            || title.Contains("soundcloud"))
        {
            return ActiveProfile.Volume;
        }

        // 3. Browsers & PDF/document readers
        if (proc is "chrome" or "msedge" or "firefox" or "brave" or "opera" or "vivaldi" or "acrobat" or "acrord32" or "sumatrapdf" or "foxitpdfreader")
        {
            return ActiveProfile.Scroll;
        }

        return ActiveProfile.Scroll;
    }

    public static VideoTargetApp DetectVideoTarget()
    {
        var (procName, _) = GetForegroundWindowInfo();
        return ResolveVideoTarget(procName);
    }

    public static VideoTargetApp ResolveVideoTarget(string? processName)
    {
        string proc = (processName ?? string.Empty).Trim().ToLowerInvariant();
        if (proc is "mpv" or "mpv.net")
        {
            return VideoTargetApp.Mpv;
        }
        if (proc is "chrome" or "msedge" or "firefox" or "brave" or "opera" or "vivaldi")
        {
            return VideoTargetApp.Browser;
        }
        return VideoTargetApp.Other;
    }

    public static bool IsForegroundWindowFullscreen()
    {
        IntPtr hwnd = GetForegroundWindow();
        if (hwnd == IntPtr.Zero || !GetWindowRect(hwnd, out RECT winRect))
        {
            return false;
        }

        IntPtr monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
        if (monitor == IntPtr.Zero)
        {
            return false;
        }

        var mi = new MONITORINFO { cbSize = Marshal.SizeOf<MONITORINFO>() };
        if (!GetMonitorInfo(monitor, ref mi))
        {
            return false;
        }

        return IsRectCoveringMonitor(
            winRect.Left, winRect.Top, winRect.Right, winRect.Bottom,
            mi.rcMonitor.Left, mi.rcMonitor.Top, mi.rcMonitor.Right, mi.rcMonitor.Bottom);
    }

    public static bool IsRectCoveringMonitor(
        int winLeft, int winTop, int winRight, int winBottom,
        int monLeft, int monTop, int monRight, int monBottom)
    {
        const int tol = 4;
        return winLeft <= monLeft + tol
            && winTop <= monTop + tol
            && winRight >= monRight - tol
            && winBottom >= monBottom - tol;
    }
}
