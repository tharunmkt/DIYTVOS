# DIYTVOS v1.3.0 — Development Checkpoint

**Document Date:** 2026-12-30  
**Branch:** `development/v1.3.0`  
**HEAD:** `259ff1f15b769628085c618bf794672f4118f9af` (`Fix Compose overlay lifecycle and launcher feedback`)  
**Remote Tracking:** `origin/development/v1.3.0` (synchronized `0 / 0`)  
**Companion Roadmap:** [DIYTVOS_PRODUCT_ROADMAP.md](DIYTVOS_PRODUCT_ROADMAP.md)

---

## 1. Project Overview

DIYTVOS (`com.example.diytvos`) is a lightweight Android TV launcher designed to provide a fast, remote-first, tvOS-inspired home experience on constrained Android TV hardware while preserving native Android Settings integration and user data safety.

- **Architecture style:** Hybrid native Android `View`/`Canvas` launcher chrome (`SceneHome`, `DialogManager`, `ControlPanelOverlay`) hosted inside `MainActivity` (`androidx.activity.ComponentActivity`), with targeted Jetpack Compose overlays (`DIYTVOSHomeContent` for Search/App Catalog and `AmbientModeScreenContent` for Ambient Mode) hosted via `ComposeView`.
- **Primary modules:**
  - `:tv` — production Android TV launcher (`tv/src/main/java/`) and JVM unit tests (`tv/src/test/java/`).
  - `:mobile` — companion subproject registered in the repository structure (outside the active TCL TV validation scope).
- **Current build identity (v1.3.0 development branch — version bump not yet authorized):**
  - Package: `com.example.diytvos`
  - `versionCode`: `4`
  - `versionName`: `1.2.0`
  - `minSdk`: `28` (Android 9)
  - `targetSdk`: `37`
  - `compileSdk`: `37`
- **Packaged ABIs:** `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` (native path helper `libandroidx.graphics.path.so`).

---

## 2. Target Hardware

Primary physical validation target:

| Attribute | Value |
|---|---|
| Device | TCL / UnionTV |
| OS / API | Android 9 / API 28 |
| Primary ABI | `armeabi-v7a` (`abilist: armeabi-v7a,armeabi`) |
| Display | `1280×720` @ `213 dpi` |
| RAM | ~1.4 GB (`MemTotal: 1,437,396 kB`; ~670–690 MB typically available) |
| Storage | `4.2G` `/data` partition (`971M` free, 78% used — measured via `df -h /data`). Total physical flash capacity was not independently verified via ADB (`~16 GB` is an approximate device specification/class only). |
| Fingerprint | `TCL/UnionTV/UnionTV:9/PPR2.180905.006.A1/builder.20201203.103024:user/release-keys` |

**Why low-RAM / low-storage discipline matters:**
- Background services, heavy Compose recomposition trees, large decoded wallpaper bitmaps, and unnecessary native dependencies risk LMK kills, jank, and ANRs on 1.4 GB RAM devices.
- Constrained `/data` free space makes lean APK sizing, R8 optimization, and bounded caches essential for safe in-place updates and SAF backups.

---

## 3. Current Architecture

All paths below were verified directly in `tv/src/main/java/`.

