using System.Management;
using System.Runtime.InteropServices;

namespace WatchPadReceiver;

public sealed class InputInjector
{
    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;

    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    private const ushort VK_BACK = 0x08;
    private const ushort VK_TAB = 0x09;
    private const ushort VK_RETURN = 0x0D;
    private const ushort VK_SHIFT = 0x10;
    private const ushort VK_CONTROL = 0x11;
    private const ushort VK_MENU = 0x12; // Alt
    private const ushort VK_ESCAPE = 0x1B;
    private const ushort VK_SPACE = 0x20;
    private const ushort VK_LEFT = 0x25;
    private const ushort VK_UP = 0x26;
    private const ushort VK_RIGHT = 0x27;
    private const ushort VK_DOWN = 0x28;
    private const ushort VK_A = 0x41;
    private const ushort VK_C = 0x43;
    private const ushort VK_F = 0x46;
    private const ushort VK_J = 0x4A;
    private const ushort VK_V = 0x56;
    private const ushort VK_6 = 0x36;
    private const ushort VK_7 = 0x37;
    private const ushort VK_8 = 0x38;
    private const ushort VK_9 = 0x39;
    private const ushort VK_F6 = 0x75;
    private const ushort VK_F7 = 0x76;
    private const ushort VK_F8 = 0x77;
    private const ushort VK_F9 = 0x78;
    private const ushort VK_VOLUME_MUTE = 0xAD;
    private const ushort VK_VOLUME_DOWN = 0xAE;
    private const ushort VK_VOLUME_UP = 0xAF;
    private const ushort VK_MEDIA_NEXT_TRACK = 0xB0;
    private const ushort VK_MEDIA_PREV_TRACK = 0xB1;
    private const ushort VK_MEDIA_PLAY_PAUSE = 0xB3;
    private const ushort VK_OEM_COMMA = 0xBC;
    private const ushort VK_OEM_PERIOD = 0xBE;
    private const ushort VK_OEM_4 = 0xDB; // '['
    private const ushort VK_OEM_6 = 0xDD; // ']'

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public INPUTUNION u;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct INPUTUNION
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern short GetAsyncKeyState(int vKey);

    private readonly CursorAccumulator _accumulator = new();
    private int _currentZoomStep;
    private bool _wasCropFill;

    public void ResetAccumulator() => _accumulator.Reset();

    public void MoveRelative(double rawDx, double rawDy, double speedMultiplier)
    {
        var (dx, dy) = _accumulator.Accumulate(rawDx, rawDy, speedMultiplier);
        if (dx == 0 && dy == 0)
        {
            return;
        }

        SendMouse(dx, dy, 0, MOUSEEVENTF_MOVE);
    }

    public void Click(MouseButtonKind button)
    {
        if (button == MouseButtonKind.Left)
        {
            SendInputs(
                MakeMouse(0, 0, 0, MOUSEEVENTF_LEFTDOWN),
                MakeMouse(0, 0, 0, MOUSEEVENTF_LEFTUP));
        }
        else
        {
            SendInputs(
                MakeMouse(0, 0, 0, MOUSEEVENTF_RIGHTDOWN),
                MakeMouse(0, 0, 0, MOUSEEVENTF_RIGHTUP));
        }
    }

    public void ButtonDown(MouseButtonKind button)
    {
        uint flag = button == MouseButtonKind.Left ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_RIGHTDOWN;
        SendMouse(0, 0, 0, flag);
    }

    public void ButtonUp(MouseButtonKind button)
    {
        uint flag = button == MouseButtonKind.Left ? MOUSEEVENTF_LEFTUP : MOUSEEVENTF_RIGHTUP;
        SendMouse(0, 0, 0, flag);
    }

    public void ScrollVertical(int wheelDelta)
    {
        if (wheelDelta == 0)
        {
            return;
        }
        SendMouse(0, 0, unchecked((uint)wheelDelta), MOUSEEVENTF_WHEEL);
    }

    public void PinchZoom(int wheelDelta)
    {
        if (wheelDelta == 0)
        {
            return;
        }
        SendInputs(
            MakeKey(VK_CONTROL, 0),
            MakeMouse(0, 0, unchecked((uint)wheelDelta), MOUSEEVENTF_WHEEL),
            MakeKey(VK_CONTROL, KEYEVENTF_KEYUP));
    }

