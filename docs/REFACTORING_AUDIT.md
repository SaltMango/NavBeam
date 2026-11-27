# NavBeam Architectural & Structural Refactoring Audit

This document captures the read-only architectural and structural audit of **NavBeam** to refactor the repository into a **modular, compact layout** built around a strict **"one file, one task"** rule for core components.

### Core Principle: "One File, One Task"
- **Single responsibility per file:** Every core file owns exactly one cohesive task (one protocol codec, one hardware/transport controller, one state coordinator, one screen, one reusable UI widget/modal, or one persistence store).
- **Split multi-task monoliths:** Files performing 2+ distinct jobs are decomposed into focused single-task files.
- **Avoid micro-file sprawl:** Small data classes, sealed states/events, or interfaces (`< 35` lines) that exist solely for one task live inside that task's file (or a single `Models.kt` per feature).

---

## 1. Pain-Point & Violation List

### A. Multi-Task Monoliths (Mixed Responsibilities)

| File | Lines | Distinct Jobs Mixed in One File |
| --- | --- | --- |
| `viewmodel/DashViewModel.kt` | 1,679 | **(1)** UI state/actions; **(2)** Wi-Fi/session reconnect, auth-retry, & give-up alert timers; **(3)** `DashKeepAliveService` FGS lifecycle; **(4)** GPS + `NavigationEngine` + auto-reroute; **(5)** `MotionProfile` hysteresis + thermal status; **(6)** off-screen `Bitmap` + `RenderState` hash + `Canvas` call-overlay drawing (`drawDashOverlays`); **(7)** `CallController` / `MediaInfoProvider` / joystick mapping; **(8)** `BatteryManager` polling + `RideRecorder` aggregation. Also holds dead `updateThermal()` (0 callers). |
| `ui/screens/RouteScreen.kt` | 1,663 | Map preview, draggable multi-stop search bar, predictions dropdown, recents/saved places/offline routes sheet, tile prefetch card, inline Quick Ride Settings sheet (duplicated with `DashScreen.kt`), connection overlay, and save/edit/missing-profile dialogs. |
| `ui/screens/ProfileSetupScreen.kt` | 1,497 | Hero cards, saved profiles list, SAF file import, `ClipboardManager` paste dialog, URL import dialog, Verify Profile dialog, `FileProvider` `.json` export/share, and runtime permission launcher (dialogs duplicated with `LoadProfileModal.kt`). |
| `ui/screens/HomeScreen.kt` | 1,186 | Active guidance HUD, readiness warnings, Wi-Fi connection card (duplicated permission/battery/resume logic with `DashScreen.kt`), Places search + Quick Pins, 2x2 quick-settings grid, last-ride card, missing-profile empty screen, and API key dialog (duplicated with `MenuScreen.kt`). |
| `ui/components/NavBeamComponents.kt` | 1,114 | Design-system kitchen sink: cards, sections, buttons, chips, badges, toggle, segmented control, progress bar, stats/metric cards, quick tiles, search bar, empty state, rows, top bar, HSV `ColorWheelPicker`/`ColorPickerDialog`, plus dead `getCurrencySymbol` and `NumField`. |
| `ui/screens/MenuScreen.kt` | 987 | Settings menu UI, direct `SettingsPrefs`/`RideDiagnostics`/`DiagReporter`/`UpdateChecker` IO, and 6 inline dialogs (`StreamQualityDialog`, `NavModeDialog`, `CustomConfigDialog`, bike name, API key, OSM info). |
| `dash/profile/ProfileUrlImporter.kt` | 889 | Mixes 5 jobs: DNS interface (`DnsResolver`), SSRF IPv4/IPv6 CIDR validator, raw HTTP/1.1 + chunked/bounded stream client, pinned-IP SNI `SSLSocketFactory`, and URL/GitHub-`blob` normalization + redirect orchestrator. |
| `dash/DashSession.kt` | 786 | Connection/auth state machine, RX loop + watchdogs + heartbeat schedulers, AES-CBC decrypt, AND TBT distance/unit/ETA formatting (`updateNavigation`, `toDashDistance`, `liveRouteCard`). |
| `dash/nav/Router.kt` | 608 | Mixes `RouteError`/`RouteOutcome`, provider routing dispatch, Google Directions API transport + HTML/JSON parser, Google Routes v2 transport + JSON parser, and shared geometry/HTTP helpers. |
| `ui/screens/DashScreen.kt` | 601 | Dash cockpit UI, duplicated permission/battery/Wi-Fi resume observers, joystick pan loop, and duplicated `QuickRideSettings` bottom sheet. |
| `ui/navigation/AppNavigation.kt` | 568 | NavHost + bottom bar, side-effect routing, inline crash-report `AlertDialog` executing `DiagReporter`/`RideDiagnostics` IO, and `UpdatePrompt()` hosting. |
| `dash/profile/DashProfileJsonCodec.kt` | 551 | Bounded UTF-8 stream reader, JSON deserializer, JSON serializer, and TLV/hex string parsing (duplicates validation constants from `DashProfileValidator.kt`). |
| `viewmodel/RouteViewModel.kt` | 532 | Places SDK client & autocomplete debounce, `SharedPreferences` recents JSON store, Android `Geocoder` lookup, `LocationManager` fallback, multi-stop manipulation, and outbound+return offline archival (coupled directly to `DashViewModel` parameter). |
| `ui/components/LoadProfileModal.kt` | 515 | Bottom sheet + paste-JSON dialog + Verify Profile dialog + `ClipboardManager`, `DashProfileManager`, `AuthPrefs`, and `DashViewModel` mutations. |
| `data/UpdateChecker.kt` | 415 | GitHub Releases REST fetch, semver/SHA-256 comparison, redirect-safe APK download, signing-cert verification, and `FileProvider` package installer launcher. |
| `dash/nav/NavigationEngine.kt` | 386 | Route snapping, ETA exponential smoothing, off-route hysteresis, maneuver announce, plus Android `Dbg` logging. |
| `data/NavBeamDb.kt` | 373 | `SQLiteOpenHelper` schema/migrations + 3 separate table DAOs (`saved_location`, `ride`, `saved_route`). |
| `dash/map/TileProvider.kt` | 338 | In-memory `LruCache` + disk PNG cache + `ConnectivityManager` internet network binding + rate-limited Google `mt1.google.com` HTTP client (with `Thread.sleep`) + route corridor prefetcher. |
| `ui/components/NavBeamMap.kt` | 325 | Map Compose wrapper, custom marker `Bitmap` generators, and inline `LocationManager`/`FusedLocationProviderClient` GPS calls inside `@Composable`. |
| `data/DiagReporter.kt` | 299 | Regex PII/secret `redact()`, crash prompt tracking/summary, Downloads zip export, SQLite perf CSV builder, and GitHub Issue / `FileProvider` intent launchers. |
| `dash/nav/Route.kt` | 295 | Pure routing models + OSRM/Google maneuver parsing **plus** 160-line hardware-profile glyph lookup (`Maneuver.dashCode`) coupled to `DashProfileManager`. |
| `dash/DashWifiManager.kt` | 278 | Wi-Fi radio `BroadcastReceiver`, prefix scan matching, `WifiNetworkSpecifier` request lifecycle, and auto-reconnect loop. |