### Core Launcher & UI
| Component | Path | Responsibility |
|---|---|---|
| `MainActivity` | `tv/src/main/java/com/example/diytvos/MainActivity.kt` | Entry `ComponentActivity`; owns `root` (`FrameLayout`), lifecycle callbacks, API 28–32 `dispatchKeyEvent`, API 33+ `OnBackInvokedCallback`, default-home prompt orchestration, and both `ComposeView` overlays (`composeCatalogView`, `composeAmbientView`). |
| `SceneHome` | `tv/src/main/java/com/example/diytvos/SceneHome.kt` | Scenes look home screen chrome, top bar (Cloud/Search/Control Center), dock, shelf, focus handling, and dashboard transitions. |
| `HomeDashboard` | `tv/src/main/java/com/example/diytvos/HomeDashboard.kt` | Dashboard cards (Weather, Prayer Times, Football, Latest Releases, widgets) and bounded HTTP fetches. |
| `Scenes` | `tv/src/main/java/com/example/diytvos/Scenes.kt` | Scene configuration, look switching, dock scale/layout preferences. |
| `DialogManager` | `tv/src/main/java/com/example/diytvos/dialogs/DialogManager.kt` | Overlay/dialog management, dock-aware Control Center max-height helper (`computeControlCenterMaxHeight`), Search routing (`showSearch`), picker dismissal. |
| `ControlPanelOverlay` | `tv/src/main/java/com/example/diytvos/ControlPanelOverlay.kt` | Scrollable Control Center grid, focus styling, quick actions, Update Center dialog, sub-settings dialogs, and system Settings handoffs. |
| `SceneStubs` | `tv/src/main/java/com/example/diytvos/SceneStubs.kt` | `Perms` (`isDefaultHome`, `requestDefaultHome` with Settings fallback + main-thread failure Toast) and compatibility stubs/helpers. |
| `HighContrastFocus` | `tv/src/main/java/com/example/diytvos/HighContrastFocus.kt` | High-contrast rounded focus rings for TV remote readability. |
| `AdaptiveLayoutEngine` | `tv/src/main/java/com/example/diytvos/AdaptiveLayoutEngine.kt` | Responsive sizing/layout support. |
| `Ui` / `Glyphs` / `Clicks` | `tv/src/main/java/com/example/diytvos/Ui.kt`, `Glyphs.kt`, `Clicks.kt` | Display helpers, vector/canvas icons, navigation audio feedback. |
| `ui/theme` | `tv/src/main/java/com/example/diytvos/ui/theme/Color.kt`, `Theme.kt`, `Type.kt` | Compose theme definitions. |

### Launcher State, Data & System Services
| Component | Path | Responsibility |
|---|---|---|
| `PinnedAppsManager` | `tv/src/main/java/com/example/diytvos/PinnedAppsManager.kt` | Manages pinned application ordering and persistence. |
| `DefaultHomePromptState` | `tv/src/main/java/com/example/diytvos/DefaultHomePromptState.kt` | Pure state machine governing default-home prompt eligibility and dismissal persistence. |
| `Inputs` | `tv/src/main/java/com/example/diytvos/Inputs.kt` | TV input source enumeration and switching UI. |
| `PowerService` | `tv/src/main/java/com/example/diytvos/PowerService.kt` | Accessibility service supporting TV power/key actions. |
| `RecentAppsOverlay` | `tv/src/main/java/com/example/diytvos/RecentAppsOverlay.kt` | Recent applications overlay. |
| `Profile` | `tv/src/main/java/com/example/diytvos/Profile.kt` | User profile preference scoping. |
| `I18n` | `tv/src/main/java/com/example/diytvos/I18n.kt` | Locale wrapping and string lookup. |

### Backup, Cloud, Media & Updates
| Component | Path | Responsibility |
|---|---|---|
| `BackupCodec` | `tv/src/main/java/com/example/diytvos/BackupCodec.kt` | JSON backup encoding/decoding, schema validation, canonical SHA-256 checksum verification. |
| `CloudEngine` | `tv/src/main/java/com/example/diytvos/CloudEngine.kt` | Cloud/account state, backup key integration, `onActivityResult` handling. |
| `CustomMedia` | `tv/src/main/java/com/example/diytvos/CustomMedia.kt` | Custom SAF wallpaper picking, bounded decoding/streaming, cache sync. |
| `UpdateCenterEngine` | `tv/src/main/java/com/example/diytvos/UpdateCenterEngine.kt` | Update check, download management, cleanup of old downloaded APKs. |
| `MediaHubEngine` | `tv/src/main/java/com/example/diytvos/MediaHubEngine.kt` | Media Hub data/actions. |
| `Suggestions` | `tv/src/main/java/com/example/diytvos/Suggestions.kt` | Suggestion caching and ranking. |

