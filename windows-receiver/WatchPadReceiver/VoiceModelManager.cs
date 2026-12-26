using System.Text;
using Whisper.net;
using Whisper.net.Ggml;

namespace WatchPadReceiver;

public enum VoiceEngineState
{
    Disabled,
    Downloading,
    Loading,
    Ready,
    Listening,
    Processing,
    Error
}

public readonly record struct VoiceStatus(
    VoiceEngineState State,
    string ModelName,
    string DetailMessage
);

public sealed class VoiceModelManager : IDisposable
{
    private static readonly string ModelsDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "WatchPadReceiver",
        "models");

    private readonly SemaphoreSlim _initLock = new(1, 1);
    private readonly SemaphoreSlim _inferLock = new(1, 1);

    private WhisperFactory? _factory;
    private WhisperProcessor? _processor;
    private string _loadedModelKey = string.Empty;
    private bool _disposed;

    public VoiceStatus CurrentStatus { get; private set; } = new(
        VoiceEngineState.Loading,
        "base.en",
        "Voice engine initializing...");

    public event Action<VoiceStatus>? StatusChanged;

    public static string NormalizeModelKey(string? modelKey)
    {
        return string.Equals(modelKey, "tiny.en", StringComparison.OrdinalIgnoreCase)
            ? "tiny.en"
            : "base.en";
    }

    public static string GetModelPath(string modelKey)
    {
        string normalized = NormalizeModelKey(modelKey);
        string fileName = normalized == "tiny.en" ? "ggml-tiny.en.bin" : "ggml-base.en.bin";
        return Path.Combine(ModelsDir, fileName);
    }

    public async Task<bool> EnsureLoadedAsync(string modelKey, bool enabled, CancellationToken ct = default)
    {
        if (_disposed)
        {
            return false;
        }

        string normalized = NormalizeModelKey(modelKey);
        if (!enabled)
        {
            UpdateStatus(VoiceEngineState.Disabled, normalized, "Voice dictation disabled");
            return false;
        }

        if (_processor != null && _loadedModelKey == normalized)
        {
            return true;
        }

        await _initLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (_disposed)
            {
                return false;
            }
            if (_processor != null && _loadedModelKey == normalized)
            {
                return true;
            }

            UnloadCurrent();

            Directory.CreateDirectory(ModelsDir);
            string modelPath = GetModelPath(normalized);
            if (!File.Exists(modelPath) || new FileInfo(modelPath).Length < 20 * 1024 * 1024)
            {
                UpdateStatus(VoiceEngineState.Downloading, normalized, $"Downloading {normalized} model...");
                GgmlType ggmlType = normalized == "tiny.en" ? GgmlType.TinyEn : GgmlType.BaseEn;
                string tmpPath = modelPath + ".tmp";
                try
                {
                    await using Stream modelStream = await WhisperGgmlDownloader.Default
                        .GetGgmlModelAsync(ggmlType, QuantizationType.NoQuantization, ct)
                        .ConfigureAwait(false);
                    await using (var fs = new FileStream(tmpPath, FileMode.Create, FileAccess.Write, FileShare.None, 81920, useAsync: true))
                    {
                        await modelStream.CopyToAsync(fs, ct).ConfigureAwait(false);
                    }
                    File.Move(tmpPath, modelPath, overwrite: true);
                }
                catch
                {
                    try { if (File.Exists(tmpPath)) File.Delete(tmpPath); } catch { }
                    throw;
                }
            }

            UpdateStatus(VoiceEngineState.Loading, normalized, $"Loading {normalized}...");
            _factory = WhisperFactory.FromPath(modelPath);
            int threads = Math.Clamp(Environment.ProcessorCount, 2, 6);
            _processor = _factory.CreateBuilder()
                .WithLanguage("en")
                .WithThreads(threads)
                .WithNoContext()
                .WithSingleSegment()
                .Build();
            _loadedModelKey = normalized;

            UpdateStatus(VoiceEngineState.Ready, normalized, $"Voice ready ({normalized})");
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch (Exception ex)
        {
            UpdateStatus(VoiceEngineState.Error, normalized, $"Voice init failed: {ex.Message}");
            return false;
        }
        finally
        {
            _initLock.Release();
        }
    }

    public async Task<string> TranscribeAsync(float[] samples, string modelKey, bool enabled, CancellationToken ct = default)
    {
        if (_disposed || !enabled || samples.Length < VadSegmenter.SampleRate / 5)
        {
            return string.Empty;
        }

        if (!await EnsureLoadedAsync(modelKey, enabled, ct).ConfigureAwait(false))
        {
            return string.Empty;
        }

        await _inferLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (_processor == null || _disposed)
            {
                return string.Empty;
            }

            var sb = new StringBuilder();
            await foreach (SegmentData segment in _processor.ProcessAsync(samples, ct).ConfigureAwait(false))
            {
                if (!string.IsNullOrWhiteSpace(segment.Text))
                {
                    if (sb.Length > 0) sb.Append(' ');
                    sb.Append(segment.Text.Trim());
                }
            }
            return sb.ToString();
        }
        finally
        {
            _inferLock.Release();
        }
    }

    public void SetTransientState(VoiceEngineState state, string detail)
    {
        string model = string.IsNullOrEmpty(_loadedModelKey) ? CurrentStatus.ModelName : _loadedModelKey;
        UpdateStatus(state, model, detail);
    }

    private void UnloadCurrent()
    {
        try
        {
            _processor?.DisposeAsync().AsTask().GetAwaiter().GetResult();
        }
        catch { }
        _processor = null;

        try { _factory?.Dispose(); } catch { }
        _factory = null;
        _loadedModelKey = string.Empty;
    }

    private void UpdateStatus(VoiceEngineState state, string modelName, string detail)
    {
        var status = new VoiceStatus(state, modelName, detail);
        CurrentStatus = status;
        StatusChanged?.Invoke(status);
    }

    public void Dispose()
    {
        if (_disposed)
        {
            return;
        }
        _disposed = true;
        UnloadCurrent();
        _initLock.Dispose();
        _inferLock.Dispose();
    }
}
