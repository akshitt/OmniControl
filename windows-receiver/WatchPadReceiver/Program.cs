using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace WatchPadReceiver;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Any(a => string.Equals(a, "--self-test", StringComparison.OrdinalIgnoreCase)))
        {
            return SelfTestRunner.Run();
        }

        if (args.Any(a => string.Equals(a, "--diag-bt", StringComparison.OrdinalIgnoreCase)))
        {
            var settings = AppSettings.Load();
            var injector = new InputInjector();
            using var voiceManager = new VoiceModelManager();
            using var server = new BluetoothRfcommServer(settings, injector);
            using var audioServer = new BluetoothAudioServer(settings, injector, voiceManager, () => false);
            server.Start();
            audioServer.Start();
            Thread.Sleep(2500);
            var st = server.CurrentStatus;
            string line = $"STATE={st.State} | AUDIO={audioServer.IsListeningOnRfcomm} | DEVICE={st.DeviceName} | PROFILE={st.ActiveProfile} | DETAIL={st.DetailMessage} | AUDIO_DETAIL={audioServer.LastDetail}";
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WatchPadReceiver");
            Directory.CreateDirectory(dir);
            File.WriteAllText(Path.Combine(dir, "diag.txt"), line + Environment.NewLine);
            Console.WriteLine(line);
            return st.State == ConnectionState.Listening && audioServer.IsListeningOnRfcomm ? 0 : 1;
        }

        using var singleInstance = new Mutex(initiallyOwned: true, "Global\\WatchPadReceiver_SingleInstance_Mutex", out bool isNew);
        if (!isNew)
        {
            return 0;
        }

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayApplicationContext());
        return 0;
    }
}

internal sealed class TrayApplicationContext : ApplicationContext
{
    private readonly AppSettings _settings;
    private readonly InputInjector _injector;
    private readonly VoiceModelManager _voiceManager;
    private readonly BluetoothRfcommServer _server;
    private readonly BluetoothAudioServer _audioServer;
    private readonly SettingsPopoverForm _popover;
    private readonly NotifyIcon _trayIcon;
    private readonly ToolStripMenuItem _pauseMenuItem;
    private readonly GlobalHotkeyWindow _hotkeyWindow;
    private Icon? _currentIcon;

    public TrayApplicationContext()
    {
        _settings = AppSettings.Load();
        _injector = new InputInjector();
        _voiceManager = new VoiceModelManager();
        _server = new BluetoothRfcommServer(_settings, _injector);
        _audioServer = new BluetoothAudioServer(_settings, _injector, _voiceManager, () => _server.IsPaused);
        _popover = new SettingsPopoverForm(_settings, TogglePause, QuitApplication, OnVoiceSettingsChanged);
        // Ensure handle is created on the UI thread so background server events always marshal cleanly
        _ = _popover.Handle;

        var menu = new ContextMenuStrip();
        var openItem = new ToolStripMenuItem("Open Settings", null, (_, _) => _popover.PositionNearTrayAndToggle());
        _pauseMenuItem = new ToolStripMenuItem("Pause Input", null, (_, _) => TogglePause());
        var quitItem = new ToolStripMenuItem("Quit WatchPadReceiver", null, (_, _) => QuitApplication());
        menu.Items.Add(openItem);
        menu.Items.Add(_pauseMenuItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(quitItem);

        _currentIcon = TrayIconFactory.CreateStatusIcon(ConnectionState.Starting, isPaused: false);
        _trayIcon = new NotifyIcon
        {
            Icon = _currentIcon,
            Text = "WatchPad Receiver — Starting...",
            ContextMenuStrip = menu,
            Visible = true
        };
        _trayIcon.MouseClick += (_, e) =>
        {
            if (e.Button == MouseButtons.Left)
            {
                _popover.PositionNearTrayAndToggle();
            }
        };

        _server.StatusChanged += OnServerStatusChanged;
        _server.BezelModeChangedByWatch += _ => OnServerStatusChanged(_server.CurrentStatus);
        _voiceManager.StatusChanged += _ => OnServerStatusChanged(_server.CurrentStatus);

        RefreshUi(_server.CurrentStatus);
        _server.Start();
        _audioServer.Start();
        _hotkeyWindow = new GlobalHotkeyWindow(
            onFrameAnalyze: FrameAnalyzerBridge.TriggerCaptureAndAnalyze,
            onZoomOut: () => _injector.StepVideoZoom(-1),
            onZoomIn: () => _injector.StepVideoZoom(1));
        _ = Task.Run(() => _voiceManager.EnsureLoadedAsync(_settings.WhisperModel, _settings.VoiceEnabled));
    }

    private void OnVoiceSettingsChanged()
    {
        _ = Task.Run(() => _voiceManager.EnsureLoadedAsync(_settings.WhisperModel, _settings.VoiceEnabled));
        RefreshUi(_server.CurrentStatus);
    }

    private void OnServerStatusChanged(ServerStatus status)
    {
        if (_popover.IsDisposed || !_popover.IsHandleCreated)
        {
            return;
        }

        if (_popover.InvokeRequired)
        {
            try { _popover.BeginInvoke(() => RefreshUi(status)); } catch { }
        }
        else
        {
            RefreshUi(status);
        }
    }

    private void RefreshUi(ServerStatus status)
    {
        bool paused = _server.IsPaused;
        Icon nextIcon = TrayIconFactory.CreateStatusIcon(status.State, paused);
        Icon? oldIcon = _currentIcon;
        _currentIcon = nextIcon;
        _trayIcon.Icon = nextIcon;
        oldIcon?.Dispose();

        string stateText = paused
            ? "Paused"
            : status.State switch
            {
                ConnectionState.Connected => $"Connected: {status.DeviceName}",
                ConnectionState.BluetoothUnavailable => "Bluetooth unavailable",
                ConnectionState.Listening => "Listening for watch",
                _ => "Starting..."
            };

        string tooltip = $"WatchPad — {stateText}";
        _trayIcon.Text = tooltip.Length > 63 ? tooltip[..63] : tooltip;
        _pauseMenuItem.Text = paused ? "Resume Input" : "Pause Input";

        _popover.UpdateView(status, _voiceManager.CurrentStatus, paused);
    }

    private void TogglePause()
    {
        _server.IsPaused = !_server.IsPaused;
        RefreshUi(_server.CurrentStatus);
    }

    private void QuitApplication()
    {
        _trayIcon.Visible = false;
        _hotkeyWindow.Dispose();
        _audioServer.Dispose();
        _server.Dispose();
        _voiceManager.Dispose();
        _popover.Close();
        _popover.Dispose();
        _trayIcon.Dispose();
        _currentIcon?.Dispose();
        ExitThread();
    }
}

internal sealed class GlobalHotkeyWindow : NativeWindow, IDisposable
{
    private const int WM_HOTKEY = 0x0312;
    private const int HOTKEY_ID_FRAME_ANALYZE = 0x4652;
    private const int HOTKEY_ID_ZOOM_OUT = 0x4653;
    private const int HOTKEY_ID_ZOOM_IN = 0x4654;
    private const uint MOD_CONTROL = 0x0002;
    private const uint MOD_SHIFT = 0x0004;
    private const uint MOD_NOREPEAT = 0x4000;
    private const uint VK_1 = 0x31;
    private const uint VK_2 = 0x32;
    private const uint VK_3 = 0x33;

