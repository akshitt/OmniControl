---
name: watchpad-learnings
description: >-
  WatchPad architecture, dual-RFCOMM UUIDs, .NET 8 Whisper.net Windows receiver
  deployment, Wear OS 5 build/ADB sideloading, and gesture sign invariants.
---

# WatchPad Project Learnings

## 1. Dual-Channel Bluetooth RFCOMM Protocol
- **Control channel (`WatchPadBT`):** `7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40` — UTF-8 newline-delimited commands (`M`, `C`, `D`, `U`, `S`, `B`, `K`, `A`, `H` → `OK <PROFILE>`).
- **Audio channel (`WatchPadAudio`):** `7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41` — raw 16 kHz, 16-bit signed LE mono PCM (`640`-byte / 20ms frames); closing the socket on watch stop triggers immediate VAD `Flush()` + Whisper.net transcription on Windows.
- **Gesture & scroll invariants:** Both `1-finger tap` and `2-finger tap` default to `C L` (Left Click); `2-finger swipe UP` (`dy < 0`) MUST emit negative `S -<delta>` so Win32 `MOUSEEVENTF_WHEEL` negative `dwData` moves the Windows scrollbar DOWN.

## 2. Windows Receiver Build & Deployment
- **SDK path:** System `dotnet` has runtimes only; build with `%USERPROFILE%\.dotnet\dotnet.exe build "windows-receiver\WatchPadReceiver\WatchPadReceiver.csproj" -c Release`.
- **Verification flags:** Run `WatchPadReceiver.exe --self-test` (69 unit/protocol/VAD/voice-command checks) and `WatchPadReceiver.exe --diag-bt` (verifies both `WatchPadBT` and `WatchPadAudio` WinRT RFCOMM listeners bind cleanly).
- **Install & persistence:** Copy Release output (including `runtimes\` native Whisper.net DLLs) to `%LOCALAPPDATA%\WatchPadReceiver\`, launch via `explorer.exe` (to escape the shell Job Object), and confirm `receiver.log` in `%APPDATA%\WatchPadReceiver\` shows both services advertising. Whisper `ggml-base.en.bin` caches in `%LOCALAPPDATA%\WatchPadReceiver\models\`.

## 3. Galaxy Watch 7 (Wear OS 5) Build & Sideload
- **Build & Minify (CRITICAL for Wi-Fi ADB):** Unminified `app-debug.apk` (`20.4 MB`) stalls Galaxy Watch 7 Wi-Fi ADB around `9–10 MB`. Always build `.\gradlew.bat assembleRelease` (configured with `isMinifyEnabled = true`, `isShrinkResources = true`, and `signingConfig = signingConfigs.getByName("debug")` in `app/build.gradle.kts`) to produce a **`1.71 MB`** debug-signed `app-release.apk` that updates in-place in ~15s. Run unit tests separately via `.\gradlew.bat testDebugUnitTest`.
- **ADB Pipe Hang Fix on Windows:** `adb.exe` fork-server inherits PowerShell stdout pipes and makes `run_command` hang even after commands finish. Run `taskkill /F /IM adb.exe 2>$null` before connecting, and verify TCP reachability first (`3s` socket timeout) before `adb connect`.
- **Wireless ADB:** Galaxy Watch 7 rotates its Wireless Debugging port whenever toggled off/slept; if switching IPs/Wi-Fi, run `adb pair <ip>:<pair_port> <code>` before `adb connect`.

## 4. Chrome Extension & `mpv` Video Zoom
- **Chrome (`chrome-extension/`):** MV3 extension (`Alt+Shift+6/7/8/9` for `-0.05x` / Fit / `+0.05x` / Crop-to-Fit) injected with `all_frames: true` + Shadow DOM traversal for Prime Video, YouTube, and iframe streaming players. Load unpacked once in `chrome://extensions`.
- **`mpv` (`%APPDATA%\mpv\input.conf`):** `Ctrl+Alt+F6/F7/F8/F9` maps deterministically to zoom steps and `panscan 0.0 / 0.5 / 1.0`. `WatchPadReceiver` uses Win32 `IsForegroundWindowFullscreen()` + `DetectVideoTarget()` (`Mpv` vs `Browser`).

## 5. Phone Companion (`phone-app/`), Pinch Zoom & 1-Tap Frame Analyzer
- **Moto Edge 40 (`phone-app/`):** Shares identical dual-RFCOMM UUIDs and `WatchPadReceiver` with `wear-app/`. Uses floating circular bottom bubbles, `0.75x` cursor speed, curved left-edge palm guard (`14.dp`), and right-edge thumb scroll rail.
- **Pinch-to-zoom (`P <delta>\n`):** Spread emits `P 120` (`Ctrl` + wheel UP), pinch emits `P -120` (`Ctrl` + wheel DOWN). Guarded by span-vs-centroid ratio (`1.1x` watch / `1.15x` phone) so 2-finger scrolling stays crisp.
- **1-Tap Frame Analyzer (`K VID_FRAME_ANALYZE\n`):** `FrameAnalyzerBridge.cs` captures the foreground monitor first, ensures `ShowFetcher` (`http://127.0.0.1:3456`) is running silently (`CreateNoWindow = true`), runs **Level-1 Visual** in the background (`gemini-helium` / `medium`), then pushes image + precomputed `visual` to `POST /api/frames/incoming` and reveals ShowSelector only when Level-1 is ready.
- **Global Desktop Hotkeys (`Program.cs`):** `Ctrl+Shift+1` (Frame Analyzer), `Ctrl+Shift+2` (Zoom Out `-0.05x`), `Ctrl+Shift+3` (Zoom In `+0.05x`), registered via Win32 `RegisterHotKey` with `MOD_NOREPEAT`.
- **Reliable daemon restart:** Relaunch `WatchPadReceiver.exe` via WMI `Win32_Process.Create` (not `Start-Process` or `explorer.exe`) and verify `[Listening]` + `[Hotkey]` lines in `%APPDATA%\WatchPadReceiver\receiver.log`.
