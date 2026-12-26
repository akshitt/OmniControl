using System.Drawing;
using System.Windows.Forms;

namespace WatchPadReceiver;

public sealed class SettingsPopoverForm : Form
{
    private static readonly Color BgDark = Color.FromArgb(11, 17, 32);
    private static readonly Color CardDark = Color.FromArgb(22, 32, 51);
    private static readonly Color BorderDark = Color.FromArgb(45, 58, 82);
    private static readonly Color TextPrimary = Color.FromArgb(241, 245, 249);
    private static readonly Color TextMuted = Color.FromArgb(148, 163, 184);
    private static readonly Color AccentCyan = Color.FromArgb(56, 189, 248);
    private static readonly Color AccentGreen = Color.FromArgb(34, 197, 94);
    private static readonly Color AccentAmber = Color.FromArgb(245, 158, 11);
    private static readonly Color AccentRed = Color.FromArgb(239, 68, 68);

    private readonly AppSettings _settings;
    private readonly Action _onTogglePause;
    private readonly Action _onQuit;
    private readonly Action _onVoiceSettingsChanged;

    private readonly Label _statusPill;
    private readonly Label _deviceLabel;
    private readonly Label _profileLabel;
    private readonly Label _voiceStatusLabel;
    private readonly Label _cursorValLabel;
    private readonly TrackBar _cursorSlider;
    private readonly Label _scrollValLabel;
    private readonly TrackBar _scrollSlider;
    private readonly CheckBox _naturalScrollCheck;
    private readonly CheckBox _appAwareCheck;
    private readonly CheckBox _voiceEnabledCheck;
    private readonly CheckBox _voiceCommandsCheck;
    private readonly ComboBox _whisperModelBox;
    private readonly CheckBox _startWithWindowsCheck;
    private readonly Button _pauseButton;
    private readonly Button _quitButton;

    private bool _suppressEvents;

    public SettingsPopoverForm(
        AppSettings settings,
        Action onTogglePause,
        Action onQuit,
        Action onVoiceSettingsChanged)
    {
        _settings = settings;
        _onTogglePause = onTogglePause;
        _onQuit = onQuit;
        _onVoiceSettingsChanged = onVoiceSettingsChanged;

        FormBorderStyle = FormBorderStyle.None;
        StartPosition = FormStartPosition.Manual;
        ShowInTaskbar = false;
        TopMost = true;
        BackColor = BgDark;
        ForeColor = TextPrimary;
        Font = new Font("Segoe UI", 9.5f, FontStyle.Regular);
        Size = new Size(340, 520);
        DoubleBuffered = true;

        // Header
        var titleLabel = new Label
        {
            Text = "WatchPad Receiver",
            Font = new Font("Segoe UI Semibold", 11.5f, FontStyle.Bold),
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(16, 14)
        };
        Controls.Add(titleLabel);

        _statusPill = new Label
        {
            Text = "LISTENING",
            Font = new Font("Segoe UI", 8f, FontStyle.Bold),
            ForeColor = BgDark,
            BackColor = AccentAmber,
            TextAlign = ContentAlignment.MiddleCenter,
            Size = new Size(92, 22),
            Location = new Point(Width - 108, 14)
        };
        Controls.Add(_statusPill);

        // Status Card
        var statusCard = new Panel
        {
            BackColor = CardDark,
            Location = new Point(16, 48),
            Size = new Size(Width - 32, 82)
        };
        Controls.Add(statusCard);

        _deviceLabel = new Label
        {
            Text = "Waiting for watch...",
            Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
            ForeColor = TextPrimary,
            AutoEllipsis = true,
            Location = new Point(12, 8),
            Size = new Size(statusCard.Width - 24, 20)
        };
        statusCard.Controls.Add(_deviceLabel);

        _profileLabel = new Label
        {
            Text = "Bezel: AUTO  •  Active: SCROLL",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = AccentCyan,
            Location = new Point(12, 31),
            Size = new Size(statusCard.Width - 24, 18)
        };
        statusCard.Controls.Add(_profileLabel);

        _voiceStatusLabel = new Label
        {
            Text = "Voice: Initializing...",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = TextMuted,
            AutoEllipsis = true,
            Location = new Point(12, 53),
            Size = new Size(statusCard.Width - 24, 18)
        };
        statusCard.Controls.Add(_voiceStatusLabel);

        // Cursor Speed
        var cursorTitle = new Label
        {
            Text = "Cursor Speed",
            ForeColor = TextMuted,
            AutoSize = true,
            Location = new Point(16, 142)
        };
        Controls.Add(cursorTitle);

        _cursorValLabel = new Label
        {
            Text = $"{_settings.CursorSpeed:0.0}x",
            ForeColor = AccentCyan,
            Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
            TextAlign = ContentAlignment.MiddleRight,
            Size = new Size(54, 18),
            Location = new Point(Width - 70, 142)
        };
        Controls.Add(_cursorValLabel);

        _cursorSlider = new TrackBar
        {
            Minimum = 3,
            Maximum = 40,
            Value = Math.Clamp((int)Math.Round(_settings.CursorSpeed * 10), 3, 40),
            TickStyle = TickStyle.None,
            BackColor = BgDark,
            Location = new Point(12, 162),
            Size = new Size(Width - 24, 32)
        };
        _cursorSlider.ValueChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.CursorSpeed = _cursorSlider.Value / 10.0;
            _cursorValLabel.Text = $"{_settings.CursorSpeed:0.0}x";
            _settings.Save();
        };
        Controls.Add(_cursorSlider);

