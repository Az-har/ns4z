# Changelog

All notable changes to **NS4Z** (Az-har standalone edition) are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [1.4.2] - 2026-12-15

### Changed
- **PennyWiseAI Blue Owl Main Scheme, Sleek App Icon & Bike Silhouette**:
  - Replaced the legacy launcher icon with a Material 3 adaptive icon (`mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`) featuring a PennyWise Blue Owl gradient backdrop, curved tachometer arc, and sharp white twin-wing delta mark, while updating `drawable/ic_launcher.xml` as a crisp monochrome mark for notifications and Quick Settings tiles.
  - Replaced the boxy `ic_motorcycle.xml` placeholder with a sleek sport-naked streetfighter motorcycle silhouette (`USD` forks, sculpted tank & tail cowl, exposed frame, swingarm, and clean ring wheels).
  - Adopted PennyWiseAI's main **Blue Owl** palette across `values/colors.xml` (`#1565C0` primary, `#D1E4FF` subtle, `#F6F8FC` surface), `values-night/colors.xml` (`#000000` AMOLED background, `#0C0E14` cards, `#90CAF9` primary, `#003258` onPrimary), and `CockpitThemePalette.kt`.
  - Removed the multi-accent **Cockpit Accent Themes** strip and **Custom RGB / Hex** picker from Settings (`tab_settings.xml` & `MainActivity.kt`), keeping Clean Dark (AMOLED) / Light appearance switching locked to the unified Blue Owl theme.

---

## [1.4.1] - 2026-12-15

### Changed
- **PennyWise-Inspired Material 3 Expressive UI Redesign**:
  - Added a floating `64dp` pill **NavDock** (`Ride`, `Fuel`, `Care`, `Garage`) with an interactive contextual `60dp` docked squircle action button (`Search`, `+ Refuel`, `Checklist`, `SOS`) that morphs corner radius (`20dp` -> `12dp`) on press.
  - Replaced the boxy header with an open editorial top bar (`RIDE COCKPIT` / `FUEL & MILEAGE` / `CARE & SERVICE` / `GARAGE & SETUP` + `NS4Z` + inline status pill & warnings).
  - Rebuilt the Cockpit tab with a `52dp` command search pill, a 4-column M3 Expressive organic shortcut row (`Home`, `Work`, `Refuel`, `SOS Pin` using clover, squircle, flower, and gem vectors), a `40sp` tabular Range & ODO Hero card, `6dp` capsule progress indicators, and grouped cards (`22dp` outer / `6dp` interior seam corners) across Cockpit, Fuel, and Care tabs with flat tonal light surfaces and hairline OLED dark borders.

---

## [1.4.0] - 2026-12-15

### Changed
- **Standalone NS4Z Identity & Independent Repository (`Az-har/ns4z`)**:
  - Rebranded user-facing app labels, launcher title (`NS4Z`), Google Maps Share target (`Route on NS4Z TFT`), foreground notification channels, Data Vault QR instructions, SOS SMS rider fallback, diagnostic log headers/filenames (`ns4z-log.txt`), User-Agent, README/CONTRIBUTING/SECURITY/ISSUE_TEMPLATE/CODEOWNERS, and release CI assets (`NS4Z-*.apk`).
  - Retained `applicationId = "com.pulsarnav.app"` so existing installations upgrade seamlessly while preserving all saved bike profiles, fuel logs, and Data Vault records.

---

## [1.3.35] - 2026-12-15

### Improved
- **True `#000000` OLED Black Default & Cockpit Accent Calibration (`CockpitThemePalette.kt`, `values-night/colors.xml`, `MainActivity.kt`)**:
  - Made True `#000000` OLED Black the default Dark Mode canvas and surface across every dark theme (`Wine Red`, `Pure OLED Black`, `Stealth Silver`, `Neon Amber`, `Hyper Mint`, `Liquid Blue`, and `Custom RGB`), paired with ultra-deep `#08090D` OLED cards (`#000000` inside `Pure OLED Black`) and crisp `#232632` hairline borders.
  - Tuned every dark accent hex (`#FF4D6D` Wine Red, `#FBBF24` Amber, `#34D399` Mint, `#38BDF8` Blue, `#CBD5E1` Stealth Silver) for high-contrast WCAG AA legibility on `#000000` OLED pixels, anchored `Custom RGB` subtle/border mixing on `(0, 0, 0)`, and replaced remaining `#1C1B20`/`#2A2832` hardcoded grays in `MainActivity.kt`.
  - Added OLED black & WCAG AA contrast assertions to `CockpitThemePaletteTest`.

---

## [1.3.34] - 2026-12-15

