# PAI-pH-v1 — P.A.I. (Practical Assistant Inside)

**P.A.I.** is a local-first personal AI companion inspired by Iron Man's J.A.R.V.I.S. — built as a **Desktop AI assistant** (`PAI/`) paired with a native **Android holographic launcher & compact OS** (`PAI-Android/holo-os/`, package `app.pai.holoos`).

> **Note:** On-device preview screenshots marked *mockup* below are offscreen procedural renders matching the app's exact layout, colors, and controls (no physical `adb` device/emulator is attached in the build environment). Desktop `PAI/` visuals are real desktop assets from the repo.

---

## Current UI Preview (`v2.3.1` — Latest)

![PAI Compact OS v2.3.1 Update Preview](PAI-Android/pai_compact_v230_preview.png)

*Offscreen procedural UI preview of **PAI Compact OS `v2.3.1`** (`versionCode 7`):*
1. **01 / SLEEPING · Wake + Talk Pill** — Cyan reactor orb (`#00D4FF`), 11-app rotating 3D carousel, hands-free wake readiness (`"Hey PAI"` / `"Hey Prosenjit"`), state legend, and pinned **`TALK · TAP / HOLD`** pill at bottom center.
2. **02 / LISTENING · Hold-to-Talk & 4-Way Drag Orb** — Holding the center orb expands 4 drag-to-select wedges (**`BRIEF`**, **`PC LINK`**, **`APPS`**, **`IMAGES`**). Holding the bottom pill turns emerald (**`RELEASE TO SEND`**) for push-to-talk.
3. **03 / THINKING → SPEAKING · Main PAI Engine** — Shrunken reactor orb sits above the live glass chat window showing **`DESKTOP PAI` / `ON-DEVICE GEMINI` / `LOCAL TOOLS`** replies and executed tool tags (`TOOLS: get_weather, set_reminder`). Portrait `windowRect` ends at `748f` so the orange **`SPEAKING · TAP STOP`** pill never overlaps controls.
4. **04 / Auto-Rotate Landscape Dual-Pane HUD** — Rotating the phone flips seamlessly to a side-by-side layout: orb + carousel on the left, horizontal volumetric tether cone, main engine glass window on the right, and the **`TALK`** pill moved to top center beside **`PC: LINKED`**.

---

## Visual Evolution (`v1` → Concept → `v2.3.1`)

### Desktop Core Orb States (Reference Design for Mobile Sync)
![Desktop PAI Orb States](PAI/image/PAI_Orb_States.png)

*Desktop orb color language brought into Android `HoloCanvasView`: **Cyan** (`SLEEPING`), **Emerald** (`LISTENING`), **Amber** (`THINKING`), **Orange** (`SPEAKING`).*

### `v1` Legacy Android Preview (`app.pai.mobile`)
![PAI Android v1 Preview](PAI-Android/demo-preview.png)

*Original standalone companion preview (`PAI-Android/app/`): geometric avatar, local chat log, device speech prompt, and offline commands (`help`, `time`, `date`, `note:`, `notes`) with no Gemini connection or desktop bridge.*

### Holographic Concept Prototype (`pai_holo_os.py`)
![P.A.I. OS Holographic Concept](PAI-Android/pai_holo_os_preview.png)

*PyQt6 holographic phone OS prototype exploring the central animated orb, **hold-and-drag 4-button radial menu** (replacing tap), rotating 3D app carousel, volumetric tether cones, and emerging glassmorphic telemetry/gallery windows.*

![P.A.I. OS Interactive Animation](PAI-Android/pai_holo_os_demo.gif)

*144-frame animated walkthrough of the drag-to-select orb, carousel rotation, and emerging glass panels before porting everything to native Android `Canvas` at 60 FPS.*

---

## What We Built

### 1. Native Android Compact OS (`PAI-Android/holo-os/`, `app.pai.holoos`)
Built from scratch with Java + Android SDK 35 (`aapt2` / `javac --release 8` / `d8` / `zipalign` / `apksigner`) — no Gradle wrapper required, keeping APK size under `95 KB`.

