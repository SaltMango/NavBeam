# NavBeam 🧭⚡

**Low-power, screen-off navigation, Android Auto, live map casting & ride tracking for motorcycle digital dashes.**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)
[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029%2B)-green.svg)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Language-Kotlin%20%2F%20Compose-purple.svg)](https://kotlinlang.org)
[![Maps](https://img.shields.io/badge/Maps-OpenStreetMap%20%2B%20MapLibre%20%2B%20BRouter-orange.svg)](https://www.openstreetmap.org/copyright)

NavBeam is an open-source, vendor-neutral Android companion app that puts turn-by-turn navigation, full offline maps, Android Auto, music, calls, and ride tracking onto your vehicle's digital display (like round TFT clusters) — **while keeping your phone screen completely OFF in your pocket or tank bag.**

> ⚠️ **Independent, Community Project:** NavBeam is an independent open-source project and is not affiliated with, endorsed by, or sponsored by any vehicle or hardware manufacturer. All hardware links and protocol profiles are unofficial community implementations designed strictly for interoperability with equipment you already own. NavBeam only streams a display video feed over Wi-Fi and reads control inputs; it never touches the engine, ECU, brakes, or any vehicle safety system. Use at your own risk.
>
> ⚖️ **Interoperability & Profile Disclaimer:** This project is intended solely for interoperability, research, and compatibility purposes. NavBeam does not include, distribute, or require copyrighted software, firmware, cryptographic keys, or proprietary libraries. Users are solely responsible for ensuring that any hardware profiles, configuration files, or data imported into or used with this project are obtained and utilized in accordance with applicable laws and respective license terms. The authors and contributors assume no liability for user-provided configurations, third-party profiles, or hardware interactions.

---

## Why NavBeam?

Normal screen mirroring keeps your phone's screen glowing at full brightness for the whole ride. Under sunlight, that drains your battery fast and overheats your phone.

NavBeam renders the map **off-screen** and sends it straight to your dash over Wi-Fi — **so your phone screen stays 100% OFF from start to finish.**

---

## Features

### 🗺️ Maps & Navigation
- **Full Offline OpenStreetMap Mode** — Ride completely offline with no internet and no API keys. Download (or import) regional map packs for offline vector maps, offline place search, and offline turn-by-turn routing.
- **Google Maps Modes (Optional)** — Prefer live Google traffic and Places search? Add your own Google **Directions** or **Routes v2** API key and switch between OSM and Google anytime.
- **Live Map Cast Mode (Free Ride)** — Just riding around without a destination? Cast a live moving map straight to your dash.
- **Turn-by-Turn Navigation** — Share any location or pin directly from Google Maps into NavBeam (or search in-app) with live distance, ETA, heading-up view, and automatic off-route rerouting.
- **Multi-Stop Routes** — Add, remove, and reorder stops along your trip before you roll out.
- **Two-Wheeler & Car Routing** — Pick your vehicle mode and toggle **Avoid Tolls**, **No Highways**, or **No Ferries**.
- **Saved Destinations & Offline Routes** — Bookmark favorite places with notes, and save full routes offline in **both directions** for zero-signal rides.
- **Arrow-Only Mode** — Skip the map video and show crisp turn-by-turn arrows only when you want maximum battery life.

### 🤖 Android Auto on Your Dash
- **Android Auto Projection** — Project Google Maps, Waze, Spotify, and your favorite Android Auto apps directly onto your bike's display.
- **Dash Mask & Framing** — Live preview with a round-dash bezel mask, landscape fullscreen mode, touch control on the preview, and separate **Navigation** and **Apps** crop/move adjustments.
- **Display Density (DPI)** — Switch between `160`, `180`, `200`, and `220 DPI` (`160` default keeps Google Maps' search, buttons, and keyboard unlocked).
- **Info Ring & Audio** — Show weather, battery, signal & GPS inside a rotating info ring, plus toggles for motorcycle profile, media/call forwarding, audio forwarding, and **Gemini voice mic**.
- **One-Tap Switch Guard** — Easily switch between NavBeam's native Map Stream and Android Auto without conflicts.

### 📍 Track Route & Ride History
- **Track Route (Saved Journey Maps)** — Toggle **Track** ON beside **Cast Map** to record your free ride with speed and elevation data. When you stop casting, NavBeam generates a **shareable poster map** with **Dark / Light** styles, custom title & notes, **Save to Gallery**, **Share Image**, and **GPX Export**.
- **Automatic Ride History** — Every connected dash session is logged automatically with route sketch, distance, duration, average & max speed, stops, battery usage, and phone temperature.

### 🎨 Customization & Cockpit Preview
- **7 Offline Map Themes** — Choose from `Voyager`, `Positron`, `Toner`, `Dark Matter`, `Midnight`, `Dash Day`, and `Dash Night`, plus **Day / Night / Auto** dash styling and **Light / Dark / System** app themes.
- **Route Line Styling** — Customize route colors (`Laser Purple`, `Acid Pink`, `Fuchsia`, `Black`, `Default Blue`, or any hex color), line thickness, and animated flow arrows.
- **Live Dash Cockpit Preview** — Preview the exact round bezel view (or raw frame) right on your phone, with quick toggles for **GPS speed**, **fuel range (DTE)**, and **incoming call preview**.
- **Stream Quality Presets** — Pick **Max**, **Smooth**, **Balanced**, **RE Stock**, **Battery Saver**, or dial in **Custom** FPS and bitrate per riding speed (Highway, City, Slow, Stopped, Cornering).
- **Distance Units** — Switch between **Kilometres** and **Miles**.

### 🕹️ Handlebar Controls, Media & Calls
- **Custom Joystick Mapping** — Remap your bike's joystick buttons in **Map** and **Media** modes (`Zoom in/out`, `Next/Previous song`, `Play/Pause`, `Volume up/down`, or `Nothing`) with optional action name flash on the dash.
- **Voice Guidance** — Choose **Off**, **Tone** (chime before turns), or **Voice** (spoken turn-by-turn directions) directly on your phone/headset.
- **Now-Playing & Caller ID** — See the current song and **Who's calling** on the dash (compact banner over the map or full native popup).
- **Answer / Reject Calls from Joystick** — Use **Up** to answer and **Down** to reject incoming calls without touching your phone.
- **Live Phone & Bike Badges** — Optionally show live phone battery, charging, GPS, signal, volume, **GPS speed**, and **fuel range (DTE)** on the dash.

### 🔋 Screen-Off Endurance, Profiles & Privacy
- **Screen-Off Riding & Live Notification** — Lock your phone and put it away; streaming and GPS keep running in the background with a live progress notification and Android 16 status-bar chip. Includes auto-connect, **Turn phone screen off**, **Keep dash awake**, and thermal protection.
- **Pluggable Hardware Profiles** — Import `.json` or `.navbeam` profiles from files, WhatsApp/Telegram/Mail, clipboard JSON, or an HTTPS/GitHub link — verify before activating, switch between multiple dashes, and share profiles with optional Wi-Fi password removal.
- **100% Local & Private** — No accounts, no cloud servers, no tracking. All rides, saved maps, and API keys stay on your phone.
- **One-Tap Diagnostics & Bug Reports** — Export local crash/ride logs as a `.zip` or open a pre-filled GitHub issue with zero personal data.
- **Easy App Updates** — Built-in GitHub Releases updater (manual or automatic on launch), plus full **Obtainium** support.

---

## How It Works

```
Destination / Maps Share ──▶ Route Engine (BRouter / Google) ──▶ Off-Screen Map Renderer (MapLibre / Tiles)
                                                                                  │
Android Auto (127.0.0.1:5277) ──▶ AAP/TLS Bridge & Framing ────────────▶ Hardware MediaCodec (H.264)
                                                                                  │
                                                                    Zero-Alloc RTP Packetizer (UDP)
                                                                                  ▼
                                                                     Vehicle TFT Cluster Display
                  ┌───────────────────────────────────────┴───────────────────────────────────────┐
                  │                 Hardware Profile Control Plane (UDP Broadcast)                │
                  │   • Wi-Fi Discovery (SSID / WPA2)     • Rolling Sequence TLVs                 │
                  │   • Ephemeral RSA/AES Handshake       • Heartbeat, Status & Joystick Inputs   │
                  └───────────────────────────────────────────────────────────────────────────────┘
```

1. **Off-Screen Render or Android Auto Capture:** NavBeam renders the map and turn cues off-screen (headless MapLibre PMTiles or cached Google tiles), or captures and frames the `800×480` Android Auto feed.
2. **Hardware Encoding:** Android's `MediaCodec` encodes the stream into low-bitrate H.264 (with software fallback and automatic recovery).
3. **Wireless Streaming:** Frames are sent as an RTP/UDP stream to the dash over local Wi-Fi while the control loop keeps the link alive and handles handlebar inputs.

---

## Download & Installation

**📦 Download the latest APK from [GitHub Releases](https://github.com/SaltMango/NavBeam/releases/latest)** and install it on your phone (enable "Install unknown apps" when prompted). No account required.

All releases are signed with the same release key so updates install in place without losing your rides, saved maps, or settings. You can also update right inside the app under **Menu → App Updates**.

### 🔄 Automatic Updates via Obtainium (Recommended)

1. Install **[Obtainium](https://github.com/ImranR98/Obtainium)** (free, open-source app manager).
2. Tap **Add App** and paste: `https://github.com/SaltMango/NavBeam`
3. Obtainium will notify you whenever a new NavBeam release is available.

---

## Quick Start

> **Note:** NavBeam is vendor-neutral and does **not** ship with proprietary keys or dash configs built in. Import a `.json` / `.navbeam` profile for your display before connecting.

1. **Import a Hardware Profile:**
   - Open **Hardware Profile** on first launch (or **Menu → Hardware profile**).
   - Import a `.json` / `.navbeam` file via **file picker**, **URL / GitHub link**, **Paste JSON**, or by sharing/opening the file directly in NavBeam.
   - Review the summary and activate it. Schema reference: [`DashProfile.json`](DashProfile.json).
2. **Pick Your Map Mode:**
   - Go to **Menu → Map & Routing API** and choose **OpenStreetMap** (download or import offline zones in **Offline Map Zones**) or enter your own **Google Directions** / **Google Routes v2** API key.
3. **Grant Permissions:**
   - Check **Menu → Permissions** for Location, Nearby Wi-Fi, Bluetooth, Notifications, and Battery Optimization exemption. Optionally enable **Notification access** (music & caller ID), **Calls** (joystick answer/reject), and **Microphone** (Android Auto voice).
4. **Hit the Road:**
   - **Turn-by-Turn:** Search a destination (or **Share** from Google Maps), add stops if you like, and tap **Send to Dash**.
   - **Live Map / Track Route:** Tap **Cast Map** (toggle **Track** ON to save a shareable Journey Map + GPX when you finish).
   - **Android Auto:** Turn on Developer Options → **Start head unit server** in Android Auto settings, connect from the **Auto** tab, and fine-tune framing in **Android Auto screen**.
   - Turn your phone screen **OFF** and ride!

---

## Tech Stack

- **Platform:** Native Android (`minSdk 29` / Android 10+, `targetSdk 36`, `arm64-v8a`), Kotlin `2.2`, Jetpack Compose, Material 3, Coroutines/Flow
- **Video Pipeline:** `MediaCodec` H.264 hardware encoder → Zero-allocation RFC 6184 RTP packetizer → UDP `DatagramSocket`
- **Android Auto Bridge:** Local AAP head unit client (`open-headunit`-based) with `Protobuf` (`4.33.6`) & `Conscrypt` (`2.6.1`)
- **Offline Maps & Routing:** MapLibre Native (`11.8.0`, bundled headless JNI adapter, PMTiles v3 + `.poi` SQLite search) & BRouter (`1.7.9`, `.rd5` routing)
- **Online Maps (Optional):** Google Maps SDK, Maps Compose, Places API, Directions API, and Routes API v2 (encrypted user-supplied API keys)
- **Storage & Diagnostics:** Local SQLite (`ride`, `saved_route`, `saved_location`, `saved_journey_map`), cloud backup disabled, `.zip` log export via `FileProvider`
- **Audio & Sensors:** Native `TextToSpeech`, `LocationManager` / Fused Location Provider, and `NotificationListenerService`

---

## Building from Source

```bash
# Clone the repository
git clone https://github.com/SaltMango/NavBeam.git
cd NavBeam

# Build debug APK and run unit tests
./gradlew :app:assembleDebug testDebugUnitTest
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

- **Native MapLibre Build:** Requires Android **NDK `27.1.12297006`** and SDK **CMake `4.1.2`** (`arm64-v8a` only). CMake fetches the pinned MapLibre source automatically, or you can point `NAVBEAM_MAPLIBRE_SOURCE` to an existing checkout. See [`docs/OSM_MAPLIBRE.md`](docs/OSM_MAPLIBRE.md).
- *No proprietary API keys are required to build or run.* Offline OSM mode works completely on-device without API keys.

---

## Documentation

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Navigation engine, camera controller, map systems, and frame streaming architecture.
- [`docs/OSM_MAPLIBRE.md`](docs/OSM_MAPLIBRE.md) — Headless MapLibre Native setup and offline PMTiles zone format.
- [`docs/TESTING.md`](docs/TESTING.md) — Test strategy and roadmap.
- [`docs/TODO.md`](docs/TODO.md) — Active roadmap and backlog.
- [`CHANGELOG.md`](CHANGELOG.md) — Release history and upgrade notes.

---

## Contributing & Hardware Profiles

Contributions, bug reports, and profile extensions are welcome! See [`CONTRIBUTING.md`](CONTRIBUTING.md) for guidelines.

- **Hardware Testing:** Report protocol behavior, connection results, and firmware compatibility for different vehicle models.
- **Hardware Profiles:** Help expand hardware profile definitions for new TFT dashes and DIY displays (ESP32 / Raspberry Pi).
- **Maneuver Mappings:** Help document and verify maneuver glyph hex codes.

---

## Data Attribution & Third-Party Licenses

- **OpenStreetMap:** Offline maps, POIs, and routing data are © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the [Open Database License 1.0 (ODbL 1.0)](https://opendatacommons.org/licenses/odbl/1-0/).
- **MapLibre Native (`11.8.0`):** Offline vector rendering, licensed under [BSD-2-Clause](https://github.com/maplibre/maplibre-native/blob/android-v11.8.0/LICENSE.md).
- **BRouter (`1.7.9`):** Offline routing engine and `car-vario.brf` / `lookups.dat` profiles, licensed under the [MIT License](https://github.com/abrensch/brouter/blob/master/LICENSE).
- **Noto Sans Bold glyphs (OpenMapTiles fonts v2.0):** Licensed under the SIL Open Font License 1.1.
- **Conscrypt / Protocol Buffers:** TLS provider and wire serialization for the Android Auto head unit bridge.

---

## License & Legal Disclaimer

NavBeam is licensed under the **[GNU General Public License, Version 3 (GPLv3)](LICENSE)**. See [`NOTICE`](NOTICE) for additional legal details.

- **Interoperability & Clean-Room Design:** This project is intended strictly for interoperability, research, and compatibility purposes. It does not include, distribute, or require copyrighted software, firmware, cryptographic keys, or proprietary libraries.
- **User Responsibility for Profiles:** Users and contributors are solely responsible for ensuring that any hardware profiles, vendor configurations, or parameters imported into NavBeam comply with all applicable laws, intellectual property rights, and third-party terms. The maintainers assume no responsibility or liability for user-imported profiles or third-party hardware interactions.
- **Trademarks:** All product names, logos, and brands are property of their respective owners. All company, product, and service names used in this project are for identification and interoperability purposes only. Use of these names, logos, and brands does not imply endorsement.