### Fixed
- **GitHub Release CI (`release.yml`)**: Fixed the `Build & Release APK` workflow failure (`Validation Failed: ReleaseAsset already_exists`) when pushing `v*` tags by cleaning any case-colliding `.apk` / `.sha256` assets before uploading and letting `release.yml` publish tag releases cleanly.
- **Navigation Baseline Verification (`19c06fb` / `v1.3.25` vs `HEAD`)**: Audited all BLE (`BajajBleManager`), Foreground Service (`BikeBleForegroundService`), Notification TBT (`GoogleMapsNotificationListener` & parser), and TFT Live Map / Wi-Fi diffs against the verified `v1.3.25` baseline, confirming all protocol bytes and TBT capture match `v1.3.25` with the `v1.3.33` GPS/Location permission and SoftAP precondition fixes active.

---

## [1.3.33] - 2026-12-15

### Fixed & Improved
- **Navigation & GPS Startup Fixes (`TftNavigationMapEngine.kt`, `TftWifiMirrorManager.kt`, `MainActivity.kt`, `GoogleMapsNotificationListener.kt`)**:
  - Fixed a silent GPS lock bug (`LiveMap: GPS tracking started (gps=false, net=false)` -> stopped 22ms later) where `startLocationTracking()` marked `gpsListening = true` even when zero location providers registered, permanently preventing future GPS updates in the session. Added Android 12+ `FUSED_PROVIDER` support alongside `GPS_PROVIDER` and `NETWORK_PROVIDER`.
  - Fixed `TftWifiMirrorManager.startInternal()` starting and immediately cancelling LiveMap GPS before verifying Wi-Fi/SoftAP preconditions, and added `[TFT_WIFI]` error logging to `DebugLogRepository`.
  - Added `ACCESS_FINE_LOCATION` to TFT/Navigation permissions on Android 13+, un-hid the top bar `GPS OFF` warning chip on Android 12+, and added `ensureLocationReadyForNavigation()` so tapping Search / Home / Work / Share -> PulsarNav prompts cleanly for Fine Location & Location toggle if disabled.
  - Added rate-limited diagnostic logging when an ongoing Google Maps / Waze notification lacks parseable turn-by-turn data.
- **Home / Cockpit Visual Hierarchy & Material 3 Polish (`tab_cockpit.xml`, `bg_ather_search.xml`, `bg_bottom_sheet_obsidian.xml`, `MainActivity.kt`)**:
  - Moved the full-pill `28dp` Destination Search bar and `Home`/`Work` shortcut tiles immediately below the Connection card so navigation actions sit front-and-center without scrolling.
  - Replaced the tall 3-button vertical mode stack with a compact horizontal 3-pill segmented mode bar (`BLE TBT` | `TFT Map` | `Mirror`) and added soft Light-mode card elevation (`2dp`) instead of heavy grid borders.

---

## [1.3.32] - 2026-12-15

### Improved & Refactored
- **Material 3 UI 3 Facelift, Modular Tab Split & Personal Rebranding**:
  - **Modular Tab Layouts (`tab_cockpit.xml`, `tab_fuel.xml`, `tab_support.xml`, `tab_settings.xml`, `activity_main.xml`)**: Split the 4,963-line `activity_main.xml` (previously at 252/255 ViewBinding constructor IDs) cleanly into dedicated per-tab `<include>` layouts, shrinking `activity_main.xml` to 217 lines (17 IDs) and eliminating ViewBinding parameter ceiling risk.
  - **M3 Tonal Surfaces & Geometry (`colors.xml`, `values-night/colors.xml`, `dimens.xml`, `themes.xml`, `CockpitThemePalette.kt`)**: Refined Light and Dark tonal surface hierarchies, standardized M3 card (`20dp`/`16dp`), button (`16dp`/`12dp`), and dialog (`24dp`) radii.
  - **Shared Material 3 Bottom Sheets (`bottom_sheet_m3_form.xml`, `bottom_sheet_m3_info.xml`, `MainActivity.kt`)**: Replaced raw AlertDialogs across Bike Details, Rider Profile, Medical & ICE Profile, Petrol Rate, Reject-SMS Template, RSA Dialer, Bike Handbook, Support Issues, and Service Target pickers with unified Material 3 Bottom Sheets (`showM3FormBottomSheet`, `showM3InfoBottomSheet`).
  - **Personal Brand Edition (`Az-har Edition`)**: Updated Rider Profile subtitle, Account version header (`PulsarNav • Az-har Edition`), and About/License card attribution to `Az-har • MIT`.

---

## [1.3.31] - 2026-12-15

### Improved & Added
- **Emergency SOS SMS Messaging & Live GPS Pin (`EmergencySosMessenger.kt`, `bottom_sheet_emergency.xml`, `MainActivity.kt`)**:
  - Added direct Emergency SOS SMS dispatch (`EmergencySosMessenger`) that formats rider identity, bike model/registration, blood group, medical notes, odometer, and live Google Maps GPS coordinates (`https://maps.google.com/?q=lat,lng`) using `SmsManager` (with API 31+ multi-SIM awareness), 3-second double-tap debounce, masked telemetry logging, and automatic `ACTION_SENDTO` Messages-app draft fallback if `SEND_SMS` permission or carrier SMS service is unavailable.
  - Upgraded `bottom_sheet_emergency.xml` inside a scrollable `NestedScrollView` with a prominent **SOS Alert SMS + GPS Pin** action card (`cardSosSendSms`) displaying live ICE recipient & GPS fix readiness, plus a confirmation preview dialog allowing direct `SEND_SMS` dispatch (with inline runtime permission request for `SEND_SMS` / `ACCESS_FINE_LOCATION`) or opening the Messages draft.
  - Added `EmergencySosMessengerTest` covering ICE shortcode rejection (`112`, `108`, `911`), SMS message payload construction, missing GPS handling, and debounce timing.

