using System.Text;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;

namespace WatchPadReceiver;

public enum ConnectionState
{
    Starting,
    Listening,
    Connected,
    BluetoothUnavailable,
    Stopped
}

public readonly record struct ServerStatus(
    ConnectionState State,
    string DeviceName,
    ActiveProfile ActiveProfile,
    string DetailMessage
);

public sealed class BluetoothRfcommServer : IDisposable
{
    private const uint SdpServiceNameAttributeId = 0x0100;
    private const byte SdpServiceNameAttributeType = 0x25; // Text string, 1-byte length prefix

    private readonly AppSettings _settings;
    private readonly InputInjector _injector;
    private readonly object _clientLock = new();

    private CancellationTokenSource? _serverCts;
    private RfcommServiceProvider? _provider;
    private StreamSocketListener? _listener;
    private StreamSocket? _activeSocket;
    private CancellationTokenSource? _activeClientCts;
    private bool _disposed;

    public volatile bool IsPaused;
    public ServerStatus CurrentStatus { get; private set; } = new(
        ConnectionState.Starting,
        "Waiting for watch...",
        ActiveProfile.Scroll,
        "Starting Bluetooth RFCOMM listener...");

    public event Action<ServerStatus>? StatusChanged;
    public event Action<BezelMode>? BezelModeChangedByWatch;

    public BluetoothRfcommServer(AppSettings settings, InputInjector injector)
    {
        _settings = settings;
        _injector = injector;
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
                await InitializeRfcommListenerAsync();
                UpdateStatus(
                    ConnectionState.Listening,
                    "Waiting for device...",
                    ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel),
                    $"Advertising {Protocol.ServiceName} ({Protocol.ServiceUuid})");

                // Listener stays alive until cancelled or torn down
                await Task.Delay(Timeout.Infinite, ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                CleanupListener();
                UpdateStatus(
                    ConnectionState.BluetoothUnavailable,
                    "No device",
                    ActiveProfile.Scroll,
                    $"Bluetooth unavailable ({ex.Message}). Retrying in 5s...");

                try
                {
                    await Task.Delay(TimeSpan.FromSeconds(5), ct);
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

        RfcommServiceId serviceId = RfcommServiceId.FromUuid(Protocol.ServiceUuid);
        _provider = await RfcommServiceProvider.CreateAsync(serviceId);

        _listener = new StreamSocketListener();
        _listener.ConnectionReceived += OnConnectionReceived;

        await _listener.BindServiceNameAsync(
            _provider.ServiceId.AsString(),
            SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication);

        AttachSdpServiceName(_provider, Protocol.ServiceName);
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
            // Close any previous stale client cleanly
            try { _activeClientCts?.Cancel(); } catch { }
            try { _activeSocket?.Dispose(); } catch { }

            _activeSocket = socket;
            _activeClientCts = CancellationTokenSource.CreateLinkedTokenSource(_serverCts?.Token ?? CancellationToken.None);
            clientCts = _activeClientCts;
        }

        _ = HandleClientAsync(socket, clientCts.Token);
    }

    private async Task HandleClientAsync(StreamSocket socket, CancellationToken ct)
    {
        string deviceName = await ResolveDeviceNameAsync(socket);
        _injector.ResetAccumulator();

        ActiveProfile initialProfile = ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel);
        UpdateStatus(ConnectionState.Connected, deviceName, initialProfile, $"Connected to {deviceName}");

        try
        {
            using Stream inputStream = socket.InputStream.AsStreamForRead();
            using Stream outputStream = socket.OutputStream.AsStreamForWrite();
            using var reader = new StreamReader(inputStream, Encoding.UTF8, detectEncodingFromByteOrderMarks: false, bufferSize: 1024, leaveOpen: true);
            using var writer = new StreamWriter(outputStream, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false), bufferSize: 256, leaveOpen: true)
            {
                AutoFlush = true
            };

            while (!ct.IsCancellationRequested)
            {
                string? line = await reader.ReadLineAsync(ct);
                if (line is null)
                {
                    break; // Clean remote disconnect
                }

                if (!Protocol.TryParse(line, out WatchPacket packet, out _))
                {
                    continue;
                }

                if (packet.Kind == PacketKind.Heartbeat)
                {
                    ActiveProfile active = ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel);
                    await writer.WriteAsync(Protocol.FormatHeartbeatReply(active));
                    await writer.FlushAsync();

                    if (CurrentStatus.ActiveProfile != active)
                    {
                        UpdateStatus(ConnectionState.Connected, deviceName, active, $"Connected to {deviceName}");
                    }
                    continue;
                }