- **`ui/HoloCanvasView.java`** — Custom 60 FPS procedural canvas with 11-icon depth-sorted rotating carousel, hold-and-drag 4-wedge radial orb (`BRIEF`, `PC LINK`, `APPS`, `IMAGES`), dual Portrait/Landscape dual-pane layout, volumetric glass window tether, and color-synced orb states.
- **`MainActivity.java`** — 11 real native scrollable glass panels + hands-free `SpeechRecognizer` loop + male `TextToSpeech` voice + pinned **`TALK`** pill (`tap` toggle or `hold ≥ 350 ms` push-to-talk).
- **`core/PaiEngine.java`** — Dual-mode AI brain: routes through Desktop PAI (`/api/mobile/chat`) when linked, or runs on-device Gemini 3-round `functionDeclarations` tool calling (`gemini-2.5-flash` → `gemini-2.5-flash-lite` → `gemini-2.0-flash`) with 12 tools + persistent `pai_memory` when standalone.
- **`actions/NetServices.java`** — Zero-key standalone integrations: Open-Meteo GPS weather + alerts, DuckDuckGo Instant Answer + Google News RSS, Flight comparison links, public LeetCode GraphQL (`daily` + search).
- **`core/DesktopBridge.java`** — Token-authenticated HTTP client for the Desktop PAI bridge, including `pai://connect` deep-link auto-pairing.
- **`core/AppUpdater.java` & `core/ApkProvider.java`** — In-app self-updater pulling signed APKs over LAN Wi-Fi from Desktop PAI with SHA-256 verification (plus GitHub Releases fallback) via a private read-only `ContentProvider`.
- **`core/AlertReceiver.java` & `core/LocalStore.java`** — Exact `AlarmManager` timed reminders with notifications, plus local JSON persistence (`SharedPreferences`).

### 2. The 11 Real Modules
| Slot | Module | Real Capabilities |
|---:|---|---|
| 01 | **PAI** | Main AI engine chat (Desktop Gemini, on-device Gemini w/ 12 tools, or local fallback), API key modal, `SPEAK: ON/OFF`, clear history |
| 02 | **BRIEF** | Morning brief (time-aware greeting, phone battery/RAM/cores, PC CPU/RAM/uptime), live headlines, watched-topic alerts |
| 03 | **WEATHER** | GPS or city lookup via Open-Meteo, 5-day forecast, WMO conditions, severe weather/disaster alert banner |
| 04 | **SEARCH** | `GENERAL` / `NEWS` / `DEEP` search (Desktop or standalone DuckDuckGo/RSS) + one-tap Google & Bing launch |
| 05 | **MSG** | WhatsApp & Telegram draft composer (`OPEN IN APP` or confirmed `SEND VIA PC`) + `PAI NLU` command bar |
| 06 | **IMAGES** | Real Desktop PAI HoloStudio image browser & generator + Android phone gallery picker |
| 07 | **APPS** | Live list & filter of all installed Android apps (`QUERY_ALL_PACKAGES`), launcher shortcuts, Wi-Fi/BT/Display/Sound settings |
| 08 | **CALLS** | Live call state (`READ_PHONE_STATE`), pickup (`acceptRingingCall`), confirmed hangup (`endCall`), confirmed `ACTION_CALL`, Desktop Vapi AI call |
| 09 | **TASKS** | Timed reminders (`+5m` / `+15m` / `+1h` / `+1d`) backed by `AlarmManager` + notification receiver |
| 10 | **PC** | In-app update check/install, direct Desktop link/ping, media/volume controls (PC or phone `AudioManager`), confirmed power controls (`LOCK`, `SLEEP SCR`, `STANDBY`, `RESTART`, `SHUTDOWN`), orb theme & auto-orbit |
| 11 | **TOOLS** | Flight Finder (Google Flights deep link builder) + Mobile LeetCode / DP Companion (live GraphQL) |

### 3. Desktop Mobile Bridge (`PAI/dashboard/mobile_api.py`, mounted in `PAI/dashboard/server.py`)
23 FastAPI endpoints exposing Desktop PAI securely over LAN Wi-Fi with one-time 6-character pairing keys and session tokens:
- **Pairing & Updates:** `GET /api/mobile/pair` (browser → `pai://connect` handoff), `GET /api/mobile/update/info`, `GET /api/mobile/update/apk` (streams APK with `X-SHA256`), `GET /api/mobile/ping`
- **AI & Intel:** `POST /api/mobile/chat`, `GET /api/mobile/status`, `GET /api/mobile/brief`, `POST /api/mobile/weather`, `POST /api/mobile/search`, `POST /api/mobile/flights`, `POST /api/mobile/leetcode`
- **Actions (confirmation-gated where destructive):** `POST /api/mobile/message`, `POST /api/mobile/power`, `POST /api/mobile/media`, `POST /api/mobile/call`
- **Images, Monitors & Reminders:** `GET /api/mobile/images`, `GET /api/mobile/images/file`, `POST /api/mobile/images/generate`, `GET/POST/DELETE /api/mobile/monitors`, `GET/POST /api/mobile/reminders`