    private readonly Action _onFrameAnalyze;
    private readonly Action _onZoomOut;
    private readonly Action _onZoomIn;
    private readonly List<int> _registeredIds = new();

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);

    public GlobalHotkeyWindow(Action onFrameAnalyze, Action onZoomOut, Action onZoomIn)
    {
        _onFrameAnalyze = onFrameAnalyze;
        _onZoomOut = onZoomOut;
        _onZoomIn = onZoomIn;
        CreateHandle(new CreateParams());

        uint mods = MOD_CONTROL | MOD_SHIFT | MOD_NOREPEAT;
        Register(HOTKEY_ID_FRAME_ANALYZE, mods, VK_1, "Ctrl+Shift+1 (Frame Analyzer)");
        Register(HOTKEY_ID_ZOOM_OUT, mods, VK_2, "Ctrl+Shift+2 (Zoom Out -0.05x)");
        Register(HOTKEY_ID_ZOOM_IN, mods, VK_3, "Ctrl+Shift+3 (Zoom In +0.05x)");
    }

    private void Register(int id, uint mods, uint vk, string label)
    {
        if (RegisterHotKey(Handle, id, mods, vk))
        {
            _registeredIds.Add(id);
            Log($"Registered global hotkey {label}");
        }
        else
        {
            Log($"Failed to register {label} (Win32 error {Marshal.GetLastWin32Error()})");
        }
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_HOTKEY)
        {
            switch (m.WParam.ToInt32())
            {
                case HOTKEY_ID_FRAME_ANALYZE:
                    _onFrameAnalyze();
                    break;
                case HOTKEY_ID_ZOOM_OUT:
                    _onZoomOut();
                    break;
                case HOTKEY_ID_ZOOM_IN:
                    _onZoomIn();
                    break;
            }
        }
        base.WndProc(ref m);
    }

    public void Dispose()
    {
        foreach (int id in _registeredIds)
        {
            _ = UnregisterHotKey(Handle, id);
        }
        _registeredIds.Clear();
        if (Handle != IntPtr.Zero)
        {
            DestroyHandle();
        }
    }

    private static void Log(string msg)
    {
        try
        {
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WatchPadReceiver");
            Directory.CreateDirectory(dir);
            File.AppendAllText(Path.Combine(dir, "receiver.log"), $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} [Hotkey] {msg}{Environment.NewLine}");
        }
        catch
        {
            // ignore logging error
        }
    }
}