---

## [1.3.30] - 2026-12-14

### Improved & Added
- **Fuel Overhaul — Partial/Reserve Mileage, Local Petrol Price, M3 Refuel Sheet & Live DTE Decay**:
  - **Rolling Partial-Fill & Reserve-to-Reserve Mileage (`FuelEconomyCalculator.kt`, `FuelLogManager.kt`)**: Added `FuelFillType` (`FULL_TANK`, `FROM_RESERVE`, `PARTIAL`). Exact segments now compute both Full-Tank cycles (`FULL_TANK -> FULL_TANK`) and Reserve-to-Reserve cycles (`FROM_RESERVE -> FROM_RESERVE`). When no exact closed cycle exists yet, `computeStats` calculates a rolling estimated mileage (`~km/l est.`) across partial fills so riders are never stuck seeing `-- km/l`.
  - **Local Petrol Rate History & Backup (`FuelLogManager.kt`, `DataVaultManager.kt`)**: Stored `pricePerLiter`, `fillType`, and `tankBarsAfter` on fuel entries with seamless backward-compatible JSON serialization and backup restore.
  - **Material 3 Shared Refuel & Edit Bottom Sheet (`bottom_sheet_log_refuel.xml`, `MainActivity.kt`)**: Replaced raw AlertDialogs with one unified Material 3 bottom sheet supporting quick presets (`+2L`, `+5L`, `+10L`, `Full`), inline editable Local Petrol Rate, bidirectional `Total Cost <-> Fuel Litres` sync, date picker, `Full Tank` / `At Reserve` / `Partial` segmented toggle, soft odometer sanity warnings, and Delete confirmation in Edit mode.
  - **Realistic DTE Decay & Rider Fuel Prompts (`MaintenanceManager.kt`, `item_fuel_prompt.xml`)**: Completed BLE rides (`addDistance`) now decay remaining tank liters, percentage, and projected DTE continuously by average mileage, while `evaluateRiderFuelPrompt` surfaces actionable cards in the Fuel tab when fuel nears reserve, exceeds `180 km` since last log, or needs calibration.

---

## [1.3.29] - 2026-12-14

### Improved & Added
- **Live Interactive Open Map Search & Seamless Share → Open TFT Map (`TftNavigationMapEngine.kt`, `bottom_sheet_navigation_hub.xml`, `MainActivity.kt`)**:
  - Added debounced live place search (`searchPlaces`) combining instantaneous saved (`Home`/`Work`/`Fav`) & recent trip matches with GPS-biased Photon + Nominatim autocomplete results, spatial deduplication, in-memory `LruCache`, and real distance badges (`m` / `km`).
  - Added `startRouteToExactCoordinates` with last-known `LocationManager` origin fallback so picking a search suggestion, recent trip, saved quick target, or coordinate pin routes immediately without re-geocoding or stalling on cold GPS lock.
  - Upgraded the Navigation Hub (`bottom_sheet_navigation_hub.xml`) with Voice Search (`RecognizerIntent`), a 1-tap **Copied Maps Pin Ready** clipboard detector banner, 1-tap category/nearby search pills (`Petrol Pump`, `Hospital`, `Service Center`), and a **`Pick in GMap → Share`** shortcut.
  - Streamlined `Share → PulsarNav` (`ACTION_SEND` / `ACTION_VIEW`) to show clean resolved destination titles instead of raw URL strings and dismiss directly into active cockpit tracking (`650 ms`).

---

## [1.3.28] - 2026-12-14

### UI Overhaul
- **Top Bar, Cockpit Connection & Bottom Navigation Polish (`activity_main.xml`, `dimens.xml`, `MainActivity.kt`)**:
  - Wrapped top bar connection indicator in a themed rounded pill (`llTopStatusPill`) with aligned warning chips (`BT OFF`, `GPS OFF`, `PERMS`) and a compact pill `SOS` button.
  - Added a themed motorcycle icon badge (`flConnectionIcon`) to `cardConnection`, unified `18dp`/`14dp` radii across cards/buttons, added tabular numerals (`fontFeatureSettings="tnum"`) on DTE, Odometer, Avg Mileage, and Total Investment metrics, and added a bottom hairline divider (`viewBottomDivider`) above `bottomNav`.
  - Upgraded the 3 cluster mode selector buttons (`1) Bluetooth Mapping`, `2) TFT Mapping (Default)`, `3) Screen Mirroring`) and active navigation action buttons (`Reroute`, `Stop Route`) to uniform Material 3 height/insets with themed icons.
  - Fixed Light/Dark/Custom RGB theming gaps on `item_device.xml` (`Pair` button text contrast `@color/on_primary`), `layoutEmergencyRiderInfo`, `bottom_sheet_navigation_hub.xml`, and replaced stale placeholder text on Nearby Petrol Pumps.