    public void HandleBezel(int steps, ActiveProfile profile, double scrollSpeed)
    {
        if (steps == 0 || profile == ActiveProfile.Off)
        {
            return;
        }

        switch (profile)
        {
            case ActiveProfile.Scroll:
                int wheelDelta = Protocol.ComputeBezelScrollWheelDelta(steps, scrollSpeed);
                ScrollVertical(wheelDelta);
                break;

            case ActiveProfile.Volume:
                ushort volKey = steps > 0 ? VK_VOLUME_UP : VK_VOLUME_DOWN;
                int volCount = Math.Min(Math.Abs(steps), 20);
                for (int i = 0; i < volCount; i++)
                {
                    TapKey(volKey, extended: true);
                }
                break;

            case ActiveProfile.Slides:
                ushort navKey = steps > 0 ? VK_RIGHT : VK_LEFT;
                int navCount = Math.Min(Math.Abs(steps), 10);
                for (int i = 0; i < navCount; i++)
                {
                    TapKey(navKey, extended: true);
                }
                break;
        }
    }

    public void SendHotkey(HotkeyAction action)
    {
        switch (action)
        {
            case HotkeyAction.Back:
                SendChord(VK_MENU, VK_LEFT, secondExtended: true);
                break;

            case HotkeyAction.Fwd:
                SendChord(VK_MENU, VK_RIGHT, secondExtended: true);
                break;

            case HotkeyAction.AltTab:
                SendChord(VK_MENU, VK_TAB, secondExtended: false);
                break;

            case HotkeyAction.PlayPause:
                TapKey(VK_MEDIA_PLAY_PAUSE, extended: true);
                break;

            case HotkeyAction.Next:
                TapKey(VK_MEDIA_NEXT_TRACK, extended: true);
                break;

            case HotkeyAction.Prev:
                TapKey(VK_MEDIA_PREV_TRACK, extended: true);
                break;

            case HotkeyAction.Esc:
                TapKey(VK_ESCAPE, extended: false);
                break;

            case HotkeyAction.Backspace:
                TapBackspace(1);
                break;

            case HotkeyAction.Enter:
                TapEnter();
                break;

            case HotkeyAction.VidPlay:
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapKey(VK_SPACE, extended: false);
                }
                else
                {
                    TapKey(VK_MEDIA_PLAY_PAUSE, extended: true);
                }
                break;

            case HotkeyAction.VidPlaySpace:
                TapKey(VK_SPACE, extended: false);
                break;

            case HotkeyAction.VidSeekBack:
                ReleaseStaleModifiers();
                TapKey(VK_LEFT, extended: true);
                break;

            case HotkeyAction.VidSeekFwd:
                ReleaseStaleModifiers();
                TapKey(VK_RIGHT, extended: true);
                break;

            case HotkeyAction.VidSeekBigBack:
                ReleaseStaleModifiers();
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapKey(VK_DOWN, extended: true);
                }
                else
                {
                    TapKey(VK_LEFT, extended: true);
                    TapKey(VK_LEFT, extended: true);
                }
                break;