### B. Over-Split Micro-Files & Dead Files to Consolidate / Delete

- **`dash/camera/`:** `CameraController.kt` (18), `CameraPosition.kt` (13), and `CameraTarget.kt` (11) -> fold into `DefaultCameraController.kt` (`CameraController.kt`). **Delete** `CameraSettings.kt` (10 lines, 0 callers).
- **`dash/mode/`:** `ArrowModeController.kt` (21) -> fold into `NavigationModeController.kt` (39).
- **`dash/nav/`:** `TimeSource.kt` (7) -> `core/TimeSource.kt`. `NavigationResult.kt` (7), `NavigationLocation.kt` (12), `NavigationEvent.kt` (19), `CompiledRoute.kt` (34), `NavigationState.kt` (47) -> consolidate `NavigationLocation` into `core/CoreModels.kt` and the engine contracts into `nav/engine/NavigationModels.kt`.
- **`media/`:** `MediaModels.kt` (27) and `CallInfoProvider.kt` (24) -> fold `NowPlaying` into `MediaInfoProvider.kt` and `CallInfo`/`CallInfoProvider` into `CallController.kt`.
- **`data/` & `util/` catch-all:** `AuthPrefs.kt` (35) -> fold into `core/SettingsStore.kt`. `GarageModels.kt` (58, legacy name holding `Ride`) -> `rides/Ride.kt`. `Telemetry.kt` (37) + `BuildId.kt` (42) -> fold into `diagnostics/DiagLogStore.kt`. Eliminate `util/` completely by moving remaining files into `core/`, `diagnostics/`, and `nav/routing/`.
- **Dead UI files/functions:** **Delete** `ui/components/BarChart.kt` (84 lines, 0 callers), **Delete** `ui/components/CircularDash.kt` (277 lines, 0 callers), remove dead `getCurrencySymbol` and `NumField` from `NavBeamComponents.kt`, and remove dead `updateThermal()` from `DashViewModel.kt`.

### C. Boundary, Concurrency, & `AGENTS.md` Violations

1. **Upward transport -> ViewModel dependency:** `DashSession.kt` directly reads `DashViewModel.DEBUG_FORCE_MANEUVER` and `DashViewModel.DEBUG_SUPPRESS_NAV_INFO`.
2. **Global mutable singleton across pure logic:** `DashProfileManager.activeProfile.value` is read statically by `DashSession.kt`, `DashSocket.kt`, `DashAuth.kt`, `DashCommands.kt`, `DashPacket.kt`, `DefaultFrameStreamer.kt`, `MapModeController.kt`, and `Route.kt`.
3. **"Pure Kotlin" layers polluted by Android:** `NavigationEngine.kt` imports `util.Dbg`; `RouteJsonCodec.kt`, `NalProcessor.kt`, and `DefaultFrameStreamer.kt` call `android.util.Log` (requiring `try/catch (Throwable)` hacks in `DefaultFrameStreamer` for JVM tests); `Router.kt` imports `data.DiagReporter`.
4. **Hardcoded Dispatchers & Unmanaged Scopes (`AGENTS.md` Rule 1):** `Dispatchers.IO`/`Default`/`Main` are hardcoded in `DashSession.kt`, `DashSocket.kt`, `TileProvider.kt` (plus `Thread.sleep` at line 275), `SyncRepository.kt`, `RidesViewModel.kt`, `RouteViewModel.kt`, `DashViewModel.kt`, `AppNavigation.kt`, and `UpdatePrompt.kt`. `TileProvider.kt`, `SyncRepository.kt`, and `DefaultFrameStreamer.kt` create internal `CoroutineScope`s with no `close()` lifecycle hook, while `BuildId.kt` and `ExitInfoCollector.kt` spawn raw `Thread { ... }.start()`.
5. **Stateful / I/O-heavy Composables (`AGENTS.md` Rule 1):** `NavBeamMap.kt` calls `LocationManager`/`FusedLocationProviderClient` directly; `HomeScreen.kt`, `RouteScreen.kt`, `MenuScreen.kt`, `DashScreen.kt`, `AppNavigation.kt`, and `UpdatePrompt.kt` run preferences, SQLite/diagnostic zip IO, and `UpdateChecker` network calls directly inside UI code.

### D. Root Clutter, Stale Docs, & Test Gaps

- **Root & untracked clutter:** `dash.log` sits at repo root (written by `capture-logs.sh` even though `/captures/` is already in `.gitignore`); `ARCHITECTURE.md` and `TODO.md` sit at root instead of `docs/`; `assets/navbeam_integrated_arrow.svg` is unreferenced in app code; `app/src/main/assets/` is an empty gitignored folder; `app/release/` holds local untracked build output.
- **Keep `DashProfile.json` at root (or update all links + test together):** `TEMPLATE_SCHEMA_URL` in `ProfileSetupScreen.kt` / `HomeScreen.kt`, `README.md`, and `DashProfileJsonCodecTest.kt` (lines 300–302) all assert/link `DashProfile.json` at project root.
- **Docs drift:** `AGENTS.md` (lines 74–75) cites `@docs/HLD-LLD.md` and `@docs/design/` (neither exists in `docs/`); `TODO.md` still marks CI workflow & URL profile import unchecked despite `.github/workflows/ci.yml` and `ProfileUrlImporter.kt` existing; `README.md` and `MapRenderer.kt` still describe OpenFreeMap/OSM/OSRM while `app/build.gradle.kts` uses Google Maps/Directions/Routes/Places (`maplibre` commented out).
- **Test hygiene & gaps:** `FrameStreamerTest.kt` uses `Thread.sleep(10)` (violates `AGENTS.md` Testing Rule 3) and `ExampleUnitTest.kt` is dead boilerplate. Zero unit tests exist for `DashSession`, `DashNavFormatter`, `Mercator`, `MotionProfile`, `MapRenderer`, `TileProvider`/`TileCache`, `PolylineCodec`, `NavBeamDb` stores, `RideRecorder`, `DiagLogStore`, or any `ViewModel`.

---

## 2. Architecture Choice & Target Directory / File Map