### Battery & General Optimization
- **Eliminated Idle CPU WakeLocks (`BikeBleForegroundService.kt`)**:
  - Replaced unconditional 12-hour `PARTIAL_WAKE_LOCK` acquisition on service start with state-driven `updateWakeLock()`, holding the lock only while Wi-Fi Mirroring, MediaProjection Cast, or active Open TFT Map Location tracking is running, and releasing immediately on idle/BLE-only standby while keeping screen-off TFT Wi-Fi lock-proof.
- **Reduced Background BLE Radio & Main-Looper Wakeups (`BajajBleManager.kt`, `PhoneTelemetryManager.kt`, `CallManager.kt`, `RideTracker.kt`)**:
  - Switched background BLE auto-connect scanning (`!isManualScan`) from 100%-duty `SCAN_MODE_LOW_LATENCY` to `SCAN_MODE_BALANCED` while keeping `SCAN_MODE_LOW_LATENCY` for explicit manual scans.
  - Removed `PhoneTelemetryManager`'s redundant 20-second Main-Looper wake timer (`heartbeatRunnable`) and guarded listeners against no-op `TelemetryState` updates (battery & signal already push immediately on change alongside `BajajBleManager`'s 5-second connected heartbeat).
  - Eliminated blank vertical gaps and redundant XML view re-inflations in `updateDeviceList()`, cached `AppSettings` in `BajajBleManager`, and daemonized background executor threads.

---

## [1.3.27] - 2026-12-14

### Improved & Overhauled
- **Open TFT Map Primary & Ordered 3-Tier Map Mode UI (`activity_main.xml`, `bottom_sheet_navigation_hub.xml`, `MainActivity.kt`, `AppSettings.kt`)**:
  - Set **Open TFT Map (`TFT Mapping`)** as the primary/default map engine across the Home card, Search / Navigation Hub, Quick Home/Work destination shortcuts, and Display Config.
  - Organized cluster navigation modes everywhere in explicit **1 → 2 (Default) → 3 (Last)** order:
    1. **1) Bluetooth Mapping** — BLE Turn-by-Turn arrows via Google Maps / Waze (plus lock-proof Cockpit HUD).
    2. **2) TFT Mapping (Default)** — PulsarNav Open TFT Map `800×480` primary live map with lock-proof GPS, auto-reroute, and auto-stream on TFT connect.
    3. **3) Screen Mirroring (Last Option)** — Live Google Maps screen cast.
- **Google Maps Screen-First Compatibility & High-Fluid Cast (`MainActivity.kt`, `TftCockpitDisplayController.kt`, `TftWifiProtocol.kt`, `AppSettings.kt`)**:
  - Enabled **Google Maps Screen First**: on Android 14+, requests full-display `MediaProjectionConfig.createConfigForDefaultDisplay()` (eliminating single-app black screen traps), launches Google Maps immediately (`150 ms`) straight into active or queued navigation (`google.navigation:q=...`), and switches back to existing Google Maps sessions via `FLAG_ACTIVITY_REORDER_TO_FRONT` instead of resetting trips.
  - Updated default Screen Mirroring layout (`KEY_TFT_CAST_LAYOUT_V2` = `fill`, `KEY_TFT_CAST_ALIGN_LEFT_V2` = `false`) so Google Maps renders large and readable instead of a tiny letterboxed/414px pocket box.
  - Upgraded cast fluidity: triple-buffered `ImageReader` (`maxImages = 3`), `40 ms` (~25 fps) capture cadence (`UDP_MIN_CAPTURE_INTERVAL_MS`), smooth dithered bitmap filtering, cast-tuned initial quality (`46`), 2-pass adaptive re-encode headroom, and reduced bounds re-scan cadence (`60` frames).

---

## [1.3.26] - 2026-12-14

### Fixed
- **TFT Live Map Bike Cursor Stuck Pointing North (`TftNavigationMapEngine.kt`)**:
  - Fixed `onNewLocation(...)` getting stuck at `bearingDeg = 0°` (North) whenever GPS/Network fixes omitted `hasSpeed()`/`hasBearing()`, reported `bearing = 0f` as an unset placeholder, or moved `< 5 m` between 1-second updates.
  - Added displacement-anchored course resolution (`resolveHeadingUpdate` with a `6 m` accumulated anchor and distance/time fallback speed) so riding South/East/West immediately locks the bike arrow icon and Heading-Up rotation onto the actual direction of travel without filtering or dropping any location fixes.
  - Passed a single snapshot `cursorBearingDeg` into `drawMapTilesAndRoute(...)` and reset heading lock state cleanly on `stopLocationTracking()`.

---

