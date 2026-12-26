using System.Runtime.InteropServices;

namespace WatchPadReceiver;

public static class SelfTestRunner
{
    private const int ATTACH_PARENT_PROCESS = -1;

    [DllImport("kernel32.dll")]
    private static extern bool AttachConsole(int dwProcessId);

    public static int Run()
    {
        if (!Console.IsOutputRedirected)
        {
            _ = AttachConsole(ATTACH_PARENT_PROCESS);
        }

        int passed = 0;
        int failed = 0;

        void Assert(bool condition, string name, string? detail = null)
        {
            if (condition)
            {
                passed++;
                Console.WriteLine($"[PASS] {name}");
            }
            else
            {
                failed++;
                Console.WriteLine($"[FAIL] {name}" + (detail != null ? $" -> {detail}" : ""));
            }
        }

        // 1. Constants check
        Assert(Protocol.ServiceUuid == new Guid("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40"), "Service UUID matches spec");
        Assert(Protocol.ServiceName == "WatchPadBT", "Service Name matches spec");

        // 2. Move packets (M <dx> <dy>)
        Assert(Protocol.TryParse("M 12 -5", out var pMoveInt, out _)
               && pMoveInt.Kind == PacketKind.Move && pMoveInt.Dx == 12 && pMoveInt.Dy == -5,
            "Parse M integer deltas");

        Assert(Protocol.TryParse("M -3.5 4.25\r\n", out var pMoveFloat, out _)
               && pMoveFloat.Kind == PacketKind.Move && Math.Abs(pMoveFloat.Dx - (-3.5)) < 1e-6 && Math.Abs(pMoveFloat.Dy - 4.25) < 1e-6,
            "Parse M float deltas with CRLF");

        // 3. Click packets (C L / C R)
        Assert(Protocol.TryParse("C L", out var pClickL, out _)
               && pClickL.Kind == PacketKind.Click && pClickL.Button == MouseButtonKind.Left,
            "Parse C L");

        Assert(Protocol.TryParse("C R", out var pClickR, out _)
               && pClickR.Kind == PacketKind.Click && pClickR.Button == MouseButtonKind.Right,
            "Parse C R");

        // 4. Drag packets (D L / U L)
        Assert(Protocol.TryParse("D L", out var pDownL, out _)
               && pDownL.Kind == PacketKind.Down && pDownL.Button == MouseButtonKind.Left,
            "Parse D L");

        Assert(Protocol.TryParse("U L", out var pUpL, out _)
               && pUpL.Kind == PacketKind.Up && pUpL.Button == MouseButtonKind.Left,
            "Parse U L");

        // 5. Scroll packets (S <delta>) & sign rule
        Assert(Protocol.TryParse("S -120", out var pScrollDown, out _)
               && pScrollDown.Kind == PacketKind.Scroll && pScrollDown.ScrollDelta == -120,
            "Parse S -120");

        Assert(Protocol.TryParse("S 120", out var pScrollUp, out _)
               && pScrollUp.Kind == PacketKind.Scroll && pScrollUp.ScrollDelta == 120,
            "Parse S 120");

        Assert(Protocol.ComputeScrollWheelDelta(-120, 1.0, naturalTwoFingerUpMovesScrollbarDown: true) == -120,
            "Natural scroll: S -120 -> wheel -120 (scrollbar DOWN)");

        Assert(Protocol.ComputeScrollWheelDelta(120, 1.5, naturalTwoFingerUpMovesScrollbarDown: true) == 180,
            "Natural scroll: S 120 * 1.5 -> wheel +180 (scrollbar UP)");

        Assert(Protocol.ComputeScrollWheelDelta(-120, 1.0, naturalTwoFingerUpMovesScrollbarDown: false) == 120,
            "Inverted scroll toggle flips sign");

        // 6. Bezel packets (B <steps>) & CW -> scroll DOWN rule
        Assert(Protocol.TryParse("B 1", out var pBezelCw, out _)
               && pBezelCw.Kind == PacketKind.Bezel && pBezelCw.BezelSteps == 1,
            "Parse B 1 (CW)");

        Assert(Protocol.TryParse("B -2", out var pBezelCcw, out _)
               && pBezelCcw.Kind == PacketKind.Bezel && pBezelCcw.BezelSteps == -2,
            "Parse B -2 (CCW)");

        Assert(Protocol.ComputeBezelScrollWheelDelta(1, 1.0) == -120,
            "Bezel CW (+1) -> wheel -120 (scrolls DOWN)");

        Assert(Protocol.ComputeBezelScrollWheelDelta(-1, 1.0) == 120,
            "Bezel CCW (-1) -> wheel +120 (scrolls UP)");

        // 7. Hotkey packets (K <action>)
        (string Token, HotkeyAction Expected)[] hotkeys =
        {
            ("BACK", HotkeyAction.Back),
            ("FWD", HotkeyAction.Fwd),
            ("ALTTAB", HotkeyAction.AltTab),
            ("PLAYPAUSE", HotkeyAction.PlayPause),
            ("NEXT", HotkeyAction.Next),
            ("PREV", HotkeyAction.Prev),
            ("ESC", HotkeyAction.Esc),
            ("BACKSPACE", HotkeyAction.Backspace),
            ("ENTER", HotkeyAction.Enter),
            ("VID_PLAY", HotkeyAction.VidPlay),
            ("VID_PLAY_SPACE", HotkeyAction.VidPlaySpace),
            ("VID_SEEK_BACK", HotkeyAction.VidSeekBack),
            ("VID_SEEK_FWD", HotkeyAction.VidSeekFwd),
            ("VID_SEEK_BIG_BACK", HotkeyAction.VidSeekBigBack),
            ("VID_SEEK_BIG_FWD", HotkeyAction.VidSeekBigFwd),
            ("VID_MUTE", HotkeyAction.VidMute),
            ("VID_FULLSCREEN", HotkeyAction.VidFullscreen),
            ("VID_SUBTITLES", HotkeyAction.VidSubtitles),
            ("VID_SUB_CYCLE", HotkeyAction.VidSubCycle),
            ("VID_SPEED_DOWN", HotkeyAction.VidSpeedDown),
            ("VID_SPEED_UP", HotkeyAction.VidSpeedUp),
            ("VID_SPEED_RESET", HotkeyAction.VidSpeedReset),
            ("VOL_UP", HotkeyAction.VolUp),
            ("VOL_DOWN", HotkeyAction.VolDown),
            ("BRIGHT_UP", HotkeyAction.BrightUp),
            ("BRIGHT_DOWN", HotkeyAction.BrightDown),
            ("VID_FS_FIT", HotkeyAction.VidFsFit),
            ("VID_FS_MID", HotkeyAction.VidFsMid),
            ("VID_FS_FILL", HotkeyAction.VidFsFill),
            ("VID_FS_EXIT", HotkeyAction.VidFsExit)
        };
        foreach (var (token, expected) in hotkeys)
        {
            Assert(Protocol.TryParse($"K {token}", out var pk, out _)
                   && pk.Kind == PacketKind.Hotkey && pk.Hotkey == expected,
                $"Parse K {token}");
        }

        // 8. Bezel mode override packets (A <mode>)
        (string Token, BezelMode Expected)[] modes =
        {
            ("AUTO", BezelMode.Auto),
            ("SCROLL", BezelMode.Scroll),
            ("VOLUME", BezelMode.Volume),
            ("SLIDES", BezelMode.Slides),
            ("OFF", BezelMode.Off)
        };
        foreach (var (token, expected) in modes)
        {
            Assert(Protocol.TryParse($"A {token}", out var pa, out _)
                   && pa.Kind == PacketKind.BezelMode && pa.Mode == expected,
                $"Parse A {token}");
        }

        // 9. Heartbeat (H) & reply formatting
        Assert(Protocol.TryParse("H", out var pHeartbeat, out _) && pHeartbeat.Kind == PacketKind.Heartbeat,
            "Parse H heartbeat");
        Assert(Protocol.FormatHeartbeatReply(ActiveProfile.Scroll) == "OK SCROLL\n", "Heartbeat reply OK SCROLL");
        Assert(Protocol.FormatHeartbeatReply(ActiveProfile.Volume) == "OK VOLUME\n", "Heartbeat reply OK VOLUME");
        Assert(Protocol.FormatHeartbeatReply(ActiveProfile.Slides) == "OK SLIDES\n", "Heartbeat reply OK SLIDES");
        Assert(Protocol.FormatHeartbeatReply(ActiveProfile.Off) == "OK OFF\n", "Heartbeat reply OK OFF");

        // 10. Malformed packets rejected cleanly
        string[] invalidPackets = { "", "   ", "X 1 2", "M 1", "M abc 2", "C M", "S NaN", "B 1.5", "K UNKNOWN", "A INVALID", "H extra" };
        foreach (string bad in invalidPackets)
        {
            Assert(!Protocol.TryParse(bad, out _, out _), $"Reject invalid packet '{bad}'");
        }

        // 11. App-aware bezel profile detection
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "chrome", "Wikipedia - Google Chrome") == ActiveProfile.Scroll,
            "Auto profile: Chrome -> SCROLL");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "msedge", "Docs - Edge") == ActiveProfile.Scroll,
            "Auto profile: Edge -> SCROLL");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "firefox", "MDN - Mozilla Firefox") == ActiveProfile.Scroll,
            "Auto profile: Firefox -> SCROLL");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "SumatraPDF", "Book.pdf") == ActiveProfile.Scroll,
            "Auto profile: SumatraPDF -> SCROLL");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "Acrobat", "Paper.pdf") == ActiveProfile.Scroll,
            "Auto profile: Acrobat -> SCROLL");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "chrome", "Lo-fi beats - YouTube - Google Chrome") == ActiveProfile.Volume,
            "Auto profile: Chrome YouTube -> VOLUME");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "vlc", "Movie.mkv - VLC media player") == ActiveProfile.Volume,
            "Auto profile: VLC -> VOLUME");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "Spotify", "Spotify Premium") == ActiveProfile.Volume,
            "Auto profile: Spotify -> VOLUME");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "POWERPNT", "Deck.pptx - PowerPoint") == ActiveProfile.Slides,
            "Auto profile: PowerPoint -> SLIDES");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "chrome", "Pitch - Google Slides - Google Chrome") == ActiveProfile.Slides,
            "Auto profile: Google Slides in Chrome -> SLIDES");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Volume, true, "chrome", "Wikipedia") == ActiveProfile.Volume,
            "Manual override: VOLUME overrides Chrome");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, false, "Spotify", "Spotify") == ActiveProfile.Scroll,
            "App-aware disabled falls back to SCROLL");

        // 12. Cursor sub-pixel accumulator
        var acc = new CursorAccumulator();
        var s1 = acc.Accumulate(0.4, -0.4, 1.0);
        var s2 = acc.Accumulate(0.4, -0.4, 1.0);
        var s3 = acc.Accumulate(0.4, -0.4, 1.0);
        Assert(s1 == (0, 0) && s2 == (0, 0) && s3 == (1, -1),
            "CursorAccumulator preserves fractional deltas",
            $"Got s1={s1}, s2={s2}, s3={s3}");

        // 13. Audio RFCOMM UUID & VadSegmenter
        Assert(Protocol.AudioServiceUuid == new Guid("7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41"),
            "Audio Service UUID matches spec");

        var vad = new VadSegmenter();
        byte[] silenceBytes = new byte[16_000]; // 0.5s silence
        Assert(vad.AddPcm16(silenceBytes).Count == 0 && vad.Flush() == null,
            "VadSegmenter ignores silence");

        // 0.5s tone (~0.25 amplitude) followed by 0.6s silence -> emits 1 phrase
        byte[] speechBytes = new byte[16_000]; // 8000 samples = 0.5s
        for (int i = 0; i < 8000; i++)
        {
            short val = (short)(8000 * Math.Sin(2.0 * Math.PI * 440.0 * i / 16000.0));
            speechBytes[i * 2] = (byte)(val & 0xFF);
            speechBytes[i * 2 + 1] = (byte)((val >> 8) & 0xFF);
        }
        var midSegments = vad.AddPcm16(speechBytes);
        Assert(midSegments.Count == 0, "VadSegmenter waits for pause before emitting short speech");
        byte[] trailingSilence = new byte[20_000]; // >0.6s silence
        var endSegments = vad.AddPcm16(trailingSilence);
        Assert(endSegments.Count == 1 && endSegments[0].Length >= 4_000,
            "VadSegmenter emits speech phrase after pause");

        // EOF flush test
        var vadFlush = new VadSegmenter();
        vadFlush.AddPcm16(speechBytes);
        float[]? flushed = vadFlush.Flush();
        Assert(flushed != null && flushed.Length >= 4_000,
            "VadSegmenter Flush() emits buffered speech on stream close");

        // 14. VoiceCommandParser
        var pBlank = VoiceCommandParser.Parse(" [BLANK_AUDIO]  (music) ");
        Assert(pBlank.TextToType == string.Empty && pBlank.Command == VoiceCommandKind.None,
            "VoiceCommandParser strips [BLANK_AUDIO] and non-speech tags");

        var pNewLine = VoiceCommandParser.Parse("Hello world new line.");
        Assert(pNewLine.TextToType == "Hello world" && pNewLine.Command == VoiceCommandKind.Enter,
            "VoiceCommandParser extracts trailing 'new line'",
            $"Got '{pNewLine.TextToType}' / {pNewLine.Command}");

        var pEnterOnly = VoiceCommandParser.Parse("Press enter!");
        Assert(pEnterOnly.TextToType == string.Empty && pEnterOnly.Command == VoiceCommandKind.Enter,
            "VoiceCommandParser handles standalone 'press enter'");

        var pAltTab = VoiceCommandParser.Parse("alt tab.");
        Assert(pAltTab.TextToType == string.Empty && pAltTab.Command == VoiceCommandKind.AltTab,
            "VoiceCommandParser handles 'alt tab'");

        var pBackspace = VoiceCommandParser.Parse("backspace");
        Assert(pBackspace.TextToType == string.Empty && pBackspace.Command == VoiceCommandKind.Backspace,
            "VoiceCommandParser handles 'backspace'");

        var pDisabledCmds = VoiceCommandParser.Parse("new line", commandsEnabled: false);
        Assert(pDisabledCmds.TextToType == "new line" && pDisabledCmds.Command == VoiceCommandKind.None,
            "VoiceCommandParser respects commandsEnabled=false");

        // 15. Keyboard text packets (T <base64>)
        string samplePayload = Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes("hello "));
        Assert(Protocol.TryParse($"T {samplePayload}", out var pText, out _)
               && pText.Kind == PacketKind.Text && pText.Text == "hello ",
            "Parse T base64 UTF-8 text preserving trailing space");
        Assert(!Protocol.TryParse("T !!!notbase64!!!", out _, out _),
            "Reject invalid base64 in T packet");

        // 16. Video target detection (mpv vs Chrome streaming)
        Assert(ForegroundAppDetector.ResolveVideoTarget("mpv") == VideoTargetApp.Mpv,
            "Video target: mpv -> Mpv");
        Assert(ForegroundAppDetector.ResolveVideoTarget("mpv.net") == VideoTargetApp.Mpv,
            "Video target: mpv.net -> Mpv");
        Assert(ForegroundAppDetector.ResolveVideoTarget("chrome") == VideoTargetApp.Browser,
            "Video target: chrome -> Browser");
        Assert(ForegroundAppDetector.ResolveProfile(BezelMode.Auto, true, "chrome", "The Boys - Prime Video - Google Chrome") == ActiveProfile.Volume,
            "Auto profile: Chrome Prime Video -> VOLUME");
        Assert(ForegroundAppDetector.IsRectCoveringMonitor(0, 0, 1920, 1080, 0, 0, 1920, 1080),
            "Fullscreen rect check: exact 1080p match -> true");
        Assert(!ForegroundAppDetector.IsRectCoveringMonitor(100, 100, 1280, 800, 0, 0, 1920, 1080),
            "Fullscreen rect check: windowed -> false");

        // 17. Continuous zoom packets (Z <factor>)
        Assert(Protocol.TryParse("Z 1.38", out var pZoomMid, out _)
               && pZoomMid.Kind == PacketKind.Zoom && Math.Abs(pZoomMid.ZoomFactor - 1.38) < 1e-6
               && Protocol.ComputeZoomStep(pZoomMid.ZoomFactor) == 8,
            "Parse Z 1.38 -> factor 1.38, step 8");
        Assert(Protocol.TryParse("Z 1.00", out var pZoomFit, out _)
               && pZoomFit.Kind == PacketKind.Zoom && Math.Abs(pZoomFit.ZoomFactor - 1.0) < 1e-6
               && Protocol.ComputeZoomStep(pZoomFit.ZoomFactor) == 0,
            "Parse Z 1.00 -> factor 1.00, step 0");
        Assert(Protocol.TryParse("Z 1.75", out var pZoomMax, out _)
               && pZoomMax.Kind == PacketKind.Zoom && Math.Abs(pZoomMax.ZoomFactor - 1.75) < 1e-6
               && Protocol.ComputeZoomStep(pZoomMax.ZoomFactor) == 15,
            "Parse Z 1.75 -> factor 1.75, step 15");
        Assert(Protocol.TryParse("Z 0.50", out var pZoomLow, out _)
               && pZoomLow.Kind == PacketKind.Zoom && Math.Abs(pZoomLow.ZoomFactor - 1.0) < 1e-6
               && Protocol.ComputeZoomStep(pZoomLow.ZoomFactor) == 0,
            "Clamp Z 0.50 -> factor 1.00, step 0");
        Assert(Protocol.TryParse("Z 2.50", out var pZoomHigh, out _)
               && pZoomHigh.Kind == PacketKind.Zoom && Math.Abs(pZoomHigh.ZoomFactor - 1.75) < 1e-6
               && Protocol.ComputeZoomStep(pZoomHigh.ZoomFactor) == 15,
            "Clamp Z 2.50 -> factor 1.75, step 15");
        string[] invalidZooms = { "Z", "Z abc", "Z NaN", "Z Infinity", "Z 1.2 1.3" };
        foreach (string badZ in invalidZooms)
        {
            Assert(!Protocol.TryParse(badZ, out _, out _), $"Reject invalid zoom packet '{badZ}'");
        }

        Console.WriteLine();
        Console.WriteLine($"Self-test complete: {passed} passed, {failed} failed.");
        return failed == 0 ? 0 : 1;
    }
}