            case HotkeyAction.VidSeekBigFwd:
                ReleaseStaleModifiers();
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapKey(VK_UP, extended: true);
                }
                else
                {
                    TapKey(VK_RIGHT, extended: true);
                    TapKey(VK_RIGHT, extended: true);
                }
                break;

            case HotkeyAction.VidMute:
                TapKey(VK_VOLUME_MUTE, extended: true);
                break;

            case HotkeyAction.VidFullscreen:
                TapKey(VK_F, extended: false);
                break;

            case HotkeyAction.VidSubtitles:
                TapKey(
                    ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv ? VK_V : VK_C,
                    extended: false);
                break;

            case HotkeyAction.VidSubCycle:
                TapKey(
                    ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv ? VK_J : VK_C,
                    extended: false);
                break;

            case HotkeyAction.VidSpeedDown:
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapKey(VK_OEM_4, extended: false);
                }
                else
                {
                    SendChord(VK_SHIFT, VK_OEM_COMMA, secondExtended: false);
                }
                break;

            case HotkeyAction.VidSpeedUp:
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapKey(VK_OEM_6, extended: false);
                }
                else
                {
                    SendChord(VK_SHIFT, VK_OEM_PERIOD, secondExtended: false);
                }
                break;

            case HotkeyAction.VidSpeedReset:
                if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
                {
                    TapBackspace(1);
                }
                break;

            case HotkeyAction.VolUp:
                TapKey(VK_VOLUME_UP, extended: true);
                break;

            case HotkeyAction.VolDown:
                TapKey(VK_VOLUME_DOWN, extended: true);
                break;

            case HotkeyAction.BrightUp:
                AdjustBrightness(+5);
                break;

            case HotkeyAction.BrightDown:
                AdjustBrightness(-5);
                break;

            case HotkeyAction.VidFsFit:
                _currentZoomStep = 0;
                _wasCropFill = false;
                ApplyVideoZoomMode(0);
                break;

            case HotkeyAction.VidFsMid:
                _wasCropFill = false;
                ApplyVideoZoomMode(1);
                break;

            case HotkeyAction.VidFsFill:
                _wasCropFill = true;
                ApplyVideoZoomMode(2);
                break;

            case HotkeyAction.VidFsExit:
                _currentZoomStep = 0;
                _wasCropFill = false;
                SendZoomShortcut(0);
                if (ForegroundAppDetector.IsForegroundWindowFullscreen())
                {
                    TapKey(VK_F, extended: false);
                }
                break;

            case HotkeyAction.VidFrameAnalyze:
                FrameAnalyzerBridge.TriggerCaptureAndAnalyze();
                break;
        }
    }

    public void ApplyZoomFactor(double factor)
    {
        double clamped = Math.Clamp(factor, 1.0, 1.75);
        int targetStep = Protocol.ComputeZoomStep(clamped);

        if (clamped > 1.01 && !ForegroundAppDetector.IsForegroundWindowFullscreen())
        {
            TapKey(VK_F, extended: false);
            Thread.Sleep(90);
        }

        if (targetStep == 0)
        {
            _currentZoomStep = 0;
            _wasCropFill = false;
            SendZoomShortcut(0);
            return;
        }

        // After Crop-to-Fit (panscan 1.0 / fillScale), reset once so the slider tracks 1.00x..1.75x accurately
        if (_wasCropFill)
        {
            _wasCropFill = false;
            _currentZoomStep = 0;
            SendZoomShortcut(0);
            Thread.Sleep(25);
        }

        int delta = targetStep - _currentZoomStep;
        if (delta == 0)
        {
            return;
        }

        int action = delta > 0 ? 1 : -1;
        int count = Math.Abs(delta);
        for (int i = 0; i < count; i++)
        {
            SendZoomShortcut(action);
            if (i + 1 < count)
            {
                Thread.Sleep(18);
            }
        }
        _currentZoomStep = targetStep;
    }

    public void StepVideoZoom(int direction)
    {
        if (direction == 0)
        {
            return;
        }
        int step = direction > 0 ? 1 : -1;
        _wasCropFill = false;
        _currentZoomStep = Math.Clamp(_currentZoomStep + step, 0, 15);
        SendZoomShortcut(step);
    }

    private static void ApplyVideoZoomMode(int mode)
    {
        if (!ForegroundAppDetector.IsForegroundWindowFullscreen())
        {
            TapKey(VK_F, extended: false);
            Thread.Sleep(90);
        }
        SendZoomShortcut(mode);
    }

    private static void SendZoomShortcut(int mode)
    {
        if (ForegroundAppDetector.DetectVideoTarget() == VideoTargetApp.Mpv)
        {
            ushort fKey = mode switch
            {
                -1 => VK_F6,
                1 => VK_F8,
                2 => VK_F9,
                _ => VK_F7
            };
            SendMultiChord(VK_CONTROL, VK_MENU, fKey, extended: false);
        }
        else
        {
            ushort numKey = mode switch
            {
                -1 => VK_6,
                1 => VK_8,
                2 => VK_9,
                _ => VK_7
            };
            SendMultiChord(VK_MENU, VK_SHIFT, numKey, extended: false);
        }
    }

    public void TapEnter() => TapKey(VK_RETURN, extended: false);

    public void TapBackspace(int count = 1)
    {
        if (count <= 0)
        {
            return;
        }

        int capped = Math.Min(count, 200);
        var inputs = new List<INPUT>(capped * 2);
        for (int i = 0; i < capped; i++)
        {
            inputs.Add(MakeKey(VK_BACK, 0));
            inputs.Add(MakeKey(VK_BACK, KEYEVENTF_KEYUP));
        }
        SendInputs(inputs.ToArray());
    }

    public void SelectAll() => SendChord(VK_CONTROL, VK_A, secondExtended: false);

    public void TypeText(string text)
    {
        if (string.IsNullOrEmpty(text))
        {
            return;
        }

        var inputs = new List<INPUT>(text.Length * 2);
        foreach (char ch in text)
        {
            if (ch == '\r')
            {
                continue;
            }
            if (ch == '\n')
            {
                inputs.Add(MakeKey(VK_RETURN, 0));
                inputs.Add(MakeKey(VK_RETURN, KEYEVENTF_KEYUP));
                continue;
            }

            inputs.Add(MakeUnicodeKey(ch, 0));
            inputs.Add(MakeUnicodeKey(ch, KEYEVENTF_KEYUP));
        }

        if (inputs.Count > 0)
        {
            SendInputs(inputs.ToArray());
        }
    }

    private static void TapKey(ushort vk, bool extended)
    {
        uint ext = extended ? KEYEVENTF_EXTENDEDKEY : 0;
        SendInputs(
            MakeKey(vk, ext),
            MakeKey(vk, ext | KEYEVENTF_KEYUP));
    }

    private static void SendChord(ushort modVk, ushort keyVk, bool secondExtended)
    {
        uint ext = secondExtended ? KEYEVENTF_EXTENDEDKEY : 0;
        SendInputs(
            MakeKey(modVk, 0),
            MakeKey(keyVk, ext),
            MakeKey(keyVk, ext | KEYEVENTF_KEYUP),
            MakeKey(modVk, KEYEVENTF_KEYUP));
    }

    private static readonly string[] TwinkleTrayCandidates =
    {
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "twinkle-tray", "Twinkle Tray.exe"),
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Twinkle Tray", "Twinkle Tray.exe")
    };

    private static int? _cachedExternalMonitorNum;
    private static long _lastMonitorScanTicks;

    private static string? FindTwinkleTrayExe()
    {
        foreach (string exe in TwinkleTrayCandidates)
        {
            if (File.Exists(exe)) return exe;
        }
        return null;
    }

    private static int? DetectExternalDdcMonitorNum(string twinkleExe)
    {
        long now = Environment.TickCount64;
        if (now - _lastMonitorScanTicks < 5000)
        {
            return _cachedExternalMonitorNum;
        }
        _lastMonitorScanTicks = now;
        _cachedExternalMonitorNum = null;

        try
        {
            using var proc = new System.Diagnostics.Process
            {
                StartInfo = new System.Diagnostics.ProcessStartInfo
                {
                    FileName = twinkleExe,
                    Arguments = "--List",
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true
                }
            };
            proc.Start();
            string output = proc.StandardOutput.ReadToEnd();
            proc.WaitForExit(1500);

            int? currentNum = null;
            foreach (string raw in output.Split('\n'))
            {
                string line = raw.Trim();
                if (line.StartsWith("MonitorNum:", StringComparison.OrdinalIgnoreCase))
                {
                    if (int.TryParse(line["MonitorNum:".Length..].Trim(), out int n))
                    {
                        currentNum = n;
                    }
                }
                else if (line.StartsWith("Type:", StringComparison.OrdinalIgnoreCase) && currentNum.HasValue)
                {
                    string type = line["Type:".Length..].Trim();
                    if (type.Equals("ddcci", StringComparison.OrdinalIgnoreCase))
                    {
                        _cachedExternalMonitorNum = currentNum.Value;
                        break;
                    }
                }
            }
        }
        catch
        {
            // Ignore scan failure
        }

        return _cachedExternalMonitorNum;
    }

    private static void AdjustBrightness(int deltaPercent)
    {
        // Prefer Twinkle Tray CLI when installed:
        // If an external DDC/CI monitor is connected, control ONLY that external monitor;
        // otherwise control the internal laptop panel.
        string? twinkleExe = FindTwinkleTrayExe();
        if (twinkleExe != null)
        {
            try
            {
                int? extNum = DetectExternalDdcMonitorNum(twinkleExe);
                string targetArg = extNum.HasValue ? $"--MonitorNum={extNum.Value}" : "--All";
                string sign = deltaPercent >= 0 ? "+" : "";
                var psi = new System.Diagnostics.ProcessStartInfo
                {
                    FileName = twinkleExe,
                    Arguments = $"{targetArg} --Offset={sign}{deltaPercent} --Overlay",
                    UseShellExecute = false,
                    CreateNoWindow = true
                };
                System.Diagnostics.Process.Start(psi);
                return;
            }
            catch
            {
                // Fall through to native WMI fallback
            }
        }

        // General fallback: native Windows WMI backlight control for laptop panels
        try
        {
            using var query = new ManagementObjectSearcher(
                new ManagementScope(@"\\.\root\WMI"),
                new ObjectQuery("SELECT CurrentBrightness FROM WmiMonitorBrightness"));
            int current = -1;
            foreach (ManagementObject obj in query.Get())
            {
                current = Convert.ToInt32(obj["CurrentBrightness"]);
                break;
            }
            if (current < 0)
            {
                return;
            }

            int next = Math.Clamp(current + deltaPercent, 0, 100);
            using var methods = new ManagementObjectSearcher(
                new ManagementScope(@"\\.\root\WMI"),
                new ObjectQuery("SELECT * FROM WmiMonitorBrightnessMethods"));
            foreach (ManagementObject m in methods.Get())
            {
                m.InvokeMethod("WmiSetBrightness", new object[] { 1u, (byte)next });
                break;
            }
        }
        catch
        {
            // Ignore on external monitors / desktops without WMI backlight support
        }
    }

    private static void ReleaseStaleModifiers()
    {
        ushort[] mods = { VK_MENU, VK_CONTROL, VK_SHIFT };
        var releases = new List<INPUT>(3);
        foreach (ushort vk in mods)
        {
            if ((GetAsyncKeyState(vk) & 0x8000) != 0)
            {
                releases.Add(MakeKey(vk, KEYEVENTF_KEYUP));
            }
        }
        if (releases.Count > 0)
        {
            SendInputs(releases.ToArray());
            Thread.Sleep(8);
        }
    }

    private static void SendMultiChord(ushort mod1Vk, ushort mod2Vk, ushort keyVk, bool extended)
    {
        uint ext = extended ? KEYEVENTF_EXTENDEDKEY : 0;
        SendInputs(
            MakeKey(mod1Vk, 0),
            MakeKey(mod2Vk, 0),
            MakeKey(keyVk, ext));
        Thread.Sleep(12);
        SendInputs(
            MakeKey(keyVk, ext | KEYEVENTF_KEYUP),
            MakeKey(mod2Vk, KEYEVENTF_KEYUP),
            MakeKey(mod1Vk, KEYEVENTF_KEYUP));
    }

    private static void SendMouse(int dx, int dy, uint mouseData, uint dwFlags)
    {
        SendInputs(MakeMouse(dx, dy, mouseData, dwFlags));
    }

    private static INPUT MakeMouse(int dx, int dy, uint mouseData, uint dwFlags)
    {
        return new INPUT
        {
            type = INPUT_MOUSE,
            u = new INPUTUNION
            {
                mi = new MOUSEINPUT
                {
                    dx = dx,
                    dy = dy,
                    mouseData = mouseData,
                    dwFlags = dwFlags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
    }

    private static INPUT MakeUnicodeKey(char ch, uint dwFlags)
    {
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new INPUTUNION
            {
                ki = new KEYBDINPUT
                {
                    wVk = 0,
                    wScan = ch,
                    dwFlags = KEYEVENTF_UNICODE | dwFlags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
    }

    private static INPUT MakeKey(ushort vk, uint dwFlags)
    {
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new INPUTUNION
            {
                ki = new KEYBDINPUT
                {
                    wVk = vk,
                    wScan = 0,
                    dwFlags = dwFlags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
    }

    private static void SendInputs(params INPUT[] inputs)
    {
        if (inputs.Length == 0)
        {
            return;
        }
        _ = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }
}