        // Scroll Speed
        var scrollTitle = new Label
        {
            Text = "Scroll Speed",
            ForeColor = TextMuted,
            AutoSize = true,
            Location = new Point(16, 200)
        };
        Controls.Add(scrollTitle);

        _scrollValLabel = new Label
        {
            Text = $"{_settings.ScrollSpeed:0.0}x",
            ForeColor = AccentCyan,
            Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
            TextAlign = ContentAlignment.MiddleRight,
            Size = new Size(54, 18),
            Location = new Point(Width - 70, 200)
        };
        Controls.Add(_scrollValLabel);

        _scrollSlider = new TrackBar
        {
            Minimum = 3,
            Maximum = 30,
            Value = Math.Clamp((int)Math.Round(_settings.ScrollSpeed * 10), 3, 30),
            TickStyle = TickStyle.None,
            BackColor = BgDark,
            Location = new Point(12, 220),
            Size = new Size(Width - 24, 32)
        };
        _scrollSlider.ValueChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.ScrollSpeed = _scrollSlider.Value / 10.0;
            _scrollValLabel.Text = $"{_settings.ScrollSpeed:0.0}x";
            _settings.Save();
        };
        Controls.Add(_scrollSlider);

        // Checkboxes
        _naturalScrollCheck = new CheckBox
        {
            Text = "2-Finger Up → Scrollbar Down",
            Checked = _settings.NaturalScroll,
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(18, 262)
        };
        _naturalScrollCheck.CheckedChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.NaturalScroll = _naturalScrollCheck.Checked;
            _settings.Save();
        };
        Controls.Add(_naturalScrollCheck);

        _appAwareCheck = new CheckBox
        {
            Text = "App-Aware Bezel Profiles",
            Checked = _settings.AppAwareBezel,
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(18, 290)
        };
        _appAwareCheck.CheckedChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.AppAwareBezel = _appAwareCheck.Checked;
            _settings.Save();
        };
        Controls.Add(_appAwareCheck);

        _voiceEnabledCheck = new CheckBox
        {
            Text = "Voice Dictation (Watch Mic)",
            Checked = _settings.VoiceEnabled,
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(18, 318)
        };
        _voiceEnabledCheck.CheckedChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.VoiceEnabled = _voiceEnabledCheck.Checked;
            _settings.Save();
            _onVoiceSettingsChanged();
        };
        Controls.Add(_voiceEnabledCheck);

        _voiceCommandsCheck = new CheckBox
        {
            Text = "Voice Commands (Enter, Backspace, Alt+Tab)",
            Checked = _settings.VoiceCommandsEnabled,
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(18, 346)
        };
        _voiceCommandsCheck.CheckedChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            _settings.VoiceCommandsEnabled = _voiceCommandsCheck.Checked;
            _settings.Save();
        };
        Controls.Add(_voiceCommandsCheck);

        var modelTitle = new Label
        {
            Text = "Whisper Model",
            ForeColor = TextMuted,
            AutoSize = true,
            Location = new Point(18, 380)
        };
        Controls.Add(modelTitle);

        _whisperModelBox = new ComboBox
        {
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = CardDark,
            ForeColor = TextPrimary,
            FlatStyle = FlatStyle.Flat,
            Location = new Point(Width - 136, 376),
            Size = new Size(120, 26)
        };
        _whisperModelBox.Items.AddRange(new object[] { "base.en", "tiny.en" });
        _whisperModelBox.SelectedItem = VoiceModelManager.NormalizeModelKey(_settings.WhisperModel);
        _whisperModelBox.SelectedIndexChanged += (_, _) =>
        {
            if (_suppressEvents || _whisperModelBox.SelectedItem is not string chosen) return;
            _settings.WhisperModel = chosen;
            _settings.Save();
            _onVoiceSettingsChanged();
        };
        Controls.Add(_whisperModelBox);

        _startWithWindowsCheck = new CheckBox
        {
            Text = "Start with Windows",
            Checked = AppSettings.GetStartWithWindows(),
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(18, 416)
        };
        _startWithWindowsCheck.CheckedChanged += (_, _) =>
        {
            if (_suppressEvents) return;
            bool ok = AppSettings.SetStartWithWindows(_startWithWindowsCheck.Checked);
            if (!ok)
            {
                _suppressEvents = true;
                _startWithWindowsCheck.Checked = AppSettings.GetStartWithWindows();
                _suppressEvents = false;
            }
        };
        Controls.Add(_startWithWindowsCheck);

        // Footer buttons
        int btnWidth = (Width - 44) / 2;
        _pauseButton = new Button
        {
            Text = "Pause",
            FlatStyle = FlatStyle.Flat,
            BackColor = CardDark,
            ForeColor = TextPrimary,
            Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
            Location = new Point(16, 462),
            Size = new Size(btnWidth, 38),
            Cursor = Cursors.Hand
        };
        _pauseButton.FlatAppearance.BorderColor = BorderDark;
        _pauseButton.Click += (_, _) => _onTogglePause();
        Controls.Add(_pauseButton);

        _quitButton = new Button
        {
            Text = "Quit",
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(69, 26, 35),
            ForeColor = Color.FromArgb(254, 202, 202),
            Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
            Location = new Point(28 + btnWidth, 462),
            Size = new Size(btnWidth, 38),
            Cursor = Cursors.Hand
        };
        _quitButton.FlatAppearance.BorderColor = Color.FromArgb(127, 29, 29);
        _quitButton.Click += (_, _) => _onQuit();
        Controls.Add(_quitButton);

        Deactivate += (_, _) => Hide();
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        using var borderPen = new Pen(BorderDark, 1);
        e.Graphics.DrawRectangle(borderPen, 0, 0, Width - 1, Height - 1);
    }

    public void UpdateView(ServerStatus status, VoiceStatus voiceStatus, bool isPaused)
    {
        if (InvokeRequired)
        {
            BeginInvoke(() => UpdateView(status, voiceStatus, isPaused));
            return;
        }

        if (isPaused)
        {
            _statusPill.Text = "PAUSED";
            _statusPill.BackColor = TextMuted;
            _statusPill.ForeColor = BgDark;
        }
        else
        {
            switch (status.State)
            {
                case ConnectionState.Connected:
                    _statusPill.Text = "CONNECTED";
                    _statusPill.BackColor = AccentGreen;
                    _statusPill.ForeColor = BgDark;
                    break;
                case ConnectionState.BluetoothUnavailable:
                    _statusPill.Text = "BT OFF";
                    _statusPill.BackColor = AccentRed;
                    _statusPill.ForeColor = TextPrimary;
                    break;
                default:
                    _statusPill.Text = "LISTENING";
                    _statusPill.BackColor = AccentAmber;
                    _statusPill.ForeColor = BgDark;
                    break;
            }
        }

        _deviceLabel.Text = status.DeviceName;
        _profileLabel.Text = $"Bezel: {_settings.BezelMode.ToString().ToUpperInvariant()}  •  Active: {status.ActiveProfile.ToString().ToUpperInvariant()}";
        _voiceStatusLabel.Text = voiceStatus.DetailMessage;
        _voiceStatusLabel.ForeColor = voiceStatus.State switch
        {
            VoiceEngineState.Listening or VoiceEngineState.Processing => AccentRed,
            VoiceEngineState.Ready => AccentGreen,
            VoiceEngineState.Error => AccentRed,
            VoiceEngineState.Downloading or VoiceEngineState.Loading => AccentAmber,
            _ => TextMuted
        };
        _pauseButton.Text = isPaused ? "Resume" : "Pause";
    }

    public void PositionNearTrayAndToggle()
    {
        if (Visible)
        {
            Hide();
            return;
        }

        Rectangle workArea = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1920, 1040);
        int x = workArea.Right - Width - 12;
        int y = workArea.Bottom - Height - 12;
        Location = new Point(Math.Max(workArea.Left, x), Math.Max(workArea.Top, y));

        Show();
        Activate();
    }
}
