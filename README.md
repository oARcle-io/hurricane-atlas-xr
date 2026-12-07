# Hurricane Atlas XR

A spatial atlas of the Atlantic hurricanes that crossed the Lesser Antilles, built for PICO OS 6 with the PICO Spatial SDK (Android / Kotlin).

A map of the Caribbean basin lies flat in front of you. Each hurricane is drawn as a 3D track, coloured by Saffir-Simpson category. The track's height above the map is proportional to the sustained wind at each 6-hourly fix, so you can see where a storm intensified or weakened. A SpatialUI panel lets you:

- filter by **decade** (1980s–2020s) and by **maximum category** (1+ … 5);
- pick an **island**: Guadeloupe (default, 16.25° N 61.58° W), Martinique, Dominica, Antigua, Saint-Martin, Barbados or Saint Lucia. The island is marked on the map with a 100 km ring, and the panel lists every hurricane in the current filter whose track passed within 100 km;
- **select a hurricane** by tapping its track in 3D or a row of the list. The other tracks fade, a translucent "curtain" drops from the track to the sea, and a card shows the name, year, maximum category, maximum wind (kt and km/h), minimum pressure (hPa), dates (UTC), closest approach to the island and NHC identifier.

**Download:** the installable APK is in this repository: [`apk/hurricane-atlas-xr-debug.apk`](https://github.com/oARcle-io/hurricane-atlas-xr/raw/main/apk/hurricane-atlas-xr-debug.apk) (debug-signed, SHA-256 in `apk/SHA256SUMS.txt`). Install with `adb install apk/hurricane-atlas-xr-debug.apk`.
**Demo video (< 3 min, real PICO Emulator capture):** see the Devpost submission page.

Submitted to the PICO Space Program "Build with AI" competition: Best Android Track, and Best Use of Agentic Workflow.

The data covers 82 hurricanes from 1980 to 2025. The selection rule is: at least category 1 at some point, and a track that enters the box 10–20° N / 66–58° W.

| Map | Filters (2010s, cat. 4+, Martinique) | Storm card (Hugo, 1989) |
|---|---|---|
| ![map](docs/screenshots/01-carte.png) | ![filters](docs/screenshots/02-filtres.png) | ![card](docs/screenshots/03-fiche-hugo.png) |

Direct 3D selection: tapping a track in the volume opens its card (here Allen, 1980).

![3D tap](docs/screenshots/04-clic-3d.png)

Screenshots were captured in the official PICO Emulator 6.3.0.

## Build

Requirements: JDK 17+ (tested with JDK 21), Android SDK Platform 35 and Build-Tools 35, and `local.properties` pointing to the SDK (`sdk.dir=...`). Spatial SDK artifacts (BOM 6.3.4) are resolved by Gradle.

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # geo / filter unit tests
```

## Install and run in the PICO Emulator

With [`@picoxr/pico-cli`](https://www.npmjs.com/package/@picoxr/pico-cli) 1.0.0:

```bash
pico-cli emulator install
pico-cli emulator create --avd SpaceProgram_Smoke
pico-cli emulator start --avd SpaceProgram_Smoke
pico-cli app install app/build/outputs/apk/debug/app-debug.apk -r
pico-cli app launch io.oarcle.hurricaneatlas
```

`tools/emulator_test.sh` drives the UI through `pico-cli interact`. It selects several storms, changes filters and island, then checks the process is still alive after 60 s with no fatal exception in logcat.

## Regenerating the data

```bash
mkdir -p data-raw && cd data-raw
curl -O https://www.nhc.noaa.gov/data/hurdat/hurdat2-1851-2025-092326.txt
curl -o ne_110m_coastline.geojson https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_110m_coastline.geojson
cd .. && python3 tools/build_storms.py data-raw/hurdat2-1851-2025-092326.txt data-raw/ne_110m_coastline.geojson app/src/main/assets
```

The app needs no network access at runtime: `storms.json` and `coast.json` are bundled in `app/src/main/assets`.

## Project layout

- `app/src/main/java/io/oarcle/hurricaneatlas/data/Storms.kt`: data model, JSON parsing, Saffir-Simpson thresholds, haversine distance and closest approach, filters.
- `app/src/main/java/io/oarcle/hurricaneatlas/content/AtlasScene.kt`: ECS scene with the sea plane, coastline and graticule ribbons, per-category track meshes, collision shapes for tap selection, the selection curtain and the island ring.
- `app/src/main/java/io/oarcle/hurricaneatlas/content/HomeVolume.kt`: volumetric window, SpatialView, 3D tap handling, and a SpatialUI panel (PicoTheme, ToggleableChip, Button, LazyColumn) mounted as an attachment.
- `tools/build_storms.py`: HURDAT2 and Natural Earth pre-processing.

## Data sources and licences

- **NOAA National Hurricane Center, HURDAT2 Atlantic best-track database** (file `hurdat2-1851-2025-092326.txt`), https://www.nhc.noaa.gov/data/hurdat/. This is a US Government work in the public domain. Reference: Landsea, C. W. and J. L. Franklin, 2013: *Atlantic Hurricane Database Uncertainty and Presentation of a New Database Format.* Mon. Wea. Rev., 141, 3576–3592.
- **Natural Earth, 1:110m coastline**, https://www.naturalearthdata.com/, public domain. The GeoJSON was taken from https://github.com/nvkelso/natural-earth-vector.
- Island centres are approximate decimal-degree coordinates, used only for the distance filter.

The map is illustrative and uses an equirectangular projection. This app is not a forecasting or warning tool.

## AI tools used

This project was built with AI assistance, as encouraged by the PICO Space Program rules.

- **Claude Code (Anthropic), model Claude Opus 5.5,** wrote the code, data pipeline, tests and README. It drove the toolchain setup, building, emulator testing and evidence capture through `pico-cli`.
- The **PICO general agentic plugin** for Claude Code was installed by `pico-cli setup`. The **PICO development knowledge vault (SDK 6.3)** was used to look up Spatial SDK APIs.
- No generative image, audio or music models were used. All visuals are procedural geometry.

## Licence

MIT, see [LICENSE](LICENSE).