### Module Layout Decision: Compact Package-by-Feature Inside `:app`
Keep a **single `:app` Gradle module** (`settings.gradle.kts`) organized into strict feature packages with a **zero-Android pure-Kotlin inner core**, rather than splitting into multiple Gradle subprojects now. Adding extra Gradle modules today conflicts with `AGENTS.md` (*"Keep it lean"*) and duplicates build/lint/R8 config; enforcing clean package boundaries inside `:app` first makes optional extraction of a `:core-protocol` JVM module straightforward later.

### Root & Repository Hygiene Map

| Current Path | Target Path | Responsibility |
| --- | --- | --- |
| `ARCHITECTURE.md` | `docs/ARCHITECTURE.md` | Architecture reference kept alongside `docs/TESTING.md` (updated for refactored layers). |
| `TODO.md` | `docs/TODO.md` | Project roadmap/backlog pruned of already-shipped items. |
| `capture-logs.sh` | `scripts/capture-logs.sh` | ADB logcat capture helper writing to gitignored `captures/dash.log`. |
| `dash.log` (untracked) | *Delete (write future output to `captures/dash.log`)* | Removes workspace root log clutter. |
| `assets/navbeam_integrated_arrow.svg` | `docs/assets/navbeam_integrated_arrow.svg` | Design/brand vector reference out of repo root. |
| `DashProfile.json` | *Keep at root* | Public template referenced directly by `README.md` and in-app GitHub schema links. |

### Production Code Map (`app/src/main/java/io/github/saltmango/navbeam/`)

#### `core/` (Shared infrastructure & platform stores)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `util/AppDispatchers.kt` | `core/AppDispatchers.kt` | Defines injectable coroutine dispatcher interface and production single-thread/IO pools. |
| `dash/nav/TimeSource.kt` | `core/TimeSource.kt` | Abstracts wall-clock and monotonic elapsed time for deterministic domain logic and tests (pure Kotlin + `SystemTimeSource`). |
| `dash/nav/GeoPoint.kt`, `dash/nav/NavigationLocation.kt` | `core/CoreModels.kt` | Pure-Kotlin geographic primitives (`GeoPoint`, `NavigationLocation`, distance/projection math) shared across features. |
| `util/Dbg.kt`, `util/Telemetry.kt` (sink port) | `core/AppLog.kt` | Pure-Kotlin logger & non-fatal event sink interface + debug-gated Android bridge removing `android.util.Log` and `diagnostics/*` imports from pure packages. |
| `data/DiagReporter.kt` (`redact`) | `core/LogRedactor.kt` | Pure-Kotlin regex redactor stripping coordinates, SSIDs, API keys, and passwords from error/log strings. |
| `util/SecretStore.kt` | `core/SecretStore.kt` | Encrypts and decrypts sensitive local preferences using Android Keystore AES-GCM. |
| `data/SettingsPrefs.kt`, `data/AuthPrefs.kt` | `core/SettingsStore.kt` | Persists rider settings, onboarding/skip flags, and Keystore-encrypted API keys behind a testable `KeyStore` interface. |
| `data/MapProviderMode.kt` | `core/MapProviderMode.kt` | Enumerates routing/basemap provider modes (`DIRECTIONS`, `ROUTES`, `OSM`) and key requirements. |
| `data/MapsKeyManager.kt` | `core/MapsKeyManager.kt` | Reads the active provider's API key from `SettingsStore`, initializes Places, and masks keys for display. |
| `util/DeviceName.kt` | `core/DeviceIdentity.kt` | Resolves a sanitized local device hostname and hardware model string. |
| `util/DeviceReadiness.kt` | `core/DeviceReadiness.kt` | Checks battery-optimization exemptions and builds Android system settings/exemption intents. |
| `data/NavBeamDb.kt` (schema only) | `core/NavBeamDb.kt` | Owns SQLite database creation, versioned migrations, and transactional helper access. |
| *(New)* | `core/AppContainer.kt` | Manual DI graph instantiated by `NavBeamApplication` holding shared stores, `AppDispatchers`, `applicationScope`, repositories, and dash coordinators (zero Hilt). |

#### `diagnostics/` & `updates/` (Local telemetry, crash handling, self-update)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `util/CrashGuard.kt` | `diagnostics/CrashGuard.kt` | Installs the uncaught exception handler to persist redacted crash traces before delegating. |
| `util/ExitInfoCollector.kt` | `diagnostics/ExitInfoCollector.kt` | Records OS `ApplicationExitInfo` ANR/crash tombstones on API 30+ into local diagnostics. |
| `data/RideDiagnostics.kt`, `util/Telemetry.kt`, `util/BuildId.kt` | `diagnostics/DiagLogStore.kt` | Maintains bounded local ride/error log files, app build-ID fingerprint, and redacted `.zip` bundle export. |
| `data/DiagReporter.kt` (remainder) | `diagnostics/DiagExporter.kt` | Tracks unseen crash prompts, saves `.zip` logs to `Downloads`, builds anonymous ride-perf CSVs, and creates GitHub/share intents. |
| `data/UpdateChecker.kt` (network/SHA half) | `updates/GitHubReleaseClient.kt` | Queries GitHub Releases, validates semver/URLs, and streams SHA-256-verified APK updates to cache. |
| `data/UpdateChecker.kt` (installer half) | `updates/ApkInstaller.kt` | Verifies downloaded APK signing certificates and launches Android's `FileProvider` install prompt. |

#### `dash/profile/` (Vendor-neutral hardware profile schema, validation, & import)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `dash/profile/DashProfile.kt` | `dash/profile/DashProfile.kt` | Pure-Kotlin immutable hardware profile models (`DashProfile`, `NetworkConfig`, `DisplayConfig`, `CommandProtocolConfig`). |
| `dash/profile/DashProfileValidator.kt` | `dash/profile/DashProfileValidator.kt` | Validates untrusted profile fields, IDs, ports, bounds, and private/LAN gateway IPs. |
| `dash/profile/DashProfileJsonCodec.kt` | `dash/profile/DashProfileJsonCodec.kt` | Serializes and deserializes bounded (64 KB) UTF-8 JSON profile streams and TLV specs. |
| `dash/profile/DashProfileManager.kt` | `dash/profile/DashProfileRepository.kt` | Loads, selects, saves atomically, and deletes validated profiles in app-private storage as a `StateFlow`. |
| `dash/profile/ProfileFileImporter.kt` | `dash/profile/ProfileFileImporter.kt` | Reads user-selected SAF `.json`/`.navbeam` URIs and sanitizes export filenames. |
| `dash/profile/ProfileUrlImporter.kt` (SSRF + DNS) | `dash/profile/UrlSafetyPolicy.kt` | Normalizes HTTPS/GitHub-`blob` URLs and enforces SSRF/private-CIDR blocking against resolved IPs. |
| `dash/profile/ProfileUrlImporter.kt` (TLS + HTTP) | `dash/profile/PinnedHttpsClient.kt` | Executes bounded HTTP/1.1 + chunked fetches over SNI sockets pinned to pre-validated IPs. |
| `dash/profile/ProfileUrlImporter.kt` (orchestration) | `dash/profile/ProfileUrlImporter.kt` | Orchestrates bounded redirect-following profile downloads and hands payloads to `DashProfileJsonCodec`. |