## [1.3.25] - 2026-12-04

### Optimized & Upgraded
- **BLE & Notification Parser Hot Paths (`OtcPacketBuilder.kt`, `GoogleMapsNotificationParser.kt`, `GoogleMapsNotificationListener.kt`)**:
  - Precompiled regex patterns for 500 ms turn-by-turn BLE street text sanitization, cluster Unicode cleanup, and Google Maps notification distance/street parsing, eliminating per-update pattern compilation.
  - Short-circuited SMS package filtering on `isWhatsAppAlertsEnabled` and static `SMS_PACKAGES` before invoking `Telephony.Sms.getDefaultSmsPackage(...)` IPC on unrelated Android notifications.
- **Maneuver Icon Matching (`ManeuverMatcher.kt`)**:
  - Reused a single `128x128` `Bitmap`/`Canvas` across all Google Maps template drawables during initialization instead of allocating 60+ bitmaps, and reused the pixel buffer in-place in `normalize()` to eliminate `lum` and `fg` intermediate array allocations per turn icon match.
- **Fuel & Maintenance Managers (`FuelLogManager.kt`, `MaintenanceManager.kt`)**:
  - Replaced per-bind `SimpleDateFormat` allocations in `FuelEntry.formattedDate` with a locale-aware cached `DateTimeFormatter`, and guarded `FuelLogManager` mutations with `stateLock`.
  - Precompiled whitespace/currency regexes in `GloveboxExpiryEvaluator` and `MaintenanceMath`, and avoided redundant `NotificationChannel` IPC calls after initial registration.
- **Preserved Stability**: Kept the verified `v1.3.20` (`v1.3.24`) TFT Live Map, GPS tracking, headless display, Wi-Fi mirroring, and `RideTracker` runtime pipeline untouched.

---

## [1.3.24] - 2026-12-04

### Reverted & Fixed
- **Restored `v1.3.20` (`3d94a2c`) Map, Mirroring & Location Pipeline**:
  - Reverted `TftNavigationMapEngine.kt`, `TftCockpitDisplayController.kt`, `TftWifiMirrorManager.kt`, `RideTracker.kt`, `CellularNetworkHttp.kt`, and `TftNavigationMapEngineTest.kt` cleanly back to the verified `v1.3.20` runtime implementation, removing all post-`v1.3.20` location filtering (`shouldAcceptLocationFix`), distance/rate changes, frame throttling, UDP frame wrapper copies, and dual `RideTrackerGpsThread` scheduling.
- **Diagnostics**:
  - Added non-blocking, rate-limited `[MAPS] LiveMap` logs for GPS tracking start/stop and periodic fix telemetry (`provider`, speed, bearing, accuracy) to aid any future on-bike diagnostics without logging raw coordinates.

---

## [1.3.23] - 2026-12-02

### Fixed
- **TFT Map Freeze at Start Position (`TftCockpitDisplayController` & `TftNavigationMapEngine`)**:
  - Restored safe ESP32/lwIP cluster-friendly UDP frame pacing (`REDRAW_INTERVAL_MS = 85 ms`, minimum `35 ms` inter-frame breather, `MIN_IMMEDIATE_REFRESH_GAP_MS = 70 ms`), preventing the 20 FPS burst rate introduced in v1.3.21 from overrunning the TFT cluster's UDP socket/JPEG decoder once speed exceeded `4 km/h`.
  - Wrapped headless frame rendering in exception protection inside `headlessTickRunnable` and balanced `TftHeadlessRenderThread` / `TftUdpSenderThread` scheduling priorities.
  - Restored `1000 ms` standard GNSS interval (`0 m` distance gate) and relaxed accuracy tolerance (`<= 150 m` GPS / `<= 250 m` fallback) so pocket/initial GPS fixes never stall location tracking.

---

## [1.3.22] - 2026-11-29

### Upgraded & Hardened
- **Screen-Off Ride Tracking (`RideTracker.kt`)**:
  - Migrated `LocationManager` registration onto a dedicated background `HandlerThread("RideTrackerGpsThread")` cleanly torn down on disconnect, preventing main-looper freezes when locked in a pocket and preventing background `Looper.prepare()` crashes.
  - Added accuracy (`<= 65 m`) and teleport-spike (`<= 65 m/s`) filtering so single-fix GPS glitches cannot inflate distance or top speed, plus thread-safe `stateLock` synchronization on trip persistence and imports.
- **Cellular SoftAP Coalescing & Socket Hygiene (`CellularNetworkHttp.kt`)**:
  - Coalesced concurrent tile/route cellular PDN lookups onto a single shared `CountDownLatch` (`inFlightCellLatch`), preventing parallel `ConnectivityManager.requestNetwork(...)` request storms when loading multiple tiles simultaneously.
  - Drained and closed `HttpURLConnection.errorStream` cleanly on non-2xx responses.