### Assistants, Smart Home, Ecosystem & Information Providers
| Component | Path | Responsibility |
|---|---|---|
| `VoiceAssistantEngine` / `VoiceAssistantOverlay` | `tv/src/main/java/com/example/diytvos/VoiceAssistantEngine.kt`, `VoiceAssistantOverlay.kt` | Voice command routing, TTS lifecycle, mic permission handling, overlay UI. |
| `AIEngine` / `AiAssistantOverlay` | `tv/src/main/java/com/example/diytvos/AIEngine.kt`, `AiAssistantOverlay.kt` | Local matching/command assistant engine and overlay UI. |
| `SmartHomeEngine` | `tv/src/main/java/com/example/diytvos/SmartHomeEngine.kt` | Local smart-home discovery and control actions. |
| `EcosystemEngine` | `tv/src/main/java/com/example/diytvos/EcosystemEngine.kt` | Local event bus, in-memory notifications list, and developer-mode SharedPreferences (`diytvos_ecosystem_prefs`). |
| `SystemIntelligenceEngine` | `tv/src/main/java/com/example/diytvos/SystemIntelligenceEngine.kt` | System diagnostics and intelligence panel engine. |
| `CommunityEngine` / `PluginEngine` / `RoutinesEngine` | `tv/src/main/java/com/example/diytvos/CommunityEngine.kt`, `PluginEngine.kt`, `RoutinesEngine.kt` | `CommunityEngine`: remote JSON catalog fetcher/cache using `CATALOG_URL` (`diytvos_community_prefs`). `PluginEngine`: local JSON manifest registry (`CURRENT_API_VERSION = 2.0`, `diytvos_plugin_prefs`). `RoutinesEngine`: layout/theme/smart-home scene routine executor. |
| Info widgets | `Weather.kt`, `News.kt`, `Sportsapi.kt`, `Tmdbapi.kt`, `Musicapi.kt`, `NotesCalendarWidgets.kt` | Dashboard data providers and widgets under `tv/src/main/java/com/example/diytvos/`. |

### Presentation Server (`com.techgenius.tvoslauncher.present`)
- `tv/src/main/java/com/techgenius/tvoslauncher/present/`: `AdminServer.java`, `BootReceiver.java`, `LegacyCss.java`, `Model.java`, `Net.java`, `Pairing.java`, `PresentIcon.java`, `PresentationActivity.java`, `Presenter.java`, `Qr.java`, `Repo.java`.
- Embedded QR generation: `tv/src/main/java/io/nayuki/qrcodegen/QrCode.java`, `QrSegment.java`.

### Automated Unit Tests (`tv/src/test/java/com/example/diytvos/`)
11 JVM test suites (`128` tests total, `0` failures, `0` errors, `0` skipped):
- `AIEngineMatchingTest.kt`
- `BackupCodecTest.kt`
- `BackupJournalAndSafTest.kt`
- `BackupPhase126Test.kt`
- `BackupPhase128Test.kt`
- `CloudEngineBackupKeyTest.kt`
- `ControlCenterGeometryTest.kt` (7 tests, including Phase 21 lower/upper boundary tests)
- `DefaultHomePromptStateTest.kt` (12 tests)
- `HomeDashboardHttpBoundTest.kt` (29 tests)
- `MainActivityBackNavigationTest.kt` (13 tests)
- `PresentationBackGuardTest.kt` (7 tests)

---

## 4. Implemented Features Inventory

Status labels: `IMPLEMENTED`, `PARTIALLY IMPLEMENTED`, `IMPLEMENTED — PHYSICALLY VALIDATED`, `SOURCE-VALIDATED ONLY`, `DEFERRED`, `NOT IMPLEMENTED`, `UNKNOWN — REQUIRES INVESTIGATION`.

