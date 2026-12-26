using System.Text;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;

namespace WatchPadReceiver;

public sealed class BluetoothAudioServer : IDisposable
{
    private const uint SdpServiceNameAttributeId = 0x0100;
    private const byte SdpServiceNameAttributeType = 0x25;

    private readonly AppSettings _settings;
    private readonly InputInjector _injector;
    private readonly VoiceModelManager _voiceManager;
    private readonly Func<bool> _isPaused;
    private readonly object _clientLock = new();

    private CancellationTokenSource? _serverCts;
    private RfcommServiceProvider? _provider;
    private StreamSocketListener? _listener;
    private StreamSocket? _activeSocket;
    private CancellationTokenSource? _activeClientCts;
    private bool _disposed;

    public bool IsListeningOnRfcomm { get; private set; }
    public string LastDetail { get; private set; } = "Starting OmniControl Audio...";

    public BluetoothAudioServer(
        AppSettings settings,
        InputInjector injector,
        VoiceModelManager voiceManager,
        Func<bool> isPaused)
    {
        _settings = settings;
        _injector = injector;
        _voiceManager = voiceManager;
        _isPaused = isPaused;
    }

    public void Start()
    {
        if (_disposed)
        {
            return;
        }

        _serverCts = new CancellationTokenSource();
        _ = RunServerLoopAsync(_serverCts.Token);
    }

    private async Task RunServerLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                await InitializeRfcommListenerAsync().ConfigureAwait(false);
                IsListeningOnRfcomm = true;
                LastDetail = $"Advertising {Protocol.AudioServiceName} ({Protocol.AudioServiceUuid})";
                LogLine($"[Audio] {LastDetail}");