- **Android 13/14+ Modernization & Compiler Hygiene**:
  - Upgraded `ParkingManager.kt` reverse geocoding to non-blocking `Geocoder.GeocodeListener` (`suspendCancellableCoroutine` with 4 s timeout) on Android 13+, protected with `SupervisorJob()`.
  - Removed deprecated `TIMES_CONTACTED` phonebook sort column on Android Q+ (`ClusterPhonebookManager.kt`), cleaned `GoogleMapsNotificationListener.kt` extras handling, fixed shadowed identifier in `GoogleMapsNotificationParser.kt`, and cleanly scoped compat annotations in `CallManager.kt`.

---

## [1.3.21] - 2026-11-29

### Fixed
- **Accurate Heading / Direction Tracking (`TftNavigationMapEngine`)**:
  - Suppressed noisy `NETWORK_PROVIDER` cell-tower fixes while `GPS_PROVIDER` is active (< 8s) and filtered low-accuracy spikes, eliminating bogus diagonal course jumps and speed dropouts (`0 km/h`) on highways.
  - Lowered `GPS_PROVIDER` interval to `400 ms` with `0 m` distance threshold for immediate straight-line course tracking.
  - Added displacement-based speed & `>= 8 m` anchor course derivation (`resolveNavigationHeading`), instant first-move heading snap, true due-North (`0°`) preservation vs broken-HAL `0°` override, and single-snapshot cursor rotation consistency.
- **High-Speed (> 80 km/h) TFT Streaming Lag Eliminated**:
  - Fixed a non-atomic length/buffer race condition (`PendingUdpFrame` in `TftWifiMirrorManager`) that could corrupt frame CRC32 checksums and trigger dropped frames under high-cadence tile updates; raised `TftUdpSenderThread` and `TftHeadlessRenderThread` scheduling priority.
  - Switched `TftCockpitDisplayController` to a 20 FPS fixed-period redraw loop (`48 ms` accounting for encode latency), coalesced duplicate tile-load invalidations, and used `TftNavigationMapEngine` background GPS speed so screen-off high-speed riding never throttles down to 600 ms keepalive intervals.
  - Tightened rotated tile viewport bounds (`computeRotatedWorldBounds`), expanded `OsmTileCache` RAM capacity (`48 -> 96` tiles, `4` fetch threads), added directional look-ahead highway tile prefetching (+250 m / +550 m), culled off-screen route polyline vertices, and extended smooth dead-reckoning interpolation up to `1.8 s`.

---

## [1.3.20] - 2026-11-28

### Fixed
- **Screen-Off Headless TFT Mirroring & Continuous GPS Tracking**:
  - Migrated `TftNavigationMapEngine` location listener registration from `Looper.getMainLooper()` to a dedicated background `HandlerThread("TftGpsLocationThread")`, preventing aggressive OEM power managers (OriginOS/FuntouchOS/HyperOS) from freezing GPS coordinate callbacks when the phone screen turns off or locks.
  - Implemented direct `PowerManager.PARTIAL_WAKE_LOCK` and `WifiManager.WIFI_MODE_FULL_HIGH_PERF` lock management directly inside `TftWifiMirrorManager`, keeping the CPU and Wi-Fi chip fully active and preventing DTIM sleep/packet drops when the phone is locked in the rider's pocket.
  - Decoupled SoftAP Wi-Fi network requests and reconnection timers from the main UI looper using a dedicated `HandlerThread("TftWifiWorkerThread")`.
- **TFT Turn Card "0 m" Display Resolution**:
  - Replaced ambiguous "0 m" turn card and HUD distance text with intuitive "NOW" / "ARRIVED" maneuvers when reaching intersection junctions or when third-party navigation feeds report zero remaining step meters.
- **UI Clarification for Mirroring Modes**:
  - Clarified action button labels: "Live Map / HUD (Screen Off OK)" for headless pocket-friendly navigation vs "Cast Phone Screen (Screen On Only)" for full display mirroring.

---

## [1.3.19] - 2026-11-27

### Added
- **Multi-Server OSRM Routing Redundancy**:
  - Dual routing endpoints with automatic fallback: primary `router.project-osrm.org` and secondary `routing.openstreetmap.de/routed-car` over cellular data.
  - Location-biased geocoding on Komoot Photon prioritizing results around rider's current GPS fix.
- **Enhanced Google Maps Intent & Directions Parser**:
  - Complete parsing support for Google Maps directions URLs (`/maps/dir/...`), `destination`, and `daddr` query parameters.
  - Support for multi-line shared route text (`Shared route\nFrom ... to <Destination>`).
  - Destination resolution directly from path segments without requiring coordinate query parameters.

### Optimized
- **TFT Turn-by-Turn Card Accuracy**:
  - Eliminated misleading "0 m" display when external navigation instructions omit step distance.
  - Dynamic font scaling (40f/28f) preventing text truncation on long maneuver descriptions.
  - Reused precomputed street line wrapping metrics in `drawTbtCornerCard()` to eliminate duplicate layout passes per frame.