#### `dash/protocol/`, `dash/link/`, `dash/video/`, `dash/render/` (Display transport & offscreen projection)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `dash/protocol/DashPacket.kt` | `dash/protocol/DashPacket.kt` | Pure-Kotlin binary TLV packet builder, sequence patcher, and bounded incoming parser parameterized by `ProtocolConfig`. |
| `dash/protocol/DashCommands.kt` | `dash/protocol/DashCommands.kt` | Pure-Kotlin profile-driven protocol command and route-card/media payload assembler. |
| `dash/DashAuth.kt` | `dash/protocol/DashAuth.kt` | Pure-Kotlin RSA public-key validator and AES-256 session-key handshake state machine. |
| `dash/nav/Route.kt` (glyph map lines 85–244) | `dash/protocol/ManeuverDashMapper.kt` | Pure-Kotlin mapper converting routing `Maneuver`s to active `DashProfile` glyph hex codes. |
| `dash/DashConfig.kt` | `dash/link/DashWifiConfig.kt` | Persists rider SSID prefix overrides, learned dash SSID, and Keystore-encrypted Wi-Fi passphrase. |
| `dash/DashWifiManager.kt` | `dash/link/DashWifiManager.kt` | Discovers dash hotspots by prefix and binds `WifiNetworkSpecifier` connections with auto-reconnect. |
| `dash/DashSocket.kt` | `dash/link/DashSocket.kt` | Manages UDP control TX/RX sockets (with peer-IP validation) and RTP video datagram sends. |
| `dash/DashKeepAliveService.kt` | `dash/link/DashKeepAliveService.kt` | Runs the `connectedDevice`/`location` foreground service and `PARTIAL_WAKE_LOCK` during active rides. |
| `dash/DashSession.kt` (formatting half) | `dash/link/DashNavFormatter.kt` | Pure-Kotlin formatter converting `NavigationState` and media/call metadata into dash TBT units, distances, and ETA strings. |
| `dash/DashSession.kt` (state machine) | `dash/link/DashSession.kt` | Drives the dash connection, auth burst, RX dispatch, watchdogs, and heartbeat schedulers (no `DashViewModel` imports). |
| `dash/video/NalProcessor.kt` | `dash/video/NalProcessor.kt` | Pure-Kotlin Annex-B H.264 NAL splitter, baseline SPS rewriter, and SPS/PPS-to-IDR bundler. |
| `dash/video/RtpPacketizer.kt` | `dash/video/RtpPacketizer.kt` | Pure-Kotlin zero-allocation RFC 6184 RTP single-NAL and FU-A packetizer. |
| `dash/video/DashEncoder.kt` | `dash/video/DashEncoder.kt` | Configures and drains Android `MediaCodec` H.264 hardware/software surface encoders. |
| `dash/video/FrameStreamer.kt`, `dash/video/DefaultFrameStreamer.kt` | `dash/video/FrameStreamer.kt`, `dash/video/H264FrameStreamer.kt` | `FrameStreamer.kt` defines streamer contracts/metrics; `H264FrameStreamer.kt` owns single-thread encode-to-RTP pacing and encoder crash recovery. |
| `dash/camera/*` (all 5 files; `CameraSettings` deleted) | `dash/render/CameraController.kt` | Pure-Kotlin predictive dead-reckoning camera, zoom/pan state, smoothing, and 8 s pan-idle recenter controller. |
| `dash/map/Mercator.kt` | `dash/render/Mercator.kt` | Pure-Kotlin Web Mercator lat/lng-to-world-pixel projection and heading math. |
| `dash/map/MotionProfile.kt` + `DashViewModel` motion logic | `dash/render/MotionProfileEvaluator.kt` | Pure-Kotlin rider speed/cornering hysteresis classifier resolving target FPS and bitrate for thermal/quality presets. |
| `dash/map/TileProvider.kt` (cache half) | `dash/render/TileCache.kt` | Manages 2-tier in-memory `LruCache` and disk PNG tile caching. |
| `dash/map/TileProvider.kt` (fetch/prefetch half) | `dash/render/TileProvider.kt` | Fetches missing raster tiles over an internet-capable network and prefetches route corridors without blocking threads. |
| `dash/map/MapRenderer.kt` + `DashViewModel.drawDashOverlays` | `dash/render/MapRenderer.kt` | Draws the tilted offscreen dash map bitmap, route polyline, HUD pills, and call-notification banner. |
| `dash/mode/NavigationModeController.kt`, `ArrowModeController.kt` | `dash/render/NavigationModeController.kt` | Defines `NavigationModeContext`/`RenderingContext` contracts and the arrow-only navigation mode controller. |
| `dash/mode/MapModeController.kt` | `dash/render/MapModeController.kt` | Coordinates offscreen frame rendering cadence and bitrate updates for Map projection mode. |

