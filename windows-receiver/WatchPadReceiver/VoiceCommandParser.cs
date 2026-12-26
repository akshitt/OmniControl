using System.Text.RegularExpressions;

namespace WatchPadReceiver;

public enum VoiceCommandKind
{
    None,
    Enter,
    Backspace,
    UndoLastPhrase,
    AltTab,
    SelectAll,
    Escape
}

public readonly record struct ParsedVoiceOutput(
    string TextToType,
    VoiceCommandKind Command
);

/// <summary>
/// Cleans Whisper output (removing non-speech tags like [BLANK_AUDIO]) and extracts
/// trailing or standalone voice commands ("new line", "press enter", "backspace", "alt tab", etc.).
/// </summary>
public static partial class VoiceCommandParser
{
    [GeneratedRegex(@"\[[^\]]*\]|\([^\)]*\)", RegexOptions.Compiled)]
    private static partial Regex BracketTagRegex();

    [GeneratedRegex(@"\s+", RegexOptions.Compiled)]
    private static partial Regex MultiSpaceRegex();

    private static readonly (string Phrase, VoiceCommandKind Kind, bool AllowTrailingInSentence)[] CommandPatterns =
    {
        ("press enter", VoiceCommandKind.Enter, true),
        ("hit enter", VoiceCommandKind.Enter, true),
        ("new line", VoiceCommandKind.Enter, true),
        ("next line", VoiceCommandKind.Enter, true),
        ("enter", VoiceCommandKind.Enter, false),
        ("scratch that", VoiceCommandKind.UndoLastPhrase, true),
        ("delete that", VoiceCommandKind.UndoLastPhrase, true),
        ("backspace", VoiceCommandKind.Backspace, true),
        ("alt tab", VoiceCommandKind.AltTab, true),
        ("switch window", VoiceCommandKind.AltTab, true),
        ("select all", VoiceCommandKind.SelectAll, true),
        ("escape", VoiceCommandKind.Escape, false),
    };

    public static ParsedVoiceOutput Parse(string? rawTranscript, bool commandsEnabled = true)
    {
        if (string.IsNullOrWhiteSpace(rawTranscript))
        {
            return new ParsedVoiceOutput(string.Empty, VoiceCommandKind.None);
        }

        string cleaned = BracketTagRegex().Replace(rawTranscript, " ");
        cleaned = MultiSpaceRegex().Replace(cleaned, " ").Trim();
        if (string.IsNullOrEmpty(cleaned))
        {
            return new ParsedVoiceOutput(string.Empty, VoiceCommandKind.None);
        }

        if (!commandsEnabled)
        {
            return new ParsedVoiceOutput(cleaned, VoiceCommandKind.None);
        }

        string normalized = cleaned.TrimEnd('.', ',', '!', '?', ';', ':').Trim();
        string lower = normalized.ToLowerInvariant();

        foreach (var (phrase, kind, allowTrailing) in CommandPatterns)
        {
            if (lower == phrase)
            {
                return new ParsedVoiceOutput(string.Empty, kind);
            }

            if (allowTrailing && lower.EndsWith(" " + phrase, StringComparison.Ordinal))
            {
                int cutIndex = normalized.Length - phrase.Length;
                string prefix = normalized[..cutIndex].TrimEnd(' ', ',', ';', ':');
                return new ParsedVoiceOutput(prefix, kind);
            }
        }

        return new ParsedVoiceOutput(cleaned, VoiceCommandKind.None);
    }
}
