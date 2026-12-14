# PeaksTracker (قله‌یاب)

Android hiking / peak-tracking app: OpenStreetMap (osmdroid), live peak search, GPS track recording, offline map packs, outdoor tools, and LAN walkie/file-share.

| | |
|---|---|
| **Package** | `com.peaks.tracker` |
| **Version** | 2.17.0 (versionCode 61; see `app/build.gradle.kts`) |
| **Stack** | Kotlin · Jetpack Compose · Material 3 · osmdroid 6.1.18 · Retrofit |
| **minSdk / targetSdk** | 26 / 34 |

## Build

```bash
export ANDROID_HOME=/opt/android-sdk   # or your SDK path
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64

./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Unit tests (pure JVM logic):

```bash
./gradlew testDebugUnitTest --tests 'com.peaks.tracker.data.util.*'
```

### Optional secrets (never commit)

```bash
# Map.ir basemap / search (https://corp.map.ir)
export MAPIR_API_KEY='…'
# or local.properties: MAPIR_API_KEY=…

# Production signing
export PEAKS_STORE_FILE=/path/to/peaks-release.jks
export PEAKS_STORE_PASSWORD='…'
export PEAKS_KEY_ALIAS=peaks
export PEAKS_KEY_PASSWORD='…'
```

Without `MAPIR_API_KEY`, Map.ir is disabled and the default basemap is OpenTopoMap.

Without release signing env vars, Gradle falls back to the **debug keystore** and prints a warning.

### Release minify (optional)

On hosts with ≥4 GB heap:

```bash
./gradlew assembleRelease -PpeaksMinify=true
```

## Features

- Map: peaks, search, routes (OSRM), trails (Overpass), styles, offline packs
- Tracking: multi-provider location (GPS / fused / network / passive) with **location foreground service**, GPX export/import — network & fused fallbacks when satellite GPS is disrupted
- **Community trails** (Wikiloc-style): browse / search public trails, login, like, comment, publish local tracks, open on map — backed by `server/` API
- Tools: compass, SOS, flashlight, sun times, LAN walkie (PIN), file share (PIN)
- Tracks stored in **SQLite** (`peaks_tracks.db`) with one-time migration from SharedPreferences
- Ads: Adivery (demo placements only on **debug** builds)

## Community API (this host)

```bash
cd server
./run.sh
# or: systemctl status peaks-community
# health: /health (behind the reverse proxy in production)
```

| | |
|---|---|
| **Public HTTPS** | **`https://peaks.doona.online/`** |
| Admin CLI | `server/scripts/admin.sh reports\|hide\|unhide\|delete` |

Android default base URL:

```bash
# baked-in default
PEAKS_API_BASE_URL=https://peaks.doona.online/
```

Data lives in `server/data/` (copy this folder when migrating hosts). See `server/README.md`.

**Map layer:** nearby community trails load with geometry and draw as blue polylines; tap for card → Show on map. Toggle in drawer: Community layer on/off.

**HTTPS:** the public API is served over HTTPS behind a reverse proxy; the API process itself binds localhost only. Operational details (origin, ports, credentials, token locations) are intentionally not documented in this public README.

## Improvement plans

See `plans/PHASES.md` for phased audit follow-ups (phases 1–3).

Archived readiness notes: `docs/archive/PRODUCTION_READINESS_REPORT.md` (stale; do not treat as current).

## License / data

Uses public OSM / Nominatim / OSRM / Open-Elevation endpoints. Respect their usage policies and set a clear User-Agent (already configured).
