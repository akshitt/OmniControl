using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Windows.Forms;

namespace WatchPadReceiver;

/// <summary>
/// Captures the foreground monitor immediately, runs Level-1 visual analysis
/// against the CineSpace Cloudflare Worker (Gemini Helium / Med), saves the
/// result to CineSpace's synced frame history, and opens/focuses CineSpace.
/// </summary>
public static class FrameAnalyzerBridge
{
    private const string CineSpaceApiBase = "https://cinespace-proxy.cinespace.workers.dev";
    private const string CineSpaceAppUrl = "https://akshitt.github.io/CineSpace/#frames";
    private const int MaxWidthPx = 1280;
    private const long JpegQuality = 85L;
    private const int ThumbMaxWidthPx = 480;
    private const long ThumbJpegQuality = 72L;
    private const int MaxThumbnailChars = 280000;
    private const int SW_RESTORE = 9;

    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(15) };
    private static readonly HttpClient AnalysisHttp = new() { Timeout = TimeSpan.FromSeconds(90) };
    private static int _inFlight;

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

    [DllImport("user32.dll")]
    private static extern bool IsIconic(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

    [DllImport("user32.dll")]
    private static extern int GetWindowTextLength(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern bool IsWindowVisible(IntPtr hWnd);

    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    public static void TriggerCaptureAndAnalyze()
    {
        if (Interlocked.Exchange(ref _inFlight, 1) == 1)
        {
            return;
        }

        _ = Task.Run(async () =>
        {
            try
            {
                // 1. Capture screen FIRST before focusing/launching CineSpace
                var (jpegBytes, thumbDataUrl) = CaptureForegroundScreen();
                string base64 = Convert.ToBase64String(jpegBytes);
                Log($"Captured {jpegBytes.Length / 1024} KB screenshot for CineSpace Frame Analyzer");

                // 2. Run Level-1 (visual) analysis on the CineSpace Cloudflare Worker
                JsonElement? visualResult = null;
                string detectedTitle = "Untitled Frame";
                string detectedYear = "";
                string detectedType = "";

                try
                {
                    Log("Running background Level-1 visual analysis via CineSpace Worker (Gemini Helium / Med)...");
                    var visualPayload = JsonSerializer.Serialize(new
                    {
                        imageBase64 = base64,
                        mimeType = "image/jpeg",
                        titleHint = "",
                        yearHint = "",
                        typeHint = "",
                        modelOverride = "gemini-helium",
                        thinkingLevel = "medium"
                    });
                    using var vContent = new StringContent(visualPayload, Encoding.UTF8, "application/json");
                    using var vRes = await AnalysisHttp.PostAsync($"{CineSpaceApiBase}/api/frames/analyze/visual", vContent);
                    string vBody = await vRes.Content.ReadAsStringAsync();
                    if (vRes.IsSuccessStatusCode)
                    {
                        using var vDoc = JsonDocument.Parse(vBody);
                        if (vDoc.RootElement.TryGetProperty("visual", out var vEl) && vEl.ValueKind == JsonValueKind.Object)
                        {
                            visualResult = vEl.Clone();
                            if (vEl.TryGetProperty("detectedTitle", out var tEl) && tEl.ValueKind == JsonValueKind.String)
                            {
                                string? t = tEl.GetString();
                                if (!string.IsNullOrWhiteSpace(t)) detectedTitle = t.Trim();
                            }
                            if (vEl.TryGetProperty("detectedYear", out var yEl) && yEl.ValueKind == JsonValueKind.String)
                            {
                                detectedYear = (yEl.GetString() ?? "").Trim();
                            }
                            if (vEl.TryGetProperty("detectedType", out var tyEl) && tyEl.ValueKind == JsonValueKind.String)
                            {
                                detectedType = (tyEl.GetString() ?? "").Trim();
                            }
                            Log($"Background Level-1 visual analysis complete ({detectedTitle}).");
                        }
                    }
                    else
                    {
                        Log($"CineSpace visual analysis returned {(int)vRes.StatusCode}: {vBody}");
                    }
                }
                catch (Exception ex)
                {
                    Log($"CineSpace visual analysis failed ({ex.Message}); will copy frame to clipboard and open CineSpace.");
                }

                // 3. Save completed visual analysis to CineSpace synced history (or copy raw image on failure)
                bool savedToCineSpace = false;
                if (visualResult.HasValue)
                {
                    try
                    {
                        var savePayload = JsonSerializer.Serialize(new
                        {
                            title = detectedTitle,
                            year = detectedYear,
                            type = detectedType,
                            thumbnail = thumbDataUrl,
                            visual = visualResult.Value,
                            narrative = (object?)null
                        });
                        using var saveContent = new StringContent(savePayload, Encoding.UTF8, "application/json");
                        using var saveRes = await Http.PostAsync($"{CineSpaceApiBase}/api/frames", saveContent);
                        string saveBody = await saveRes.Content.ReadAsStringAsync();
                        if (saveRes.IsSuccessStatusCode)
                        {
                            savedToCineSpace = true;
                            Log($"Saved frame analysis '{detectedTitle}' to CineSpace history.");
                        }
                        else
                        {
                            Log($"CineSpace save failed ({(int)saveRes.StatusCode}): {saveBody}");
                        }
                    }
                    catch (Exception ex)
                    {
                        Log($"CineSpace save error: {ex.Message}");
                    }
                }

                if (!savedToCineSpace)
                {
                    CopyJpegToClipboard(jpegBytes);
                    Log("Copied captured screenshot to clipboard for manual paste into CineSpace.");
                }

                // 4. Open or focus CineSpace Chrome --app window at #frames
                OpenOrFocusCineSpace();
            }
            catch (Exception ex)
            {
                Log($"Frame analysis failed: {ex.Message}");
            }
            finally
            {
                Interlocked.Exchange(ref _inFlight, 0);
            }
        });
    }

    private static (byte[] FullJpeg, string ThumbDataUrl) CaptureForegroundScreen()
    {
        IntPtr fg = GetForegroundWindow();
        Screen screen = fg != IntPtr.Zero ? Screen.FromHandle(fg) : (Screen.PrimaryScreen ?? Screen.AllScreens[0]);
        Rectangle bounds = screen.Bounds;

        using var raw = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(raw))
        {
            g.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size, CopyPixelOperation.SourceCopy);
        }

        byte[] fullJpeg = EncodeResizedJpeg(raw, MaxWidthPx, JpegQuality);
        byte[] thumbJpeg = EncodeResizedJpeg(raw, ThumbMaxWidthPx, ThumbJpegQuality);
        string thumbDataUrl = $"data:image/jpeg;base64,{Convert.ToBase64String(thumbJpeg)}";
        if (thumbDataUrl.Length > MaxThumbnailChars)
        {
            byte[] smaller = EncodeResizedJpeg(raw, 320, 60L);
            thumbDataUrl = $"data:image/jpeg;base64,{Convert.ToBase64String(smaller)}";
            if (thumbDataUrl.Length > MaxThumbnailChars)
            {
                thumbDataUrl = "";
            }
        }
        return (fullJpeg, thumbDataUrl);
    }

    private static byte[] EncodeResizedJpeg(Bitmap source, int maxWidthPx, long quality)
    {
        Bitmap target = source;
        Bitmap? resized = null;
        if (source.Width > maxWidthPx)
        {
            int outH = Math.Max(1, (int)Math.Round(source.Height * (maxWidthPx / (double)source.Width)));
            resized = new Bitmap(maxWidthPx, outH, PixelFormat.Format24bppRgb);
            using var g2 = Graphics.FromImage(resized);
            g2.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g2.SmoothingMode = SmoothingMode.HighQuality;
            g2.DrawImage(source, 0, 0, maxWidthPx, outH);
            target = resized;
        }

        try
        {
            using var ms = new MemoryStream();
            ImageCodecInfo? jpegCodec = ImageCodecInfo.GetImageEncoders()
                .FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);
            if (jpegCodec != null)
            {
                using var ep = new EncoderParameters(1);
                ep.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
                target.Save(ms, jpegCodec, ep);
            }
            else
            {
                target.Save(ms, ImageFormat.Jpeg);
            }
            return ms.ToArray();
        }
        finally
        {
            resized?.Dispose();
        }
    }

    private static void CopyJpegToClipboard(byte[] jpegBytes)
    {
        try
        {
            var thread = new Thread(() =>
            {
                try
                {
                    using var ms = new MemoryStream(jpegBytes);
                    using var img = Image.FromStream(ms);
                    Clipboard.SetImage(new Bitmap(img));
                }
                catch
                {
                    // ignore clipboard error
                }
            });
            thread.SetApartmentState(ApartmentState.STA);
            thread.Start();
            thread.Join(TimeSpan.FromSeconds(2));
        }
        catch
        {
            // ignore clipboard thread error
        }
    }

    private static void OpenOrFocusCineSpace()
    {
        IntPtr match = IntPtr.Zero;
        EnumWindows((hWnd, _) =>
        {
            if (!IsWindowVisible(hWnd)) return true;
            int len = GetWindowTextLength(hWnd);
            if (len <= 0) return true;
            var sb = new StringBuilder(len + 1);
            _ = GetWindowText(hWnd, sb, sb.Capacity);
            if (sb.ToString().Contains("CineSpace", StringComparison.OrdinalIgnoreCase))
            {
                match = hWnd;
                return false;
            }
            return true;
        }, IntPtr.Zero);

        if (match != IntPtr.Zero)
        {
            if (IsIconic(match))
            {
                ShowWindow(match, SW_RESTORE);
            }
            SetForegroundWindow(match);
            Log("Focused existing CineSpace window.");
        }
        else
        {
            LaunchCineSpaceChromeApp();
        }
    }

    private static void LaunchCineSpaceChromeApp()
    {
        string? chrome = FindChromeExe();
        if (chrome == null)
        {
            Log("Google Chrome not found; cannot open CineSpace app window");
            return;
        }
        string args = $"--app={CineSpaceAppUrl}";
        Process.Start(new ProcessStartInfo
        {
            FileName = chrome,
            Arguments = args,
            UseShellExecute = false
        });
        Log($"Launched CineSpace Chrome app window ({CineSpaceAppUrl}).");
    }

    private static string? FindChromeExe()
    {
        string[] candidates =
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), @"Google\Chrome\Application\chrome.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), @"Google\Chrome\Application\chrome.exe"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), @"Google\Chrome\Application\chrome.exe")
        };
        return candidates.FirstOrDefault(File.Exists);
    }

    private static void Log(string msg)
    {
        try
        {
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WatchPadReceiver");
            Directory.CreateDirectory(dir);
            File.AppendAllText(Path.Combine(dir, "receiver.log"), $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} [Frames] {msg}{Environment.NewLine}");
        }
        catch
        {
            // ignore logging error
        }
    }
}