                await Task.Delay(Timeout.Infinite, ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                IsListeningOnRfcomm = false;
                LastDetail = $"Audio RFCOMM unavailable ({ex.Message})";
                LogLine($"[Audio] {LastDetail}");
                CleanupListener();

                try
                {
                    await Task.Delay(TimeSpan.FromSeconds(5), ct).ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    break;
                }
            }
        }
    }

    private async Task InitializeRfcommListenerAsync()
    {
        CleanupListener();

        RfcommServiceId serviceId = RfcommServiceId.FromUuid(Protocol.AudioServiceUuid);
        _provider = await RfcommServiceProvider.CreateAsync(serviceId);

        _listener = new StreamSocketListener();
        _listener.ConnectionReceived += OnConnectionReceived;

        await _listener.BindServiceNameAsync(
            _provider.ServiceId.AsString(),
            SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication);

        AttachSdpServiceName(_provider, Protocol.AudioServiceName);
        _provider.StartAdvertising(_listener, true);
    }

    private static void AttachSdpServiceName(RfcommServiceProvider provider, string serviceName)
    {
        byte[] nameBytes = Encoding.UTF8.GetBytes(serviceName);
        using var writer = new DataWriter();
        writer.WriteByte(SdpServiceNameAttributeType);
        writer.WriteByte((byte)nameBytes.Length);
        writer.WriteBytes(nameBytes);
        provider.SdpRawAttributes[SdpServiceNameAttributeId] = writer.DetachBuffer();
    }

    private void OnConnectionReceived(StreamSocketListener sender, StreamSocketListenerConnectionReceivedEventArgs args)
    {
        StreamSocket socket = args.Socket;
        CancellationTokenSource clientCts;

        lock (_clientLock)
        {
            try { _activeClientCts?.Cancel(); } catch { }
            try { _activeSocket?.Dispose(); } catch { }

            _activeSocket = socket;
            _activeClientCts = CancellationTokenSource.CreateLinkedTokenSource(_serverCts?.Token ?? CancellationToken.None);
            clientCts = _activeClientCts;
        }

        _ = HandleAudioStreamAsync(socket, clientCts.Token);
    }

    private async Task HandleAudioStreamAsync(StreamSocket socket, CancellationToken ct)
    {
        var vad = new VadSegmenter();
        bool needsLeadingSpace = false;
        int lastTypedLength = 0;

        LogLine("[Audio] Remote mic stream connected");
        if (_settings.VoiceEnabled)
        {
            _voiceManager.SetTransientState(VoiceEngineState.Listening, "Listening to remote mic...");
            _ = _voiceManager.EnsureLoadedAsync(_settings.WhisperModel, _settings.VoiceEnabled, ct);
        }

        try
        {
            using Stream inputStream = socket.InputStream.AsStreamForRead();
            byte[] buffer = new byte[4096];

            while (!ct.IsCancellationRequested)
            {
                int bytesRead = await inputStream.ReadAsync(buffer, ct).ConfigureAwait(false);
                if (bytesRead <= 0)
                {
                    break;
                }

                if (!_settings.VoiceEnabled || _isPaused())
                {
                    continue;
                }

                List<float[]> segments = vad.AddPcm16(buffer.AsSpan(0, bytesRead));
                foreach (float[] segment in segments)
                {
                    (needsLeadingSpace, lastTypedLength) = await ProcessSegmentAsync(
                        segment, needsLeadingSpace, lastTypedLength, ct).ConfigureAwait(false);
                }
            }

            // Flush trailing speech immediately when the watch closes the mic stream
            if (_settings.VoiceEnabled && !_isPaused() && !ct.IsCancellationRequested)
            {
                float[]? tail = vad.Flush();
                if (tail != null)
                {
                    await ProcessSegmentAsync(tail, needsLeadingSpace, lastTypedLength, ct).ConfigureAwait(false);
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Normal shutdown or superseded stream
        }
        catch (Exception ex)
        {
            LogLine($"[Audio] Stream ended: {ex.Message}");
        }
        finally
        {
            lock (_clientLock)
            {
                if (ReferenceEquals(_activeSocket, socket))
                {
                    _activeSocket = null;
                    _activeClientCts?.Dispose();
                    _activeClientCts = null;
                }
            }

            try { socket.Dispose(); } catch { }
            LogLine("[Audio] Remote mic stream closed");

            if (_settings.VoiceEnabled)
            {
                string model = VoiceModelManager.NormalizeModelKey(_settings.WhisperModel);
                _voiceManager.SetTransientState(VoiceEngineState.Ready, $"Voice ready ({model})");
            }
        }
    }

    private async Task<(bool NeedsLeadingSpace, int LastTypedLength)> ProcessSegmentAsync(
        float[] segment,
        bool needsLeadingSpace,
        int lastTypedLength,
        CancellationToken ct)
    {
        _voiceManager.SetTransientState(VoiceEngineState.Processing, "Transcribing...");
        string raw = await _voiceManager.TranscribeAsync(
            segment,
            _settings.WhisperModel,
            _settings.VoiceEnabled,
            ct).ConfigureAwait(false);

        if (_settings.VoiceEnabled)
        {
            _voiceManager.SetTransientState(VoiceEngineState.Listening, "Listening to remote mic...");
        }

        ParsedVoiceOutput parsed = VoiceCommandParser.Parse(raw, _settings.VoiceCommandsEnabled);
        if (string.IsNullOrEmpty(parsed.TextToType) && parsed.Command == VoiceCommandKind.None)
        {
            return (needsLeadingSpace, lastTypedLength);
        }

        int newLastTypedLength = lastTypedLength;
        bool newNeedsSpace = needsLeadingSpace;

        if (!string.IsNullOrEmpty(parsed.TextToType))
        {
            string toType = newNeedsSpace ? " " + parsed.TextToType : parsed.TextToType;
            _injector.TypeText(toType);
            newLastTypedLength = toType.Length;
            newNeedsSpace = true;
            LogLine($"[Audio] Typed {toType.Length} chars");
        }

        switch (parsed.Command)
        {
            case VoiceCommandKind.Enter:
                _injector.TapEnter();
                newNeedsSpace = false;
                newLastTypedLength = 0;
                break;

            case VoiceCommandKind.Backspace:
                _injector.TapBackspace(1);
                newNeedsSpace = false;
                newLastTypedLength = 0;
                break;

            case VoiceCommandKind.UndoLastPhrase:
                if (newLastTypedLength > 0)
                {
                    _injector.TapBackspace(newLastTypedLength);
                    newLastTypedLength = 0;
                    newNeedsSpace = false;
                }
                else
                {
                    _injector.TapBackspace(1);
                }
                break;

            case VoiceCommandKind.AltTab:
                _injector.SendHotkey(HotkeyAction.AltTab);
                break;

            case VoiceCommandKind.SelectAll:
                _injector.SelectAll();
                break;

            case VoiceCommandKind.Escape:
                _injector.SendHotkey(HotkeyAction.Esc);
                break;
        }

        return (newNeedsSpace, newLastTypedLength);
    }

    private void CleanupListener()
    {
        lock (_clientLock)
        {
            try { _activeClientCts?.Cancel(); } catch { }
            try { _activeClientCts?.Dispose(); } catch { }
            _activeClientCts = null;

            try { _activeSocket?.Dispose(); } catch { }
            _activeSocket = null;
        }

        try { _provider?.StopAdvertising(); } catch { }
        _provider = null;

        if (_listener != null)
        {
            _listener.ConnectionReceived -= OnConnectionReceived;
            try { _listener.Dispose(); } catch { }
            _listener = null;
        }
    }

    private static void LogLine(string message)
    {
        try
        {
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WatchPadReceiver");
            Directory.CreateDirectory(dir);
            string logPath = Path.Combine(dir, "receiver.log");
            File.AppendAllText(logPath, $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} {message}{Environment.NewLine}");
        }
        catch
        {
            // Never crash on logging
        }
    }

    public void Dispose()
    {
        if (_disposed)
        {
            return;
        }
        _disposed = true;
        try { _serverCts?.Cancel(); } catch { }
        CleanupListener();
        try { _serverCts?.Dispose(); } catch { }
        _serverCts = null;
    }
}