#### `nav/`, `media/`, & `rides/` (Domain features)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `dash/map/LocationProvider.kt` | `nav/location/LocationProvider.kt` | Defines the `LocationProvider` interface for raw GPS fixes and signal status updates. |
| `dash/map/DefaultLocationProvider.kt` | `nav/location/AndroidLocationProvider.kt` | Streams raw `LocationManager` GPS fixes into `NavigationLocation` models. |
| `dash/map/FusedLocationProvider.kt` | `nav/location/FusedLocationProvider.kt` | Streams Google Play Services `FusedLocationProviderClient` fixes into `NavigationLocation` models. |
| `dash/map/LocationTracker.kt` | `nav/location/LocationTracker.kt` | Selects active location provider, tracks accuracy/drop telemetry, and emits a hot `StateFlow` of fixes. |
| `dash/nav/CompiledRoute.kt`, `NavigationState.kt`, `NavigationEvent.kt`, `NavigationResult.kt` | `nav/engine/NavigationModels.kt` | Pure-Kotlin immutable snapshots, compiled route representation, and one-shot navigation events. |
| `dash/nav/NavigationEngine.kt` | `nav/engine/NavigationEngine.kt` | Pure-Kotlin route segment snapping, smoothed ETA calculation, off-route detection, and maneuver announcements. |
| `dash/nav/Route.kt` (minus `dashCode`) | `nav/routing/Route.kt` | Pure-Kotlin route, maneuver enum, destination, and Google/OSRM maneuver-type parser. |
| `dash/nav/PolylineCodec.kt` | `nav/routing/PolylineCodec.kt` | Pure-Kotlin Google encoded polyline5 encoder and decoder. |
| `dash/nav/RouteJsonCodec.kt` | `nav/routing/RouteJsonCodec.kt` | Pure-Kotlin JSON serializer/validator for persisting offline `Route` objects. |
| `util/LocationParser.kt` | `nav/routing/LocationParser.kt` | Pure-Kotlin coordinate/bounds extractor for `geo:` and Google Maps URLs. |
| `data/SharedLocation.kt` | `nav/routing/SharedLocationParser.kt` | Extracts destination pins and share labels from incoming Android `ACTION_SEND`/`ACTION_VIEW` intents. |
| `dash/nav/Router.kt` (orchestration/models) | `nav/routing/RouteRouter.kt` | Defines `RouteError`/`RouteOutcome`/`RouteProvider` and dispatches requests to the active provider. |
| `dash/nav/Router.kt` (Directions) | `nav/routing/GoogleDirectionsRouter.kt` | Queries Google Directions API with two-wheeler fallback and parses routes/HTML steps. |
| `dash/nav/Router.kt` (Routes v2) | `nav/routing/GoogleRoutesRouter.kt` | Queries Google Routes v2 `computeRoutes` API and parses traffic-aware durations/steps. |
| `dash/nav/VoiceManager.kt` | `nav/voice/VoiceManager.kt` | Speaks turn instructions or plays audio chimes via Android `TextToSpeech`/`ToneGenerator`. |
| `NavBeamDb` (`saved_location`) + `RouteViewModel` recents | `nav/data/SavedPlaceStore.kt` | Persists bookmarked destinations (`SavedLocation`) in SQLite and recent searches in `SharedPreferences`. |
| `NavBeamDb` (`saved_route`) | `nav/data/SavedRouteStore.kt` | Persists offline outbound and return `SavedRoute` snapshots in SQLite. |
| `RouteViewModel` Places/Geocoder logic | `nav/data/PlacesSearchService.kt` | Wraps Google Places autocomplete/details and Android `Geocoder` reverse-geocoding lookups. |
| `data/SyncRepository.kt` (places & routes) | `nav/data/NavigationRepository.kt` | Owns saved places, offline saved routes, and recent searches on `AppDispatchers` (zero `rides/*` imports). |
| `media/MediaInfoProvider.kt`, `MediaModels.kt` (`NowPlaying`) | `media/MediaInfoProvider.kt` | Observes active `MediaSession` controllers and exposes sanitized `NowPlaying` metadata. |
| `media/CallController.kt`, `CallInfoProvider.kt`, `MediaModels.kt` (`CallInfo`) | `media/CallController.kt` | Observes call notifications and dispatches `TelecomManager`/notification-action call reject or answer. |
| `media/NavBeamNotificationListener.kt` | `media/NavBeamNotificationListener.kt` | Hosts Android `NotificationListenerService` feeding media-session and incoming-call streams. |
| `data/GarageModels.kt` | `rides/Ride.kt` | Defines the `Ride` telemetry record and performance summary fields. |
| `NavBeamDb` (`ride`) | `rides/RideStore.kt` | Persists and queries recorded `Ride` entities in SQLite. |
| `data/SyncRepository.kt` (rides & geocoding) | `rides/RideRepository.kt` | Persists completed rides in `RideStore`, resolves start-location names via `Geocoder` on `applicationScope` + `AppDispatchers`, and emits `revision` updates. |
| `data/RideRecorder.kt` + `DashViewModel` battery sampler | `rides/RideRecorder.kt` | Accumulates live GPS track, speed, battery %/temp, encoder latency, and thermal metrics into saved `Ride`s. |

#### `viewmodel/` & `dash/coordinator/` (Slimmed ViewModels & single-task coordinators)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `DashViewModel` connection/retry/FGS/alert timers | `dash/coordinator/DashConnectionCoordinator.kt` | Coordinates Wi-Fi discovery, `DashSession` auth retries, reconnect timers, rider disconnect alerts, and `DashKeepAliveService`. |
| `DashViewModel` GPS/nav/reroute loop | `dash/coordinator/DashNavigationCoordinator.kt` | Feeds `LocationTracker` updates to `NavigationEngine`, triggers `VoiceManager` cues, and debounces off-route reroutes. |
| `DashViewModel` `RenderingContext`/bitmap/streamer/thermal | `dash/coordinator/DashFramePipeline.kt` | Owns offscreen bitmap reuse, `RenderState` dirty hashing, `CameraController` updates, `MapRenderer` draws, and `H264FrameStreamer` submission. |
| `DashViewModel` media/call/joystick handler | `dash/coordinator/DashHardwareInputBridge.kt` | Routes dash handlebar button events to zoom/media/call actions and forwards `NowPlaying`/`CallInfo` to `DashSession`. |
| *(New)* | `viewmodel/NavBeamViewModelFactory.kt` | `ViewModelProvider.Factory` resolving `AppContainer` via `APPLICATION_KEY` so `MainActivity` and `AppNavigation` instantiate plain constructor-injected `ViewModel`s without Hilt. |
| `viewmodel/DashViewModel.kt` (remainder) | `viewmodel/DashViewModel.kt` | Exposes `DashUiState` and preview bitmap `StateFlow`s while delegating actions to the 4 dash coordinators. |
| `viewmodel/RouteViewModel.kt` (slimmed) | `viewmodel/RouteViewModel.kt` | Manages multi-stop route preview state, places search, saved places, and offline route storage via `NavigationRepository`, emitting corridor prefetch requests cleanly (no `DashViewModel` ref). |
| `viewmodel/RidesViewModel.kt` | `viewmodel/RidesViewModel.kt` | Exposes recorded ride history `StateFlow` and deletion commands via `RideRepository` on `AppDispatchers`. |
| `viewmodel/AppViewModel.kt` | `viewmodel/AppViewModel.kt` | Owns startup/onboarding routing state (`isOnboarded`, `isProfileSkipped`, `hasActiveProfile`), active profile summary, theme mode, incoming profile-import state, unseen crash prompt state, and in-app update state. |
| *(Extracted from `ProfileSetupScreen` & `LoadProfileModal`)* | `viewmodel/ProfileSetupViewModel.kt` | Exposes `activeProfile` & `availableProfiles` and coordinates profile file/URL/paste parsing, verification, activation/onboarding flags, deletion, dash disconnect callback, and `.json`/`.navbeam` sharing. |
| *(Extracted from `MenuScreen` & `HomeScreen`)* | `viewmodel/MenuViewModel.kt` | Exposes rider settings, masked/editable API keys, custom FPS/bitrate presets, active profile, `diagSummary`, and `appVersion`, running `SettingsStore`/`DiagLogStore`/`DiagExporter` actions on `AppDispatchers`. |

