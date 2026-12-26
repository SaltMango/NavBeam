# Changelog

Notable changes to NavBeam since `v1.2.0` (release APKs built by `.github/workflows/release.yml` also include generated GitHub release notes from commit history).

## [1.2.1] - 2026-12-26

### Added
- **Dash Preview:** Added `DashHudPreviewOverlay` and overlay toggles (`DashOverlayTogglesRow`) on `DashScreen` for GPS speed, fuel range, and incoming call preview, plumbing `gpsSpeedMps` through `DashNavigationCoordinator` and `DashViewModel` (with unit tests).

### Fixed
- **Android Auto:** Lowered default display density from `180` to `160 DPI` and added `160` to the selectable density options (`160`, `180`, `200`, `220`) in `AaFitDefaults`. At `180 DPI` on `800×480` (with the `90 px` right rail), Google Maps received `631×427 dp` and entered Limited mode—hiding map interaction buttons and treating taps on search/map as `requestIncreaseContentArea` failures with no IME/keyboard launched. At `160 DPI`, Android Auto uses the bottom rail (`800×400 dp`), keeping Google Maps in full `NotLimited` mode so search, map buttons, and keyboard input work.
- **Android Auto:** Disabled static stop signals (`CAR_SPEED`, `GEAR`, `RPM`) and `PARKING_BRAKE` sensor announcements by default (`1704fb4`).
- **In-app Navigation (OSM):** Rotated the navigation camera on bearing-only updates (`734457f`).

### Notes for Next Build / Upgrade
- Existing installs that already have `180` persisted in preferences stay on `180` until **`160`** is selected in **Display Density (DPI)**.
- At `160 DPI`, Android Auto moves the rail to the bottom (`y = 400..480`) and Google Maps' button column sits on the left (`x = 0..84`). Re-check **Android Auto screen → Mask** on the physical RE dash dome (for map-only framing, try ~`75%` crop with `cropX = 90`, `cropY = 0`).