---

## Changelog: `v1` → `v2.0` → `v2.1` → `v2.2` → `v2.3.0` → `v2.3.1`

| Version | Commit / Status | What Changed |
|---|---|---|
| **v1 Preview** | `9eb29e8`, `2383361`, `3ce0f58` | Initial `PAI` desktop + `PAI-Android` (`app.pai.mobile`) preview with offline commands (`help`/`time`/`date`/`note:`/`notes`), PowerShell build script, and Vapi calling script (`PAI-Android/calling/paicall.py`). |
| **Holo Concept** | `88f5de6` | Added Python/PyQt6 prototype (`pai_holo_os.py`) with central orb, hold-and-drag 4-way radial buttons (replacing tap), rotating carousel, glass windows, preview PNG, and demo GIF. |
| **v1.0 Holo OS** | `747f8ce` (Tag `PAIHoloOSv1DevAPK`) | First native 60 FPS Android APK (`app.pai.holoos`) compiled directly with Android SDK 35 tools (`build-holo.ps1`). |
| **v2.0 – v2.0.1** | `0bb1d28` (merged w/ v2.1) | Implemented the full 18-point **PAI Compact OS** spec — removed demo/placeholder panels, added 10 real modules, mounted `PAI/dashboard/mobile_api.py` in Desktop PAI, added `pai://connect` deep-link pairing, `/api/mobile/pair` HTML handoff, and `--port` conflict detection. |
| **v2.1.0** | `0bb1d28` | Added in-app auto-update system (`AppUpdater.java`, `ApkProvider.java`, `holo-os-meta.json`, SHA-256 verification) pulling APKs directly from Desktop PC over Wi-Fi (with GitHub Releases fallback). |
| **v2.2.0** | `329c218` | Added sensor auto-rotation (`fullUser`, `configChanges`) with **dual-pane Landscape HUD**, added **`PaiEngine.java`** + `/api/mobile/chat` (Desktop Gemini proxy + on-device Gemini 12-tool calling + memory), and expanded carousel to 11 apps by adding **`PAI`**. |
| **v2.3.0** | `6e0d590` | Added **`RECORD_AUDIO`** hands-free `SpeechRecognizer` loop mirroring Desktop PAI (`SLEEPING → LISTENING → THINKING → SPEAKING → SLEEPING`), wake phrases (`Hey PAI`, `Hey Prosenjit`, auto-sleep after 15 s), **male TTS voice** (`pickMaleVoice`, pitch `0.82`, rate `0.98`), replaced `VOICE` orb wedge with `BRIEF`, and removed voice/mic buttons. |
| **v2.3.1** *(local)* | Uncommitted | Added one pinned **`TALK` pill button** supporting **both tap-toggle and hold-to-talk (`≥ 350 ms`, release to send)** across Home and all panels; trimmed portrait `windowRect` bottom (`796f` → `748f`) to prevent overlap; added `onConfigurationChanged` positioning for landscape; rebuilt signed APK (`versionCode 7`, `94,685` bytes). |

---

## Challenges Faced & How We Solved Them

