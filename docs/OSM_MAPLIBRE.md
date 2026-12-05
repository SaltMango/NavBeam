# Offline MapLibre rendering

NavBeam uses the MapLibre Android 11.8.0 Java SDK for the phone preview. The
same Android native library is built from the pinned tag with NavBeam’s JNI
adapter. The Maven AAR hides the native core symbols, and its Android
snapshotter destroys its native peer through finalization. The adapter owns
the MapLibre map and headless EGL frontend explicitly.

The build uses Android NDK 27.1.12297006 and SDK CMake 4.1.2. CMake fetches the
pinned upstream source and its submodules on a fresh build. Builders can
provide a checkout at the same revision with `NAVBEAM_MAPLIBRE_SOURCE`.
The APK ships the arm64 build of this library.

## Dash lifecycle

The first OSM stream frame opens the map on a dedicated Android Looper thread.
The map draws into a headless framebuffer with a pixel ratio of 1 at the
dash’s configured dimensions. It retains one pending camera request while
tiles load. A completed bitmap and its marker projection become visible
together. The renderer revision invalidates the next frame at the existing
adaptive cadence, including Custom streaming settings and thermal limits.
HUD redraws reuse the last map bitmap. Stream stop, provider release, and
registry release destroy the map, framebuffer, and buffers on their owner
thread and wait for that thread to exit.

Day and Night use bundled styles and Noto Sans Bold PBF glyphs. Auto follows
Android’s system night mode. The Android MapLibre HTTP module rejects network
requests. Explicit offline zone downloads use the existing zone downloader.

## Offline zone bundles

Use PMTiles v3 with gzip or uncompressed MVT tiles in the OpenMapTiles schema.
The style uses the `water`, `transportation`, `transportation_name`, and
`place` layers. Bundle each `<zone-id>.pmtiles` alongside the existing
`<zone-id>.poi` and `segments/*.rd5` files. The existing GitHub release
manifest must list the matching ZIP names, byte lengths, and SHA-256 checksums.
PMTiles metadata must omit the TileJSON `tiles` field so MapLibre uses the
archive itself. A standalone PMTiles import can update an existing zone while
preserving its installed POI and BRouter data.

The published `india-2026-12` release describes Mapsforge bundles. In-app
downloads need a PMTiles release at the configured endpoint. Until that
release is available, a compatible archive or ZIP can be imported locally.

Validate the app on an arm64 phone and bike dash with screen-off streaming,
no network access, repeated provider switches, Custom rates, 100–200 kbps
readability, thermal throttling, and the round TFT bezel.