#### `ui/` (Stateless Compose UI & application entry)
| Old Path(s) | New Path | One-Sentence Responsibility |
| --- | --- | --- |
| `NavBeamApplication.kt`, `MainActivity.kt` | `NavBeamApplication.kt`, `MainActivity.kt` | Initializes crash guard/profile repo/theme and forwards incoming View/Share intents to `AppViewModel`. |
| `ui/theme/*`, `ui/NavBeamIcons.kt` | `ui/theme/*`, `ui/NavBeamIcons.kt` | Material 3 / custom NavBeam design tokens, typography, and vector icons (unchanged). |
| `ui/components/BarChart.kt`, `CircularDash.kt` | *Deleted (dead code)* | Removes 361 lines of unreferenced UI code. |
| `ui/components/NavBeamComponents.kt` | `ui/components/NavBeamSurfaces.kt`, `NavBeamButtons.kt`, `NavBeamControls.kt`, `NavBeamMetrics.kt`, `NavBeamScreenHeader.kt`, `ColorPickerDialog.kt` | Splits the 1,114-line design-system file into 6 cohesive component groups and drops dead `getCurrencySymbol`/`NumField`. |
| `ui/components/Joystick.kt`, `UpdatePrompt.kt` | `ui/components/Joystick.kt`, `ui/components/UpdatePrompt.kt` | Interactive touch joystick widget and stateless update-offer dialog driven by `AppViewModel`. |
| `ui/components/NavBeamMap.kt` | `ui/components/NavBeamMap.kt` | Pure stateless Google Map Compose wrapper receiving camera/rider state from caller. |
| `ui/components/LoadProfileModal.kt` + setup dialogs | `ui/components/ProfileImportDialogs.kt` | Reusable modal sheet, paste-JSON, URL-import, and Verify Profile dialogs driven by `ProfileSetupViewModel`. |
| *(Extracted from `DashScreen` & `RouteScreen`)* | `ui/components/QuickRideSettingsSheet.kt` | Shared Quick Ride Settings modal bottom sheet (nav mode, heading-up, quality, route color/width, keep-awake). |
| *(Extracted from `HomeScreen` & `MenuScreen`)* | `ui/components/MapProviderKeyDialog.kt` | Shared Map & Routing mode selector and encrypted API-key editor dialog. |
| `ui/navigation/AppNavigation.kt` | `ui/navigation/AppNavigation.kt`, `ui/components/CrashReportDialog.kt` | Declarative `NavHost` + bottom nav bar; stateless crash-report prompt extracted to `CrashReportDialog.kt`. |
| `ui/screens/LoginScreen.kt`, `RidesScreen.kt` | `ui/screens/LoginScreen.kt`, `ui/screens/RidesScreen.kt` | Onboarding ignition screen and ride telemetry history screen (kept intact). |
| `ui/screens/HomeScreen.kt` | `ui/screens/HomeScreen.kt`, `ui/screens/HomeNoProfileView.kt` | Connected home dashboard and dedicated missing-profile onboarding callout. |
| `ui/screens/DashScreen.kt` | `ui/screens/DashScreen.kt` | Live cockpit bezel, telemetry HUD, and joystick panel using shared `QuickRideSettingsSheet`. |
| `ui/screens/RouteScreen.kt` | `ui/screens/RouteScreen.kt`, `ui/screens/RouteSearchOverlay.kt`, `ui/screens/RouteSheetContent.kt` | Route preview screen split cleanly into map scaffold, draggable multi-stop search overlay, and bottom-sheet content. |
| `ui/screens/ProfileSetupScreen.kt` | `ui/screens/ProfileSetupScreen.kt`, `ui/screens/ProfileCards.kt` | Hardware profile manager screen paired with extracted hero/spec card composables and `ProfileImportDialogs`. |
| `ui/screens/MenuScreen.kt` | `ui/screens/MenuScreen.kt`, `ui/screens/MenuSettingsDialogs.kt` | Settings list screen paired with extracted quality/nav-mode/custom-FPS/bike-name dialogs. |

### Test Mirror (`app/src/test/java/io/github/saltmango/navbeam/`)
- **Delete:** `ExampleUnitTest.kt` (dead placeholder).
- **Fix & Align:**
  - `dash/DashProtocolAndVideoTest.kt` -> split into `dash/protocol/DashPacketAndCommandsTest.kt`, `dash/protocol/DashAuthTest.kt`, `dash/protocol/ManeuverDashMapperTest.kt`, and `dash/video/NalAndRtpTest.kt`.
  - `dash/video/FrameStreamerTest.kt` -> replace `Thread.sleep(10)` with `kotlinx-coroutines-test` `runTest` / `CountDownLatch` and rename to `dash/video/H264FrameStreamerTest.kt`.
  - `dash/camera/CameraControllerTest.kt` -> `dash/render/CameraControllerTest.kt`.
  - `dash/mode/ArrowModeRegressionTest.kt` -> `dash/render/NavigationModeControllerTest.kt` + `dash/link/DashNavFormatterTest.kt`.
  - `dash/nav/*` -> `nav/engine/NavigationEngineTest.kt`, `nav/routing/RouteJsonCodecAndLocationParserTest.kt`, `nav/routing/RouterTest.kt`.
  - `dash/profile/*` -> keep under `dash/profile/` + add `dash/profile/UrlSafetyPolicyTest.kt`.
  - `data/DiagReporterTest.kt` -> split into `core/LogRedactorTest.kt` and `diagnostics/DiagExporterTest.kt`.
  - `data/MapProviderAndSettingsTest.kt` -> `core/SettingsStoreTest.kt`.
  - `data/UpdateCheckerTest.kt` -> `updates/GitHubReleaseClientTest.kt` & `updates/ApkInstallerTest.kt`.
  - `util/SecretStoreTest.kt` -> `core/SecretStoreTest.kt`.
- **Priority Missing Tests to Add:** `dash/link/DashSessionTest.kt`, `dash/render/MotionProfileEvaluatorTest.kt`, `dash/render/MercatorTest.kt`, `nav/routing/PolylineCodecTest.kt`, `dash/coordinator/DashNavigationCoordinatorTest.kt`, `viewmodel/RouteViewModelTest.kt`.

---

## 3. Dependency Rules (Allowed DAG)

Enforce a **strictly acyclic, downward-only** dependency graph across packages inside `:app`:

```mermaid
flowchart TD
    UI["ui/* (Stateless Compose)"] --> VM["viewmodel/* (StateFlow ViewModels)"]
    VM --> COORD["dash/coordinator/*"]
    VM --> NAV["nav/*"]
    VM --> RIDES["rides/*"]
    VM --> DIAG["diagnostics/* & updates/*"]
    VM --> PROFILE["dash/profile/*"]

    COORD --> LINK["dash/link/*"]
    COORD --> RENDER["dash/render/*"]
    COORD --> VIDEO["dash/video/*"]
    COORD --> NAV
    COORD --> MEDIA["media/*"]
    COORD --> RIDES

    LINK --> PROTO["dash/protocol/*"]
    LINK --> PROFILE
    RENDER --> VIDEO
    RENDER --> NAV
    RENDER --> PROTO

    PROTO --> PROFILE
    NAV --> CORE["core/* (Zero Feature Imports)"]
    PROFILE --> CORE
    RIDES --> CORE
    MEDIA --> CORE
    DIAG --> CORE
    LINK --> CORE
```

**Hard Boundary Rules (Forbidden Imports):**
1. **`core/*` & pure-Kotlin subpackages** (`dash/protocol/*`, `dash/profile/DashProfile`, `DashProfileValidator`, `DashProfileJsonCodec`, `UrlSafetyPolicy`, `dash/video/NalProcessor`, `dash/video/RtpPacketizer`, `dash/render/CameraController`, `Mercator`, `MotionProfileEvaluator`, `nav/engine/*`, `nav/routing/Route`, `PolylineCodec`, `RouteJsonCodec`, `LocationParser`): **ZERO `android.*` imports**, zero `DashProfileRepository` global lookups, zero `diagnostics/*` imports (use `core/AppLog` + `core/LogRedactor`).
2. **UI -> Data/Hardware/Profile-Repo Ban:** `ui/*` may **never** import `dash/profile/DashProfileRepository` (formerly `DashProfileManager`), `ProfileFileImporter`, `ProfileUrlImporter`, `dash/link/*`, `core/SettingsStore` (`AuthPrefs`), `core/MapsKeyManager`, `core/DeviceReadiness`, `core/NavBeamDb`, `nav/data/*`, `rides/*`, `diagnostics/*`, `updates/*`, `LocationManager`, `FusedLocationProviderClient`, or `WifiManager`. UI receives immutable `StateFlow` snapshots (including `activeProfile`, `startupState`, `settings`, `diagSummary`, `pendingCrashReport`, and `updateState`) from `viewmodel/*` and invokes callbacks.
3. **No Feature Cross-Talk (`NAV` vs `RIDES` / `RENDER`):** `nav/*` must **never** import `rides/*` or `dash/render/*`. `RouteViewModel` depends on `NavigationRepository` only; `RidesViewModel` and `DashConnectionCoordinator`/`RideRecorder` depend on `RideRepository` only.
4. **No Upward Protocol/Link -> Coordinator/VM Imports:** `dash/link/*` and `dash/protocol/*` must **never** import `dash/coordinator/*` or `viewmodel/*` (receive profile, debug options, and diagnostics sink via constructor/method parameters).
5. **Dispatcher Injection:** Every class launching coroutines or doing blocking I/O must accept `AppDispatchers` (and `applicationScope` where work outlives a screen/VM) rather than referencing `Dispatchers.IO`/`Default`/`Main` or spawning raw `Thread`s / `Thread.sleep`.

### ViewModel Construction & Dependency Injection Pattern
- **Manual `AppContainer` (zero Hilt):** `NavBeamApplication.onCreate()` constructs a single `core/AppContainer` holding shared singletons (`appDispatchers`, `applicationScope`, `timeSource`, `settingsStore`, `mapsKeyManager`, `db`, `savedPlaceStore`, `savedRouteStore`, `rideStore`, `navigationRepository`, `rideRepository`, `dashProfileRepository`, `dashWifiConfig`, `diagLogStore`, `diagExporter`, `releaseClient`, `apkInstaller`, `placesSearchService`, `routeRouter`, `locationTracker`, `voiceManager`, `tileCache`, `tileProvider`, `rideRecorder`, and the 4 `dash/coordinator/*` components).
- **Constructor-injected `ViewModel`s + `NavBeamViewModelFactory`:** All 6 ViewModels extend `androidx.lifecycle.ViewModel` (not `AndroidViewModel`), taking explicit interfaces/repositories/coordinators + `AppDispatchers` in their constructors so JVM unit tests instantiate them directly with fakes and `TestDispatcher`. `MainActivity` (`by viewModels { NavBeamViewModelFactory }`) and `AppNavigation` (`viewModel(factory = NavBeamViewModelFactory)`) construct ViewModels via `NavBeamViewModelFactory` (reading `APPLICATION_KEY` from `CreationExtras`), and child screen Composables drop `= viewModel()` default arguments.
- **Decoupling `RouteViewModel` from `DashViewModel`:** `RouteViewModel.saveActiveRouteOffline` / `loadSavedRoute` never accept a `DashViewModel` parameter; instead, `RouteViewModel` emits corridor prefetch requests / loaded route events (or returns the resolved route/geometry to `AppNavigation` callbacks), and `AppNavigation` forwards destination selection and `prefetchRoute(...)` calls to `DashViewModel`.

---

## 4. Phased Migration Plan

Each batch is self-contained and ends with `./gradlew :app:assembleDebug testDebugUnitTest` (plus `lintDebug` when touching `AndroidManifest.xml`, permissions, or resources).

1. **Batch 1 — Root Cleanup, Cross-File Links, & Dead Code Removal**
   - Delete `BarChart.kt`, `CircularDash.kt`, `CameraSettings.kt`, `ExampleUnitTest.kt`, dead `getCurrencySymbol`/`NumField` in `NavBeamComponents.kt`, and dead `updateThermal()` in `DashViewModel.kt`.
   - Move `ARCHITECTURE.md` -> `docs/ARCHITECTURE.md`, `TODO.md` -> `docs/TODO.md`, `capture-logs.sh` -> `scripts/capture-logs.sh` (write output to gitignored `captures/dash.log` with `mkdir -p`), `assets/navbeam_integrated_arrow.svg` -> `docs/assets/`, remove root `dash.log`. Keep `DashProfile.json` at repo root.
   - Update cross-file links across `AGENTS.md` (replace missing `@docs/HLD-LLD.md` and `@docs/design/` with `@docs/ARCHITECTURE.md`, `@docs/TESTING.md`, `@docs/REFACTORING_AUDIT.md`, `@docs/TODO.md`), `README.md`, and `CONTRIBUTING.md` (reference `docs/` and `scripts/capture-logs.sh`).
   - Fix `FrameStreamerTest.kt` `Thread.sleep(10)` -> `runTest` / latch.
2. **Batch 2 — `core/` Extraction & `util/` Elimination**
   - Move `AppDispatchers`, `TimeSource`, `GeoPoint`+`NavigationLocation` (`CoreModels`), `AppLog` (including pure non-fatal/diag sink port), `LogRedactor`, `SecretStore`, `SettingsStore` (folding `AuthPrefs`), `MapProviderMode`, `MapsKeyManager`, `DeviceIdentity`, and `DeviceReadiness`.
   - Remove `android.util.Log` from `NavigationEngine`, `RouteJsonCodec`, `NalProcessor`, and `DefaultFrameStreamer` via `AppLog`; replace `Router.kt -> DiagReporter.redact` with `core/LogRedactor` and `DashAuth` / `DefaultFrameStreamer` `RideDiagnostics` calls with `AppLog`.
   - Delete `util/` package; update test imports.