| Feature | Status | Primary Source Files | UI Entry Point | Key Dependencies | Validation Status | Known Limitations |
|---|---|---|---|---|---|---|
| Home launcher & dashboard | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt`, `SceneHome.kt`, `HomeDashboard.kt`, `Scenes.kt` | App launch / HOME intent | Android View/Canvas, `Weather.kt`, `Sportsapi.kt`, `Tmdbapi.kt` | Verified on TCL API 28 (Phases 13.35, 15, 26, 31) | Live card content depends on network availability |
| App dock & pinned apps | `IMPLEMENTED — PHYSICALLY VALIDATED` | `SceneHome.kt`, `PinnedAppsManager.kt`, `Scenes.kt` | Bottom dock on Home | SharedPreferences / `Profiles` | Verified on TCL API 28; last focus (`Prime Video`) preserved across Phase 30 update | 2/3-row scaled dock physical check deferred (`R-01`) |
| D-pad navigation & focus restoration | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt`, `SceneHome.kt`, `HighContrastFocus.kt`, `ControlPanelOverlay.kt` | TV remote D-pad | Android Focus / KeyEvent | Verified on Home, dock, Control Center, Search | Exhaustive focus paths on every sub-dialog not re-run each phase |
| Control Center (dock-aware panel) | `IMPLEMENTED — PHYSICALLY VALIDATED` | `ControlPanelOverlay.kt`, `DialogManager.kt`, `SceneHome.kt` | Home top-right Control Center icon | `computeControlCenterMaxHeight` | Panel clipping, scroll, D-pad, Back, repeat open/close verified (Phases 4, 8, 15, 26, 31) | `ControlPanelOverlay.kt` retains `@SuppressLint("StaticFieldLeak")` |
| Quick settings & Settings tiles | `IMPLEMENTED` | `ControlPanelOverlay.kt` | Control Center grid | Android `Settings.*` intents | Basic Settings handoff verified in earlier v1.2.0 phases | Individual OEM Settings intents vary by TV firmware |
| Inputs & app management | `IMPLEMENTED` | `Inputs.kt`, `ControlPanelOverlay.kt`, `MainActivity.kt` | Dock / Control Center → `Inputs` | `TvInputManager`, `PackageManager` | Not re-exercised in Phase 31 | Hardware input availability is device-dependent |
| Search & Compose app catalog | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt` (`showComposeHome`), `DialogManager.kt` (`showSearch`), `SceneHome.kt` | Home top-bar Search icon; Control Center → `Search` | `ComponentActivity`, Jetpack Compose BOM `2026.02.01` | Fixed Phase 26 crash; **5/5 cycles verified on TCL in Phase 31** | Already-open update path not separately triggered in Phase 31 |
| Ambient Mode Compose overlay | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt` (`showComposeAmbientOverlay`, `AmbientModeScreenContent`) | Control Center → `Ambient Mode` | `ComponentActivity`, Compose `BackHandler` | **1/1 open/dismiss cycle verified on TCL in Phase 31** | Only 1 cycle run in Phase 31 (not 2) |
| Default-home setup flow & DH-01 feedback | `SOURCE-VALIDATED ONLY` | `DefaultHomePromptState.kt`, `MainActivity.kt`, `SceneStubs.kt` (`Perms`) | Natural launch/resume when `NOT_SHOWN` & not default HOME | `Settings.ACTION_HOME_SETTINGS`, `ACTION_SETTINGS`, `Toast`, `Looper` | 12/12 JVM state tests pass; Phase 21/22/28/32 audits pass | Prompt & DH-01 failure Toast not naturally observed in Phase 31 |
| Back navigation (API 28–32 & API 33+) | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt`, `PresentationActivity.java` | Remote Back / Predictive Back | `dispatchKeyEvent`, `OnBackInvokedCallback` (API 33+) | API 28 remote Back verified on TCL; 13+7 JVM tests pass | API 33+ predictive Back gesture verified statically, not on API 33+ hardware |
| Voice Assistant | `IMPLEMENTED` | `VoiceAssistantEngine.kt`, `VoiceAssistantOverlay.kt` | Control Center → `Voice Assistant` | `RECORD_AUDIO`, TTS | Validated in earlier v1.2.0 phase (Phase 13.36) | Not re-tested in Phase 31; depends on TV mic availability |
| AI Assistant | `IMPLEMENTED` | `AIEngine.kt`, `AiAssistantOverlay.kt` | Control Center → `AI Assistant 3.0` | `AIEngineMatchingTest.kt` (4 tests) | JVM matching tests pass; not re-tested in Phase 31 | Local matching scope; not an always-on LLM |
| Cloud & accounts | `IMPLEMENTED` | `CloudEngine.kt`, `ControlPanelOverlay.kt` | Control Center → `Cloud & Accounts` | `CloudEngineBackupKeyTest.kt` (8 tests) | JVM tests pass | Live account round-trip not re-tested in Phase 31 |
| Backup & restore (SAF JSON) | `PARTIALLY IMPLEMENTED` | `BackupCodec.kt`, `CloudEngine.kt` | Supported SAF export/import path | Android SAF, SHA-256 canonical checksum | Codec/checksum implementation is complete (48 JVM tests pass); SAF export verified in Phase 13.30–13.31 | Physical USB backup/restore round-trip and SAF cancel/delay (`R-03`) remain unverified on TCL |
| Update Center | `IMPLEMENTED` | `UpdateCenterEngine.kt`, `ControlPanelOverlay.kt` | Control Center → `Update Center` | HTTP download, `REQUEST_INSTALL_PACKAGES` | Concurrency/dedup hardened (`F-02`, `UPD-01`); UI verified in Phase 8 | Live download/install handoff (`R-02`) & concurrent check during active download unverified physically |
| Screensaver & wake behavior | `IMPLEMENTED — PHYSICALLY VALIDATED` | `MainActivity.kt`, `PowerService.kt` | `ACTION_SCREEN_ON` / `KEYCODE_WAKEUP` | `wakeReceiver`, `AmbientModeScreenContent` | Wake from Google Ambient screensaver verified in Phases 26 & 31 | Extended soak / sleep-cycle testing deferred |
| Presentation server | `IMPLEMENTED` | `com/techgenius/tvoslauncher/present/*.java` | Control Center → `Presentation` | Embedded HTTP server, QR code (`io.nayuki.qrcodegen`) | `PresentationBackGuardTest.kt` (7 tests) pass | Not re-tested on TCL in Phase 31 |
| Smart Home / Ecosystem / Marketplace / Extensions | `PARTIALLY IMPLEMENTED` | `SmartHomeEngine.kt`, `EcosystemEngine.kt`, `CommunityEngine.kt`, `PluginEngine.kt`, `RoutinesEngine.kt` | Control Center tiles (`Smart Home Hub`, `Community Marketplace`, `Extension Manager`, `System Intelligence`) | Local discovery / stubs | Compiles and opens dialogs | Scope intentionally constrained; not primary launcher path |

---

## 5. UI Navigation Reference

Verified against `SceneHome.kt` and `ControlPanelOverlay.kt`:

- **Home → Search / App Catalog:** Top-bar Search icon (`SceneHome.kt:378`) → `MainActivity.showSearch()` → `DialogManager.showSearch()` → `MainActivity.showComposeHome("APPS", query)`.
- **Home → Control Center:** Top-bar rightmost sliders icon (`SceneHome.kt`) → `ControlPanelOverlay.buildControlPanelView()`.
- **Control Center → Ambient Mode:** `Ambient Mode` tile (`ControlPanelOverlay.kt:444`) → `host.enterAmbientShowcase()` → `showComposeAmbientOverlay()`.
- **Control Center → Update Center:** `Update Center` tile → `showUpdateCenterDialog(host)`.
- **Control Center → Inputs:** `Inputs` tile → TV input picker.
- **Control Center → Cloud & Accounts:** `Cloud & Accounts` tile → `showCloudAccountDialog(host)`.
- **Control Center → Extension Manager:** `Extension Manager` tile → `showPluginManagerDialog(host)`.
- **Control Center → About DIYTVOS:** `About DIYTVOS` tile → `showAboutDIYTVOSDialog(host)`.
- **Control Center → System Intelligence:** `System Intelligence` tile → `showSystemIntelligenceDialog(host)`.
- **Other Control Center tiles:** `Notification Center`, `Media Hub 4.0`, `AI Assistant 3.0`, `Smart Home Hub`, `Voice Assistant`, `Presentation`, `Personalization`, `Memory`, `Audio`, `Search`, `Settings`, `Button Mapper`, plus Android native Settings shortcuts (`Wi-Fi`, `Bluetooth`, `Display`, `Battery`, `Date & Time`, `Accessibility`, `Location`, `Storage`, `Apps`, `Network & Internet`, `Security`, `Sound & Notifications`, `About TV`, `Do Not Disturb`, `Developer Options`, `Language & Input`, `Accounts`).

---

## 6. Current Validation Evidence

| Milestone | Commit / Artifact | Key Outcome |
|---|---|---|
| Official `v1.2.0` release | Tag `v1.2.0` → `84227ade5e382da2c31c9349096c156d3c519432` | Published on GitHub (`draft=false`, `prerelease=false`); APK `10,033,422` B, SHA-256 `EB7133B1B884252F80B5C7C74D18F14749252203B17B924E86E7324466B7F098`; R8 Kotlin package-scope fix verified on TCL API 28. |
| `v1.2.0` maintenance commits | `832b822` → `8bcd4e3` → `a94fbc4` (`origin/development/v1.2.0`) | Control Center clipping/D-pad fix, focus listener merge (`F-01`), Update Center dedup (`F-02`), density-aware dialogs (`F-03`), `UPD-01` concurrency guards, `R-01` dock geometry helper. |
| `v1.3.0` branch & integration | Phases 18–19 | Created `development/v1.3.0` from `84227ad` and fast-forward merged `a94fbc4`. |
| Phase 21 | `SceneStubs.kt`, `ControlCenterGeometryTest.kt` | DH-01 Settings fallback Toast wording + main-thread dispatch; DH-04 geometry boundary assertions (`128/128` JVM tests PASS). |
| Phase 22 | Read-only diff audit | PASS (no Critical/High/Medium findings). |
| Phase 23 | TCL & signing preflight | PASS (`TCL/UnionTV` API 28 verified, release signing config available). |
| Phase 24–25 | Build & in-place install (`1BF017CA...`) | PASS (`adb install -r`, `firstInstallTime` preserved). |
| Phase 26 | Physical validation | **FAIL (pre-existing defect found):** Search overlay crashed with `IllegalStateException: ViewTreeLifecycleOwner not found` at `MainActivity.kt:1587` (evidence preserved in `scratch/p26/`). |
| Phase 27 | `MainActivity.kt` (`ComponentActivity` migration) | Changed `MainActivity` superclass `Activity` → `ComponentActivity` with narrow `@SuppressLint("RestrictedApi")` on `dispatchKeyEvent`; `128/128` JVM tests PASS, debug/release Kotlin compile PASS. |
| Phase 28 | Independent migration audit | PASS (no Critical/High/Medium findings). |
| Phase 29 | Fresh release-signed APK build | PASS — `tv/build/outputs/apk/release/tv-release.apk`, `10,066,214` B, SHA-256 `CE3612683B76120C5B4B3940FF63ADD7E057F857D156BBABC4C6EB26DE4675DA`, cert `0a3a1dd6...`, DEX superclass verified as `androidx.activity.a` (`ComponentActivity`). |
| Phase 30 | Controlled in-place install | PASS (`adb install -r`, `firstInstallTime` `2026-12-29 19:46:46` preserved). |
| Phase 31 | TCL physical validation (`scratch/p31/`) | **PASS** — Search `5/5` cycles PASS, Ambient `1/1` cycle PASS, `0` crashes, `0` ANRs, `0` missing `ViewTree` owner exceptions, PID `6652` continuous, data & default HOME preserved. |
| Phase 32 | Final pre-commit audit | PASS (`AUDIT PASS — READY FOR LOCAL COMMIT AUTHORIZATION`). |
| Phase 33 | Local commit `259ff1f15b769628085c618bf794672f4118f9af` | `Fix Compose overlay lifecycle and launcher feedback` (exact 3 files, `+52/-8`). |
| Phase 34–35 | Remote preflight & initial push | `git push -u origin development/v1.3.0` PASS; local & remote synchronized (`0 / 0`). |

**Artifact distinction:**
- **Official `v1.2.0` published APK:** `releases/v1.2.0/published-v1.2.0/DIYTVOS-v1.2.0-release.apk` (`EB7133B1B884252F80B5C7C74D18F14749252203B17B924E86E7324466B7F098`).
- **v1.3.0 development test APK (installed on TCL):** `tv/build/outputs/apk/release/tv-release.apk` (`CE3612683B76120C5B4B3940FF63ADD7E057F857D156BBABC4C6EB26DE4675DA`). Not published and not copied into `releases/v1.2.0/`.

---

## 7. Known Limitations & Outstanding Validation

These items are **unverified or deferred** — not claimed as PASS and not assumed broken:

1. **Search already-open update path:** `showComposeHome()` reuse when already open was not triggered separately from the top-bar UI in Phase 31.
2. **Ambient Mode repeat count:** Physically tested for **1** open/dismiss cycle in Phase 31 (not 2).
3. **Default-home prompt & DH-01 failure Toast:** Not naturally observed on device during Phase 31 (prompt state not reset; Settings not altered).
4. **Private app data contents:** Individual SharedPreferences/databases inside `/data/user/0/com.example.diytvos` were not directly inspected during install checks.
5. **Update Center live download/install handoff (`R-02`) & concurrent check during active download (`UPD-01`):** Source-reviewed and unit-guarded, not fully physically exercised against a live update download.
6. **USB SAF picker cancellation/delay (`R-03`) & full backup round-trip:** Requires physical USB storage attached to TCL.
7. **Multi-row scaled dock (`R-01`):** Unit-tested (`ControlCenterGeometryTest.kt`), not physically verified across 2/3-row scaled dock configurations.
8. **API 33+ predictive Back runtime:** Statically audited; no physical API 33+ device test recorded in this cycle.
9. **Compiler/lint informational notes:** `MainActivity.onRequestPermissionsResult` emits a deprecation warning under `ComponentActivity`; `SceneStubs.kt` emits shadowed-extension warnings; `ControlPanelOverlay.kt` keeps `@SuppressLint("StaticFieldLeak")`; `Toast.LENGTH_SHORT` (~2 s) is brief for the 15-word DH-01 message.

---

## 8. Technical Constraints

Verified from `tv/build.gradle.kts` and `gradle/libs.versions.toml`:

- **AGP / Kotlin:** AGP `9.5.3`, Kotlin `2.2.10`, Compose compiler plugin (`kotlin.compose`), Compose BOM `2026.02.01`.
- **Android SDK:** `minSdk = 28`, `targetSdk = 37`, `compileSdk = 37`.
- **Java compatibility:** `JavaVersion.VERSION_11` (source & target).
- **Key AndroidX versions:** `core-ktx:1.10.1`, `lifecycle-runtime-ktx:2.6.1`, `activity-compose:1.8.0`, `appcompat:1.6.1`, `tv-foundation:1.0.0-alpha07`, `tv-material:1.0.0-alpha07`.
- **Release R8 configuration:**
  ```kotlin
  optimization {
      enable = true
      packageScope = setOf("androidx.**", "kotlinx.**")
  }
  ```
  *Critical Android 9 constraint:* Do **not** re-add `"kotlin.**"` to `packageScope` — doing so caused the Android 9 startup `IllegalAccessError` / `NoClassDefFoundError` fixed in `84227ad`.
- **Signing:** Release signing reads `keystore.properties` / `local.properties` / environment variables; expected release certificate SHA-256 is `0a3a1dd6ff5cba2cfdf7d1a85b9c0c1c4b7a8e0a882c07c0a381a24968ea4d30`.
- **Hardware limits:** ~1.4 GB RAM, `1280×720 @ 213 dpi`, ARMv7, limited `/data` space (~971 MB free on target TV).

---

## 9. Development Rules

1. Preserve official published releases and immutable Git tags (`v1.2.0` → `84227ad`).
2. Avoid destructive uninstalls, `pm clear`, or data wipes on the target TCL TV.
3. Always prefer signature-matched in-place updates (`adb install -r`).
4. Preserve user preferences, dock configuration, and external backups.
5. Work in strict, scoped phases with independent read-only audits before sensitive changes or commits.
6. Keep implementation, testing, commit, push, build, install, and release authorizations separate.
7. Preserve all historical root Markdown reports and `releases/v1.2.0/` artifacts.
8. Optimize every change for low-RAM, 720p, Android 9 / API 28 hardware.

---

## 10. Current Development State

- **Current branch:** `development/v1.3.0`
- **Current HEAD:** `259ff1f15b769628085c618bf794672f4118f9af` (synchronized with `origin/development/v1.3.0`)
- **Last completed phase:** Phase 35 — Initial GitHub Development Branch Push (this document is Phase 36).
- **Completed in v1.3.0 so far:** Maintenance integration (`832b822`, `8bcd4e3`, `a94fbc4`), DH-01 Settings fallback feedback, DH-04 geometry boundary tests, Phase 27 `ComponentActivity` migration fixing the Search/Ambient `ViewTreeLifecycleOwner` crash, fresh release build, TCL physical validation, local commit, and GitHub push.
- **Outstanding:** Section 7 validation items, version bump decision (`1.2.0`/`4` → `1.3.0`/`5` when authorized), and future roadmap planning ([DIYTVOS_PRODUCT_ROADMAP.md](DIYTVOS_PRODUCT_ROADMAP.md)).
- **Next implementation phase authorized?** **No** — awaiting separate authorization.