                if (packet.Kind == PacketKind.BezelMode)
                {
                    _settings.BezelMode = packet.Mode;
                    _settings.Save();
                    BezelModeChangedByWatch?.Invoke(packet.Mode);

                    ActiveProfile updated = ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel);
                    UpdateStatus(ConnectionState.Connected, deviceName, updated, $"Connected to {deviceName}");
                    continue;
                }

                if (IsPaused)
                {
                    continue;
                }

                DispatchInputPacket(packet, deviceName);
            }
        }
        catch (OperationCanceledException)
        {
            // Shutdown or superseded by a newer connection
        }
        catch
        {
            // Remote socket dropped abruptly; fall through to clean disconnect
        }
        finally
        {
            bool wasCurrent;
            lock (_clientLock)
            {
                wasCurrent = ReferenceEquals(_activeSocket, socket);
                if (wasCurrent)
                {
                    _activeSocket = null;
                    _activeClientCts?.Dispose();
                    _activeClientCts = null;
                }
            }

            try { socket.Dispose(); } catch { }

            if (wasCurrent && !(_serverCts?.IsCancellationRequested ?? true))
            {
                ActiveProfile idleProfile = ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel);
                UpdateStatus(ConnectionState.Listening, "Waiting for device...", idleProfile, "Device disconnected — listening for reconnect...");
            }
        }
    }

    private void DispatchInputPacket(WatchPacket packet, string deviceName)
    {
        switch (packet.Kind)
        {
            case PacketKind.Move:
                _injector.MoveRelative(packet.Dx, packet.Dy, _settings.CursorSpeed);
                break;

            case PacketKind.Click:
                _injector.Click(packet.Button);
                break;

            case PacketKind.Down:
                _injector.ButtonDown(packet.Button);
                break;

            case PacketKind.Up:
                _injector.ButtonUp(packet.Button);
                break;

            case PacketKind.Scroll:
                int wheelDelta = Protocol.ComputeScrollWheelDelta(
                    packet.ScrollDelta,
                    _settings.ScrollSpeed,
                    _settings.NaturalScroll);
                _injector.ScrollVertical(wheelDelta);
                break;

            case PacketKind.Bezel:
                ActiveProfile profile = ForegroundAppDetector.DetectActiveProfile(_settings.BezelMode, _settings.AppAwareBezel);
                _injector.HandleBezel(packet.BezelSteps, profile, _settings.ScrollSpeed);
                if (CurrentStatus.ActiveProfile != profile)
                {
                    UpdateStatus(ConnectionState.Connected, deviceName, profile, $"Connected to {deviceName}");
                }
                break;

            case PacketKind.Hotkey:
                _injector.SendHotkey(packet.Hotkey);
                break;

            case PacketKind.Text:
                _injector.TypeText(packet.Text);
                break;

            case PacketKind.Zoom:
                _injector.ApplyZoomFactor(packet.ZoomFactor);
                break;

            case PacketKind.PinchZoom:
                int pinchDelta = (int)Math.Round(packet.ScrollDelta, MidpointRounding.AwayFromZero);
                _injector.PinchZoom(pinchDelta);
                break;
        }
    }

    private static async Task<string> ResolveDeviceNameAsync(StreamSocket socket)
    {
        try
        {
            if (socket.Information.RemoteHostName != null)
            {
                using BluetoothDevice? device = await BluetoothDevice.FromHostNameAsync(socket.Information.RemoteHostName);
                if (device != null && !string.IsNullOrWhiteSpace(device.Name))
                {
                    return device.Name;
                }
                if (!string.IsNullOrWhiteSpace(socket.Information.RemoteHostName.DisplayName))
                {
                    return socket.Information.RemoteHostName.DisplayName;
                }
            }
        }
        catch
        {
            // Fall back to generic label
        }

        return "Bluetooth Device";
    }

    private void UpdateStatus(ConnectionState state, string deviceName, ActiveProfile profile, string detail)
    {
        var status = new ServerStatus(state, deviceName, profile, detail);
        CurrentStatus = status;
        LogLine($"[{state}] ({deviceName} / {profile}) {detail}");
        StatusChanged?.Invoke(status);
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

        UpdateStatus(ConnectionState.Stopped, "Stopped", ActiveProfile.Off, "Receiver stopped");
    }
}