- **Battery & Location Performance**:
  - Automated GPS tracking lifecycle: `TftNavigationMapEngine` releases location updates when route is cleared and cluster Wi-Fi mirroring is idle.
  - Safe Android 12+ backup extraction rules (`data_extraction_rules.xml`) preventing private telemetry leakage.
  - Suppressed singleton `StaticFieldLeak` false-positives with safe application context retention.

---

## [1.3.18] - 2026-11-15

### Added
- **Navigation Hub Bottom Sheet & Seamless Google Maps Sharing**:
  - Modern Material 3 bottom sheet (`bottom_sheet_navigation_hub.xml`) opens automatically upon sharing a destination, coordinates, or pin from Google Maps (`Intent.ACTION_SEND` / `ACTION_VIEW`), or tapping the persistent search bar.
  - Live cellular destination resolver with indeterminate progress indicator, destination title, distance, and ETA preview.
  - 5 quick destination shortcut chips (`Home`, `Work`, `Petrol Pump`, `Hospital`, `Bajaj Service Center`) for instant one-touch routing.
  - Persistent Recent Trips history with 1-tap re-routing and automatic JSON-backed persistence (`nav_v2_recent_dests_json`).
  - Action controls: primary "Route on TFT Cluster (Live Map)", secondary "Open in Maps", and "Stop Route".
- **Active Navigation Dashboard Card**:
  - Dynamic Material card on home screen showing live next-turn maneuver, distance, ETA, live status badge (`TFT LIVE` / `REROUTING`), manual "Reroute" trigger, and "Stop Route" controls.
- **Smart Auto-Rerouting (Google Maps Parity)**:
  - Tightened off-route deviation threshold to 35m for rapid detection in dense urban streets.
  - Turn overshoot / missed turn detector in `computeRouteProgress()` triggers recalculation when riding past an intersection.
  - Fast 3.5s OSRM recalculation cooldown over cellular data.
  - Cluster visual feedback: turn card border turns amber gold (`#F59E0B`) with `"REROUTING..."` and `"Recalculating path..."`.

### Fixed
- **TFT Map Route Polyline Rendering**:
  - Eliminated flawed diagonal bounding box clipping and point skipping that broke or omitted the blue route line across screen boundaries.
  - Full-screen hardware-accelerated Skia path rendering with 16px contrast casing and 10px high-contrast core.

---

## [1.3.17] - 2026-11-14

### Removed
- **Uncalled Methods & Properties**: Cleaned 54 lines of unreferenced code across 8 files without dead comments:
  - Removed `hasInternetPath` in `CellularNetworkHttp.kt`.
  - Removed `cycleTftCastLayoutMode` in `AppSettings.kt`.
  - Removed uncalled `startLiveMapMirroring` and `startCockpitHudMirroring` in `TftWifiMirrorManager.kt`.
  - Removed uncalled `setPreviewPaused`, `startCockpitHud`, `isDaylightHighContrast`, and unreferenced `mainHandler` in `TftCockpitDisplayController.kt`.
  - Removed dead `val wasWaiting` and unreachable `else if (wasWaiting)` branch in `BajajBleManager.kt` bond receiver.
  - Removed unused constants `UDP_TX_PACING_MS`, `TYPE_PHONE_PUSH`, and `SCREEN_MODE_CLUSTER` in `TftWifiProtocol.kt`.
  - Removed unused dimension `btn_touch_target_min` in `dimens.xml`.

---

## [1.3.16] - 2026-11-14

### Added
- **TFT TBT Maneuver Opcode Gating**: Added `isTft: Boolean = false` to `OtcPacketBuilder.buildTbtFrame()`. For LCD consoles, turns $< 100\text{ m}$ add 32 (`icon += 32`) to trigger hardware segment flashing; for TFT clusters (NS400Z), opcodes 66..90 index sprite sheets directly without offset, preventing corrupted icon lookups.
- **Cluster Hardware Metadata**: Introduced `enum class ClusterHardwareType { LCD_MONOCHROME_ONLY, TFT_COLOR_ONLY, DUAL_LCD_OR_TFT }` in `VehicleCatalog.kt` to model digital cluster trims (NS400Z as `TFT_COLOR_ONLY`, NS200/N250 as `DUAL_LCD_OR_TFT`).
- **Sharp Turn Vector Arrows**: Decoupled `TURN_SHARP_LEFT` and `TURN_SHARP_RIGHT` from 90° right angles in `TftScreenCastTransform.kt`, drawing acute hairpin hooks with directional arrowheads.

---

## [1.3.15] - 2026-11-14

### Performance & Memory
- **CPU Cache Optimization**: Refactored `detectNonBlackBounds()` in `TftScreenCastTransform.kt` from column-major pixel sampling to row-major sequential scanning (`getPixels`), eliminating L1/L2 cache misses on high-resolution phone captures.
- **TCP Dynamic Buffer Accumulator**: Replaced static 8 KB socket buffer in `TftWifiMirrorManager.kt` with auto-expanding byte buffer (up to 32 KB) to prevent truncation of large NAV_V2 POI lists and multipart document responses.
- **Cellular Pin Release**: Guaranteed cleanup of `CellularNetworkHttp.releaseCellularPin()` on ride termination in `BikeBleForegroundService.onDestroy()`.
- **LCD UI Safety Guards**: Disabled TFT Wi-Fi settings, document glovebox sync, and cluster screen debugger cards when connected to monochrome LCD consoles.

