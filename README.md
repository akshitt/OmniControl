# WatchPad

Bluetooth RFCOMM wireless trackpad, voice mic, swipe keyboard, and video remote for **Samsung Galaxy Watch 7 (Wear OS 5)** and **Moto Edge 40 (Android)** — both sharing the same **Windows 10/11** desktop companion (`WatchPadReceiver`).

## Project Map
- `windows-receiver/WatchPadReceiver/` — .NET 8 WinForms tray daemon (`WatchPadBT` `7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40` + `WatchPadAudio` `7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d41`, Whisper.net `base.en`, `SendInput`, Chrome/`mpv` zoom dispatch).
- `wear-app/` — Galaxy Watch 7 Wear OS 5 Compose app (`app/build/outputs/apk/release/app-release.apk`, ~1.73 MB R8 debug-signed).
- `phone-app/` — Moto Edge 40 Android Compose app (`app/build/outputs/apk/release/app-release.apk`, ~1.65 MB R8 debug-signed): tall `20:9` pOLED trackpad, `14dp` curved left-edge palm guard, right-edge thumb scroll rail, bottom thumb dock (`Keyboard · Mic · Video · R`), split mini-trackpad + flat full-width swipe QWERTY keyboard, phone video remote + `1.00×`–`1.75×` zoom viewfinder.
- `chrome-extension/` — MV3 extension (`Alt+Shift+6/7/8/9`) for Chrome / Prime Video / streaming zoom.

---

## 1. Run `WatchPadReceiver.exe` on Windows

1. Launch the compiled tray receiver:
   ```powershell
   .\windows-receiver\WatchPadReceiver\bin\Release\net8.0-windows10.0.19041.0\WatchPadReceiver.exe
   ```
   *(Requires the .NET 8 Desktop Runtime on Windows 10/11 with Bluetooth enabled.)*
2. Click the **WatchPad** icon in the Windows system tray to view connection status, adjust cursor/scroll speed, toggle **Natural Scroll** (default: on), enable **App-Aware Bezel**, or toggle **Start with Windows**.
3. Optional self-test check:
   ```powershell
   .\windows-receiver\WatchPadReceiver\bin\Release\net8.0-windows10.0.19041.0\WatchPadReceiver.exe --self-test
   ```

---

## 2. Pair Galaxy Watch 7 with Windows over Bluetooth

1. On Windows, open **Settings → Bluetooth & devices → Add device → Bluetooth**.
2. On the Galaxy Watch 7, open **Settings → Connections → Bluetooth** so the watch is discoverable (or ensure it is already paired to your PC).
3. Select your Galaxy Watch 7 on Windows and confirm the pairing PIN on both devices.
4. Keep `WatchPadReceiver.exe` running in the system tray (it advertises RFCOMM service `WatchPadBT`, UUID `7b5c9f10-4e2a-4d88-9c31-6a1f0e8b2d40`).
5. Open **WatchPad** on the watch, tap **`[⇄]`** (or use the device picker on first launch), and select your Windows PC.

---

## 3. Sideload `app-debug.apk` via Wireless Debugging (ADB)

Ensure your PC and Galaxy Watch 7 are on the **same Wi-Fi network** and `adb` (Android Platform Tools) is installed on Windows.

1. **Enable Developer Options on the watch:**
   - Open **Settings → About watch → Software information** and tap **Software version** 5 times until Developer Mode is enabled.
2. **Enable Wireless Debugging:**
   - Open **Settings → Developer options → ADB debugging** (turn ON) → **Wireless debugging** (turn ON).
3. **Pair with ADB (first time only):**
   - On the watch under **Wireless debugging**, tap **Pair new device** to see the pairing IP:port and 6-digit code.
   - On Windows:
     ```powershell
     adb pair <WATCH_IP>:<PAIR_PORT>
     ```
     Enter the 6-digit pairing code when prompted.
4. **Connect & Install the APK:**
   - Note the main **IP address & Port** shown on the watch's **Wireless debugging** screen (different from the pairing port).
   - On Windows:
     ```powershell
     adb connect <WATCH_IP>:<CONNECT_PORT>
     adb install -r .\wear-app\app\build\outputs\apk\debug\app-debug.apk
     ```
   - *(Tip: turn off **Wireless debugging** after installing to save watch battery.)*

---

## 4. Gesture & Bezel Cheat Sheet

### Touchpad Gestures
| Gesture | Action | Wire Command |
| :--- | :--- | :--- |
| **1-finger drag** | Move cursor (velocity-curved acceleration) | `M <dx> <dy>` |
| **1-finger tap** | Left Click | `C L` |
| **2-finger tap** | Left Click *(default; toggleable to Right Click in Quick Drawer)* | `C L` / `C R` |
| **Long press (450 ms)** or **6 o'clock `R-Click` pill** | Right Click | `C R` |
| **Double-tap & hold, then drag** | Click-and-drag (left button held until release) | `D L` → `M ...` → `U L` |
| **2-finger swipe UP** | Scroll **DOWN** (scrollbar moves down) | `S -<delta>` |
| **2-finger swipe DOWN** | Scroll **UP** (scrollbar moves up) | `S <delta>` |

### Outer Rim Bezel & Rotary Input
Trace the **outer 12% circular rim** (or use Wear OS rotary input) to send `B +1` (CW) / `B -1` (CCW):

| Active Profile | Clockwise (`B +1`) | Counter-Clockwise (`B -1`) |
| :--- | :--- | :--- |
| **AUTO** *(default)* | Switches automatically by foreground Windows app: Browsers/PDF → **SCROLL**, YouTube/VLC/Spotify → **VOLUME**, PowerPoint/Slides → **SLIDES** | Same |
| **SCROLL** | Scroll Down | Scroll Up |
| **VOLUME** | Volume Up | Volume Down |
| **SLIDES** | Next Slide (`→`) | Previous Slide (`←`) |
| **OFF** | Disabled | Disabled |

### 4-Way Inward Edge Flicks
Flick sharply **inward** from the outer rim:

| Starting Edge | Action | Wire Command |
| :--- | :--- | :--- |
| **Left edge (9 o'clock) → inward** | Browser/App Back (`Alt+Left`) | `K BACK` |
| **Right edge (3 o'clock) → inward** | Browser/App Forward (`Alt+Right`) | `K FWD` |
| **Top edge (12 o'clock) → inward** | Switch Window (`Alt+Tab`) | `K ALTTAB` |
| **Bottom edge (6 o'clock) → inward** | Media Play / Pause | `K PLAYPAUSE` |

### Watch Controls
- **Top bar:** Connection dot (Green = connected, Amber = reconnecting), active bezel profile chip, and **`[⇄]`** Quick Drawer (switch PC, sensitivity, bezel mode, 2-finger tap action, Stealth Dim).
- **Outer 6 dp dead zone:** Ignores accidental palm/sleeve grazes.