| # | Challenge | Root Cause | Solution |
|---:|---|---|---|
| 1 | **GitHub rejected `.apk` upload (`"We don't support that file type"`) & blank tag error** | `.apk` was dropped into the Release Markdown description box instead of **Attach binaries**, and `Tag: Select tag` was left blank; `PAI-Android/build/` is also `.gitignore`d. | Documented the **Attach binaries** box + tag creation flow, added zipped build output (`PAI-HoloOS-dev.zip`), and later eliminated manual GitHub downloads altogether with the in-app Wi-Fi auto-updater (`v2.1.0`). |
| 2 | **`Errno 10048` on port `8000` & `"Invalid or expired key"`** | Another running PAI Desktop instance held ports `8000`/`8001` with a different 6-digit pairing key than the standalone `dashboard.mobile_api` started on `8002`, and Windows Firewall only allowed `8000`/`8001`. | Added clean socket bind check + `--port` CLI flag in `mobile_api.py`, printed exact LAN URL, key, `pai://connect?...` deep link, and firewall note; explained running one server per port. |
| 3 | **Pairing opened in phone browser instead of the Android app** | Browser login page served the web remote UI (`localhost` also points to the phone itself on Android, never the PC). | Added `pai://connect?url=...&key=...` intent filter in `AndroidManifest.xml`, `handlePairingIntent()` in `MainActivity.java`, HTML-escaped `/api/mobile/pair` handoff page, and `TEST CONNECTION (PING)` with `localhost` warning. |
| 4 | **PowerShell 5.1 UTF-8 BOM broke JSON parsing** | `Set-Content -Encoding UTF8` in PowerShell 5.1 prepends a UTF-8 BOM (`\ufeff`), tripping Python `json.load()` on `holo-os-meta.json`. | Wrote `holo-os-meta.json` with `[System.IO.File]::WriteAllText(..., UTF8Encoding($false))` in `build-holo.ps1` and opened it with `encoding="utf-8-sig"` in `mobile_api.py`. |
| 5 | **Installing updates without fighting GitHub Releases** | Downloading APKs manually on mobile every iteration was slow and error-prone. | Built `ApkProvider.java` (private read-only `ContentProvider` serving cached APK bytes) + `AppUpdater.java` verifying `X-SHA256` against `/api/mobile/update/apk` before launching the Android package installer. |
| 6 | **Offscreen Qt preview bugs (`□□□` tofu glyphs & blown-out orb core)** | Qt `offscreen` mode doesn't preload Windows TTF fonts; `drawEllipse` kept a brush active inside `CompositionMode_Plus`, filling orb rings solid white; narrow `SPEAKING` orb pill and fixed chat bubble heights clipped text in `v2.3.x` preview. | Preloaded Windows system fonts via `QFontDatabase.addApplicationFont`, cleared brush (`NoBrush`) before ring strokes, added dark pill auto-sizing inside the shrunken orb, and switched preview chat bubbles to `QFontMetrics.boundingRect` wrapping. |
| 7 | **Android 10+ cellular call audio restriction** | Stock Android 10+ blocks third-party apps from injecting AI TTS audio into the cellular call uplink stream. | Implemented real native Telecom APIs for pickup (`acceptRingingCall`), confirmed hangup (`endCall`), and confirmed dial (`ACTION_CALL`); routed AI-talking-on-user's-behalf calls through Desktop PAI's Vapi VoIP bridge (`/api/mobile/call`). |
| 8 | **Voice self-echo, OEM mic beep & wanting both hands-free + button control** | Continuous `SpeechRecognizer` can hear PAI's own TTS output, and some OEMs beep on listener restart; users also needed manual push-to-talk alongside wake words. | Paused mic during `THINKING`/`SPEAKING` (re-arming after TTS ends), added `pickMaleVoice()`, kept wake phrases while `SLEEPING`, and added one dual-mode **`TALK`** pill (`tap` toggle / `hold ≥ 350 ms` `stopListening()` to finalize utterance). *(Stock `SpeechRecognizer` OEM beep trade-off noted below.)* |
| 9 | **Rotating portrait ↔ landscape without clipping or overlapping controls** | Fixed portrait coordinates broke in landscape and a floating `TALK` pill overlapped bottom panel controls. | Added `fullUser` + `configChanges` in `AndroidManifest.xml`, dual logical coordinates (`390×844` vs `844×390`) in `HoloCanvasView.java`, trimmed portrait `windowRect` bottom to `748f`, and repositioned `TALK` via `onConfigurationChanged`. |
| 10 | **Destructive-action safety & keeping secrets out of Git** | Remote power shutdown, phone calls, messages, API keys, and signing keys could cause harm or leak if unguarded. | Required explicit user confirmation dialogs + `confirmed=true` on backend `/power`, `/call`, and `/message`; kept `api_keys.json`, `.jks` signing keys, certs, and `build/` strictly excluded via `.gitignore`; Gemini API key stays private on-device. |

---

## Repository Structure

