using System.Text.Json;
using Microsoft.Win32;

namespace WatchPadReceiver;

public sealed class AppSettings
{
    private const string RegistryRunPath = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RegistryValueName = "WatchPadReceiver";

    private static readonly string SettingsDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
        "WatchPadReceiver");

    private static readonly string SettingsPath = Path.Combine(SettingsDir, "settings.json");

    public double CursorSpeed { get; set; } = 1.5;
    public double ScrollSpeed { get; set; } = 1.0;

    /// <summary>
    /// Checked by default: 2-finger swipe UP sends negative delta -> Windows scrollbar moves DOWN.
    /// </summary>
    public bool NaturalScroll { get; set; } = true;

    public bool AppAwareBezel { get; set; } = true;
    public BezelMode BezelMode { get; set; } = BezelMode.Auto;
    public bool VoiceEnabled { get; set; } = true;
    public bool VoiceCommandsEnabled { get; set; } = true;
    public string WhisperModel { get; set; } = "base.en";

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(SettingsPath))
            {
                string json = File.ReadAllText(SettingsPath);
                var loaded = JsonSerializer.Deserialize<AppSettings>(json);
                if (loaded != null)
                {
                    loaded.CursorSpeed = Math.Clamp(loaded.CursorSpeed, 0.3, 4.0);
                    loaded.ScrollSpeed = Math.Clamp(loaded.ScrollSpeed, 0.3, 3.0);
                    loaded.WhisperModel = VoiceModelManager.NormalizeModelKey(loaded.WhisperModel);
                    return loaded;
                }
            }
        }
        catch
        {
            // Fall back to defaults on corrupt/unreadable settings
        }

        return new AppSettings();
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(SettingsDir);
            string json = JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true });
            File.WriteAllText(SettingsPath, json);
        }
        catch
        {
            // Ignore write errors
        }
    }

    public static bool GetStartWithWindows()
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(RegistryRunPath, writable: false);
            object? value = key?.GetValue(RegistryValueName);
            return value is string s && !string.IsNullOrWhiteSpace(s);
        }
        catch
        {
            return false;
        }
    }

    public static bool SetStartWithWindows(bool enable)
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(RegistryRunPath, writable: true)
                                     ?? Registry.CurrentUser.CreateSubKey(RegistryRunPath);
            if (key == null)
            {
                return false;
            }

            if (enable)
            {
                string? exePath = Environment.ProcessPath;
                if (string.IsNullOrWhiteSpace(exePath))
                {
                    return false;
                }
                key.SetValue(RegistryValueName, $"\"{exePath}\"");
            }
            else
            {
                key.DeleteValue(RegistryValueName, throwOnMissingValue: false);
            }
            return true;
        }
        catch
        {
            return false;
        }
    }
}