3. **Batch 3 — Split `NavBeamDb`, Introduce `AppContainer`, & Consolidate `diagnostics/`, `updates/`, `rides/`, `media/`**
   - Extract `SavedPlaceStore`, `SavedRouteStore`, and `RideStore` (`Ride` renamed from `GarageModels.kt`) out of `NavBeamDb.kt`.
   - Create `rides/RideRepository.kt` (taking `RideStore`, `Geocoder` lookup, `applicationScope`, `AppDispatchers`) to own ride persistence independently of places/routes.
   - Consolidate `diagnostics/` (`CrashGuard`, `ExitInfoCollector`, `DiagLogStore` absorbing `Telemetry`+`BuildId`, `DiagExporter`) and split `UpdateChecker.kt` -> `updates/GitHubReleaseClient.kt` + `ApkInstaller.kt`.
   - Fold `MediaModels.kt` and `CallInfoProvider.kt` into `MediaInfoProvider.kt` & `CallController.kt`; create initial `core/AppContainer.kt` wired in `NavBeamApplication`.
4. **Batch 4 — Pure-Kotlin `dash/profile/`, `dash/protocol/`, `dash/render/`, & `dash/video/` Cleanup**
   - Rename `DashProfileManager.kt` -> `dash/profile/DashProfileRepository.kt`; split `ProfileUrlImporter.kt` into `UrlSafetyPolicy.kt`, `PinnedHttpsClient.kt`, and `ProfileUrlImporter.kt`.
   - Extract `ManeuverDashMapper.kt` from `Route.kt`; pass `DashProfile` / `ProtocolConfig` / `CommandProtocolConfig` explicitly into `DashPacket`, `DashCommands`, and `DashAuth` (removing `DashProfileManager` global reads from `dash/protocol/`).
   - Fold `dash/camera/*` into `dash/render/CameraController.kt`, fold `ArrowModeController.kt` into `NavigationModeController.kt`, extract `MotionProfileEvaluator.kt`, rename `DefaultFrameStreamer` -> `H264FrameStreamer`, and split `TileProvider.kt` into `TileCache.kt` + async `TileProvider.kt` (removing `Thread.sleep`).
5. **Batch 5 — `nav/` Consolidation, `SyncRepository` Split Completion, & `Router.kt` Split**
   - Move `dash/map/*Location*` to `nav/location/*`; fold `NavigationState`/`Event`/`Result`/`CompiledRoute` into `nav/engine/NavigationModels.kt`.
   - Split `Router.kt` into `RouteRouter.kt`, `GoogleDirectionsRouter.kt`, and `GoogleRoutesRouter.kt`; move `LocationParser` & `SharedLocationParser` into `nav/routing/`.
   - Extract `PlacesSearchService.kt` and recents storage out of `RouteViewModel`; replace remaining `SyncRepository.kt` methods with `nav/data/NavigationRepository.kt` (places + saved routes + recents only) and delete `SyncRepository.kt`.
   - Introduce `viewmodel/NavBeamViewModelFactory.kt`; migrate `RouteViewModel` & `RidesViewModel` to constructor-injected `ViewModel`s backed by `AppContainer`, removing `dashViewModel` parameters from `RouteViewModel` (`prefetchRequests` + return values wired in `AppNavigation`).
6. **Batch 6 — `dash/link/` Package Move, Manifest Update, `DashSession` Split, & `DashViewModel` Coordinators**
   - Move all link-layer classes into `dash/link/`: `DashConfig.kt` -> `dash/link/DashWifiConfig.kt`, `DashWifiManager.kt` -> `dash/link/DashWifiManager.kt`, `DashSocket.kt` -> `dash/link/DashSocket.kt`, `DashKeepAliveService.kt` -> `dash/link/DashKeepAliveService.kt`, and `DashSession.kt` -> `dash/link/DashSession.kt` + `dash/link/DashNavFormatter.kt`.
   - Update `app/src/main/AndroidManifest.xml` (`android:name=".dash.DashKeepAliveService"` -> `android:name=".dash.link.DashKeepAliveService"`).
   - Remove `DashViewModel.DEBUG_*` imports from `DashSession.kt`, replace direct `RideDiagnostics` calls with `AppLog`/injected sink, and inject `AppDispatchers` + active `DashProfile` snapshot into `DashSession` & `DashSocket`.
   - Extract `DashConnectionCoordinator`, `DashNavigationCoordinator`, `DashFramePipeline` (absorbing `drawDashOverlays` into `MapRenderer`), and `DashHardwareInputBridge` out of `DashViewModel`; wire `DashViewModel` through `NavBeamViewModelFactory`.
   - Add unit tests for `DashNavFormatter`, `DashSession`, `MotionProfileEvaluator`, and `DashNavigationCoordinator`.
   - Verify with `./gradlew :app:assembleDebug testDebugUnitTest lintDebug` (mandatory `lintDebug` because `AndroidManifest.xml` changed).
7. **Batch 7 — Stateless UI Split, `DashProfileRepository`/`SettingsStore` UI Ban, & Missing ViewModels**
   - Introduce `ProfileSetupViewModel` and `MenuViewModel`; move startup/onboarding flags, `activeProfile` exposure, `DiagLogStore`/`DiagExporter`/crash prompt, and `GitHubReleaseClient`/`ApkInstaller` update checks into `AppViewModel` / `ProfileSetupViewModel` / `MenuViewModel`.
   - Remove all `DashProfileRepository`, `SettingsStore`/`AuthPrefs`, `Diag*`, `Update*`, `LocationManager`, and `= viewModel()` calls from `ui/*` (`AppNavigation`, `HomeScreen`, `DashScreen`, `RouteScreen`, `ProfileSetupScreen`, `MenuScreen`, `RidesScreen`, `UpdatePrompt`, `LoadProfileModal`, `NavBeamMap`); update `MainActivity` to use `NavBeamViewModelFactory`.
   - Split `NavBeamComponents.kt` into 6 focused UI files; extract shared `QuickRideSettingsSheet`, `MapProviderKeyDialog`, `ProfileImportDialogs`, and `CrashReportDialog`.
   - Split `RouteScreen.kt`, `ProfileSetupScreen.kt`, `HomeScreen.kt`, and `MenuScreen.kt` into slim screen scaffolds + sub-view files. Run `./gradlew :app:assembleDebug testDebugUnitTest lintDebug` to verify the completed architecture.