```text
PAI-pH-v1/
├── PAI/                               # Desktop PAI assistant (Python)
│   ├── dashboard/
│   │   ├── mobile_api.py              # 23-route FastAPI bridge for PAI Compact OS
│   │   └── server.py                  # Desktop server (mounts mobile_api)
│   └── image/                         # Desktop orb visuals & animations
└── PAI-Android/
    ├── pai_holo_os.py                 # PyQt6 holographic OS prototype
    ├── pai_compact_v230_preview.png   # Current v2.3.1 UI preview sheet
    ├── pai_holo_os_preview.png        # Concept still sheet
    ├── pai_holo_os_demo.gif           # Concept animated walkthrough
    ├── demo-preview.png               # Legacy v1 preview image
    ├── calling/                       # Vapi calling integration (paicall.py)
    ├── app/                           # Legacy v1 preview (app.pai.mobile)
    └── holo-os/                       # Native Android PAI Compact OS (app.pai.holoos)
        ├── build-holo.ps1             # Direct SDK 35 build + sign + SHA-256 metadata
        └── app/src/main/
            ├── AndroidManifest.xml
            ├── res/drawable/pai_icon.xml
            └── java/app/pai/holoos/
                ├── MainActivity.java
                ├── ui/HoloCanvasView.java
                ├── core/{PaiEngine,DesktopBridge,AppUpdater,ApkProvider,AlertReceiver,LocalStore}.java
                └── actions/NetServices.java
```

---

## Build, Run & Auto-Update (Windows)

### 1. Build the Signed Android APK
Requires JDK + Android SDK platform `35` & build-tools `35.0.0` (auto-detected at `%USERPROFILE%\.pai-mobile-tools\android-sdk` or `ANDROID_HOME`).

```powershell
powershell -ExecutionPolicy Bypass -File PAI-Android\holo-os\build-holo.ps1
```

Outputs (gitignored under `PAI-Android/build/`):
- `PAI-Android/build/PAI-HoloOS-dev.apk` (`v2.3.1`, `versionCode 7`, `94,685` bytes, SHA-256 `cd60acc6bf4c56448552d7aed3a418fa387ee4b95b56a7b4413f6745d80092e1`)
- `PAI-Android/build/holo-os-meta.json` (used by the in-app updater)

*(Keep `%USERPROFILE%\.pai-mobile-tools\pai-development.jks` safe so future builds install cleanly over existing versions without losing app data. Never commit it.)*

### 2. Start the Desktop Mobile Bridge
From inside `PAI/`:

```powershell
.\.venv\Scripts\python.exe -m dashboard.mobile_api
```

If port `8000` is already busy, pass `--port 8002` (and allow that port in Windows Firewall on your **Private** Wi-Fi profile). Connect your phone via the printed `pai://connect?...` deep link or manual LAN IP + 6-character pairing key (never `localhost` on Android).

### 3. Pull Updates Straight From Your Phone
Once paired over the same Wi-Fi network:
1. Rebuild `PAI-HoloOS-dev.apk` with `build-holo.ps1` (bumps `holo-os-meta.json`).
2. Restart `dashboard.mobile_api` if needed.
3. On Android: **`PC` → `CHECK UPDATE` → `INSTALL UPDATE`** (first time requires enabling *"Allow from this source"*).

---

## Known Limitations & Testing Status

- **Device testing:** APK compilation, `apksigner` v2+v3 verification, `mobile_api.py` `TestClient` checks, and offscreen visual previews are verified. Physical Android runtime execution (`adb` touch latency, mic timing, Telecom pickup/hangup, and OEM TTS male voice availability) has **not** been tested inside this environment.
- **Always-on voice beep:** Uses Android's stock `SpeechRecognizer`, which may play a chime when restarting on certain OEM ROMs (swap in Vosk/Porcupine for silent offline wake-word detection).
- **Cellular AI calling:** Direct pickup/hangup/dial run natively; having AI speak to the caller uses Desktop PAI's Vapi VoIP bridge due to Android 10+ uplink restrictions.
- **GitHub Releases:** Committing/pushing code does **not** auto-publish a Release APK (`PAI-Android/build/` is gitignored). Drop `PAI-HoloOS-dev.apk` into the **Attach binaries** box on a new GitHub Release tag when sharing publicly.
- **Local `v2.3.1` changes:** The latest `TALK` pill changes and `pai_compact_v230_preview.png` remain local until committed and pushed.