---

## [1.3.14] - 2026-11-14

### Visual Ergonomics & Safety
- **Asymmetrical Motorcycle Viewport**: Bound screen cast safe zone to `(34, 66, 448, 320)` to ensure maps are completely clear of the physical speedometer and tachometer shroud (`x >= 450, y >= 322`).
- **Roundabout Exit Indicators**: Added numeric exit badges inside vector display rings (`roundaboutExit`) for complex roundabouts.
- **Companion Arrow Vector Badge**: Rendered crisp anti-aliased vector arrow badges on the turn preview card.

---

## [1.3.13] - 2026-11-14

### Visual Ergonomics & Glanceability
- **High-Contrast Daylight Palette**: Replaced low-contrast cyan (`#38BDF8`, 2.15:1) with Deep Cerulean (`#0284C7`, 7.8:1) compliant with ISO 15008 sunlight legibility standards.
- **Cockpit Typography Upgrade**: Enlarged distance countdowns to 40px bold, street names to 20px, and ETA to 16px.
- **Glove-Friendly Touch Hitboxes**: Enlarged TFT zoom buttons to 66×54px with 16px safety margins to prevent riding glove mis-taps.
- **Mode-Aware Polylines**: Scaled route polyline thickness (16px casing / 10px core on daylight tiles).
- **Vehicle Cursor Centering**: Positioned vehicle anchor at centroid `(530, 175)` to prevent polyline overlap with the tachometer shroud on right turns.

---

## [1.3.12] - 2026-11-14

### Streaming & Network Stability
- **Nanosecond UDP Packet Pacing**: Enforced high-resolution nanosecond pacing (`UDP_PACKET_PACE_NANOS = 550_000L`) to prevent buffer overrun on the cluster's embedded ESP32/lwIP socket ring.
- **Non-Blocking Frame Sender Pool**: Introduced a 4-slot ring buffer pool for JPEG datagram chunking to eliminate frame tearing.
- **Lock-Proof Screen Continuity**: Retained continuous 800×480 framebuffer rendering even when phone display goes to sleep.

---

## [1.3.6] – [1.3.11] - 2026-11-13

### Added
- **Universal LCD & TFT Auto-Escalation**: Dynamic hardware GATT auto-detection across dual-variant Pulsar models (NS200, N250, Dominar 400). Tests legacy LCD packets first and auto-escalates to modern TFT protocol upon receiving GATT auth rejections.
- **Manual Console Type Override**: Option in Settings to lock console type to Auto, Monochrome LCD, or Color TFT.
- **Dual-Mode Mirroring**: One-click switching between headless offscreen Live Map (slippy tiles + OSRM routing) and real-time Google Maps screen casting (`MediaProjection`).
- **55-Byte Legacy Telemetry Checksum**: Fixed missing checksum in 55-byte LCD telemetry frames (byte 54), preventing strict LCD console disconnects.
- **TBT Keepalive Optimization**: Extended stationary keepalive interval to 5000ms while retaining 500ms active turn countdown updates.

---

## [1.2.0] – [1.2.9] - 2026-11-12

### Added
- **Bajaj Pulsar NS400Z 5-inch TFT Support**: Reverse-engineered OTC Engineering Wi-Fi mirroring protocol (`TCP 5558` control, `UDP 5556` JPEG video frames, WPA2 SoftAP derivation).
- **NAV_V2 Interactive Cluster Menu (0x07..0x0F)**: Support for cluster-driven POI searches (Overpass API routed over cellular data), Favorites, Recent Trips, and Take Me Home shortcuts.
- **Phonebook & Call Log Sync**: Syncs top 5 Starred Contacts (`0910`) and Recent Calls (`0b10`) to cluster for handlebar dialback.
- **Handlebar Media Controls**: Handlebar track skip, play/pause (`0610`), and playlist track browsing (`0510`).
- **PulsarNav Labs TFT Debugger**: Built-in 800×480 virtual cluster canvas with coordinate touch simulation and protocol packet log inspector.

---

## [1.0.0] – [1.1.0] - 2026-11-10

### Initial Release
- **Turn-by-Turn Interceptor**: Intercepts Google Maps and Waze notifications and formats them into 48-byte OTC Bluetooth Low Energy packets.
- **Offline First**: Privacy-first, zero-cloud architecture running entirely on-device.
- **Maintenance & Fuel Logs**: Chain lubrication reminders (500 km), periodic service tracker, and refuel economy logging.
- **Digital Glovebox**: Encrypted local storage for RC, insurance, and PUC documents.
- **Encrypted Backup & Restore**: AES-256-GCM `.pnav` vault files and QR code device migration.
