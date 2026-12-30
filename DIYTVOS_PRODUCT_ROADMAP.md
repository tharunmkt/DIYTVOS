# DIYTVOS — Product Roadmap

**Document Date:** 2026-12-30  
**Current Branch:** `development/v1.3.0` (`259ff1f15b769628085c618bf794672f4118f9af`)  
**Current Snapshot & Verified Evidence:** [DIYTVOS_v1.3.0_DEVELOPMENT_CHECKPOINT.md](DIYTVOS_v1.3.0_DEVELOPMENT_CHECKPOINT.md)

> **Note:** Entries below distinguish **already completed** items (factual) from **proposed** future work (planning only, not yet authorized).

## Priority Definitions

| Priority | Meaning |
|---|---|
| **P0** | Critical reliability, data safety, or release blocker. |
| **P1** | Important daily-use functionality. |
| **P2** | Valuable enhancement. |
| **P3** | Optional polish or experimental feature. |

---

## 1. ESSENTIALS

Core launcher reliability, navigation correctness, data safety, and daily usability on TCL Android 9 / API 28 hardware.

### Completed Essentials (Baseline)
- Home launcher, dock, and dashboard stability (`84227ad`, `832b822`).
- Android 9 R8 Kotlin package-scope compatibility fix (`84227ad`).
- Control Center dock-aware height, clipping, D-pad scrolling, and merged focus styling (`832b822`, `8bcd4e3`, `a94fbc4`).
- Compose overlay `ComponentActivity` lifecycle hosting fixing Search & Ambient `ViewTreeLifecycleOwner` crash (`259ff1f`, Phase 31).
- Default-home Settings fallback with main-thread failure Toast (`259ff1f`).

### Remaining Essential Work (Proposed)
| Feature | Problem It Solves | User Benefit | Priority | Complexity | Hardware Impact | Dependencies | Validation Required | Target Milestone |
|---|---|---|---|---|---|---|---|---|
| **Update Center live download & install validation (`R-02`)** | End-to-end download/install handoff and concurrent check guard not yet physically exercised | Safe, predictable in-app updates without stale Install buttons | **P0** | Low | Low | Test update manifest/APK endpoint | Physical TCL test of active download + repeated check + install handoff | Pre-`v1.3.0` stable |
| **USB SAF backup/restore full round-trip (`R-03`)** | Cancel/delayed picker and full USB restore not yet verified on TCL | Reliable, non-destructive user data recovery | **P0** | Medium | Low | Attached USB drive on TCL | Export, cancel, checksum verify, and restore round-trip on TCL | Pre-`v1.3.0` stable |
| **Version bump & release metadata prep** | Branch is `development/v1.3.0` while Gradle still builds `1.2.0` (`versionCode 4`) | Clean upgrade lineage and release traceability | **P0** | Low | Low | Explicit release authorization | Build, `aapt2` metadata, in-place upgrade over `1.2.0` | `v1.3.0` RC |
| **Multi-row & scaled dock physical check (`R-01`)** | 2/3-row scaled dock clearance only verified in JVM tests | Prevents Control Center overlap under customized docks | **P1** | Low | Low | Existing `ControlCenterGeometryTest.kt` | TCL screenshots with 2-row and scaled dock + Back/scroll | `v1.3.0` RC |
| **Default-home prompt & DH-01 physical observation** | Prompt/Toast path not naturally observed in Phase 31 | Confirms real-device Settings handoff and failure message readability | **P1** | Low | Low | Controlled test state (authorized) | Physical check; consider `Toast.LENGTH_LONG` if too brief | `v1.3.0` RC |
| **Search already-open update & Ambient repeat test** | Only 1 Ambient cycle and top-bar Search launch exercised in Phase 31 | Confirms zero leaks/duplicates on repeated overlay transitions | **P1** | Low | Low | Current `259ff1f` build | 2+ Ambient cycles + already-open Search trigger + logcat check | `v1.3.0` RC |
| **API 33+ predictive Back runtime test** | API 33+ `OnBackInvokedCallback` only statically audited | Ensures smooth migration beyond Android 9 | **P1** | Low | Low | API 33+ TV emulator/device | Back gesture inside Home, Search, Ambient, Control Center | `v1.3.0`–`v1.3.1` |
| **Memory & startup profiling baseline** | TCL has ~1.4 GB RAM and ~971 MB free `/data` | Prevents regressions, jank, and LMK kills | **P1** | Medium | Low (positive) | Perfetto / `dumpsys meminfo` | Cold-start time, RSS after overlay cycles, wake-from-sleep soak | `v1.3.1` |
| **Focus restoration audit across sub-dialogs** | Edge cases in nested dialogs can lose D-pad focus | Consistent remote-only usability | **P1** | Medium | Low | `ControlPanelOverlay.kt`, `DialogManager.kt` | Interactive D-pad sweep across all reachable dialogs | `v1.3.1` |
| **App launch error handling & feedback** | Disabled/missing apps can fail silently or inconsistently | Clear user feedback when an app cannot open | **P1** | Low | Low | `MainActivity.kt`, `SceneStubs.kt` | Test missing/uninstalled pinned app shortcut | `v1.3.1` |
| **Low-RAM `StaticFieldLeak` cleanup (`ControlPanelOverlay`)** | `@SuppressLint("StaticFieldLeak")` remains on overlay | Eliminates risk of retaining destroyed `Activity` | **P2** | Medium | Low (positive) | Careful refactor + audit | Leak/rotation/recreate test on TCL | `v1.4.0` |
| **Data migration & schema-version regression tests** | Future preference/backup changes risk breaking existing TV installs | Safe upgrades without uninstalls | **P1** | Medium | Low | `BackupCodec.kt` | JVM migration tests + in-place upgrade check | `v1.4.0` |
| **Compiler warning cleanup (`onRequestPermissionsResult`, `SceneStubs.kt`)** | Deprecation and shadowed-extension warnings obscure real warnings | Cleaner builds and easier audits | **P2** | Low | Low | `MainActivity.kt`, `SceneStubs.kt` | Clean `:tv:compileReleaseKotlin` + JVM suite | `v1.4.0` |

---

## 2. ADD-ONS

Convenience features that enhance daily use without being mandatory for core launcher operation. All proposals must remain lightweight.

| Feature | Problem It Solves | User Benefit | Priority | Complexity | Hardware Impact | Dependencies | Validation Required | Target Milestone |
|---|---|---|---|---|---|---|---|---|
| **App categories & favorites polish** | 28+ apps are harder to browse in a flat list | Faster app discovery in Search/Catalog | **P2** | Low | Low | `DIYTVOSHomeContent`, `PinnedAppsManager.kt` | D-pad & persistence check on TCL | `v1.4.0` |
| **Richer dock customization (spacing/labels toggle)** | Users want control over dock density on 720p screens | Cleaner personal layout | **P2** | Medium | Low | `Scenes.kt`, `ControlCenterGeometryTest.kt` | Geometry unit tests + 720p visual verification | `v1.4.0` |
| **Configurable Control Center tiles (show/hide/reorder)** | Long scrollable grid exposes rarely used Settings shortcuts | Quicker access to frequent actions | **P2** | Medium | Low | `ControlPanelOverlay.kt` | Persistence, D-pad, and clipping check | `v1.4.0` |
| **Update history & release-notes viewer** | Users only see latest update prompt | Better transparency before installing updates | **P2** | Low | Low | `UpdateCenterEngine.kt` | Offline/online rendering & Back dismissal | `v1.4.0` |
| **Improved backup management UI (list/verify)** | Users cannot inspect existing backups before restoring | Confidence in backup integrity | **P2** | Medium | Low | `BackupCodec.kt`, SAF | Checksum mismatch error handling on USB | `v1.4.0` |
| **Lightweight Ambient Mode clock/info options** | Current Ambient screen shows minimal static clock/date | More useful idle display without heavy graphics | **P2** | Low | Low | `AmbientModeScreenContent` | 10-minute idle RAM/CPU check on TCL | `v1.4.0` |
| **Optional dashboard card toggles (Weather/Sports/Prayer)** | Users may not want every card visible | Cleaner Home and reduced background HTTP calls | **P2** | Low | Low (positive) | `HomeDashboard.kt` | Verify disabled cards stop network fetches | `v1.4.0` |
| **Voice Assistant command reliability polish** | TV microphone behavior varies across remotes | Fewer failed voice actions | **P2** | Medium | Low | `VoiceAssistantEngine.kt` | Test with TV remote mic & denied permission | `v1.5.0` |
| **AI Assistant local intent matching improvements** | Limited natural phrasing recognition | Better offline command routing | **P2** | Low | Low | `AIEngine.kt`, `AIEngineMatchingTest.kt` | Expanded JVM matching tests | `v1.5.0` |
| **Presentation server usability polish** | Setup/pairing friction on LAN | Easier phone-to-TV management | **P2** | Medium | Low | `present/AdminServer.java`, `Pairing.java` | LAN pairing + Back guard verification | `v1.5.0` |
| **Cloud account status & error messaging** | Network/auth failures can be opaque | Clearer recovery steps | **P2** | Medium | Low | `CloudEngine.kt` | Offline/expired-token tests | `v1.5.0` |
| **Basic extension/plugin status diagnostics** | Hard to tell if an extension is healthy | Safer troubleshooting | **P3** | Low | Low | `PluginEngine.kt` | Read-only status rendering | TBD |

---

## 3. CHERRY ON TOP

Optional premium-feeling polish and visual refinements. Must **never** compromise responsiveness or memory headroom on TCL Android 9 / 720p.

| Feature | Problem It Solves | User Benefit | Priority | Complexity | Hardware Impact | Dependencies | Validation Required | Target Milestone |
|---|---|---|---|---|---|---|---|---|
| **Refined lightweight transitions** | Abrupt overlay appear/dismiss feels utilitarian | Smoother tvOS-like feel | **P3** | Low | Low–Medium | Simple alpha/translation animators | Frame-time check on TCL API 28 | `v1.5.0+` |
| **Additional curated 720p themes** | Limited visual personalization | Fresh aesthetics with low memory cost | **P3** | Low | Low | `ui/theme/`, `Scenes.kt` | Contrast & readability check at 720p | `v1.5.0+` |
| **Alternate clock & dashboard layouts** | Single dashboard layout may not suit all rooms | Better living-room readability | **P3** | Medium | Low | `HomeDashboard.kt` | Focus order + clipping verification | `v1.5.0+` |
| **Enhanced low-power Ambient visuals** | Static black screen can feel sparse | Calm idle experience with minimal GPU load | **P3** | Medium | Medium | `AmbientModeScreenContent` | Memory + thermal/idle test on TCL | TBD |
| **Context-aware launcher suggestions** | Static ordering ignores time-of-day habits | Slightly faster access to likely apps | **P3** | Medium | Low | `Suggestions.kt` | Opt-in toggle + offline fallback test | TBD |
| **Lightweight personal profile themes** | Profiles share similar appearance | Visual clarity when switching profiles | **P3** | Low | Low | `Profile.kt`, `Scenes.kt` | Profile switch + persistence check | TBD |

---

## 4. Performance and Product Guardrails

1. Target hardware has **~1.4 GB RAM** — keep resident memory small and release wallpaper/overlay resources promptly.
2. Target display is **1280×720 @ 213 dpi** — design layouts and focus rings for 10-foot legibility at 720p.
3. **Android 9 / API 28** compatibility is mandatory (including keeping `"kotlin.**"` out of AGP 9 `optimization.packageScope`).
4. `/data` free storage is limited — avoid bloated assets and keep old update downloads cleaned up.
5. Prefer lightweight native Android `View`/`Canvas` or small, scoped `ComposeView` overlays.
6. Avoid unnecessary background services and wake locks.
7. Avoid heavy 3D graphics, blur-heavy real-time shaders, or expensive animations.
8. Do **not** require always-on AI or cloud services for launcher startup.
9. Do **not** turn DIYTVOS into a full smart-home platform.
10. Do **not** invest in a full community marketplace unless a clear product case emerges. Note that `CommunityEngine.CATALOG_URL` introduces ongoing remote hosting availability, catalog maintenance, security/trust review, and compatibility/failure-handling responsibilities — any catalog/marketplace expansion must justify that operational cost.
11. Keep native Android Settings integration where practical.
12. Preserve launcher reliability and user data safety as the top priority.

---

## 5. Out of Scope / Deferred

- Full smart-home hub / Matter / Zigbee automation platform.
- On-device generative LLM runtime (infeasible on ~1.4 GB RAM / ARMv7).
- Full third-party app/plugin marketplace infrastructure.
- Heavy 3D/OpenGL wallpaper engines.
- Replacing native Android system Settings screens with custom re-implementations.
- Dropping Android 9 / API 28 or ARMv7 (`armeabi-v7a`) support.

---

## 6. Version Direction (Proposed Milestones)

No tags or releases are created by this roadmap; milestones are planning guidance only.

| Milestone | Theme | Gate Criteria |
|---|---|---|
| **`v1.3.0` (Current Development → RC)** | Stability & validation closure | Complete remaining P0/P1 checks (`R-02`, `R-03`, `R-01`, DH-01 observation, Ambient repeat, Search already-open path), bump `versionName`/`versionCode`, pass release build + in-place TCL validation. |
| **`v1.3.1` (Hardening)** | Performance & navigation polish | Memory/startup baseline, sub-dialog focus sweep, app-launch error feedback, API 33+ predictive Back runtime check. |
| **`v1.4.0` (Daily Usability)** | Lightweight Add-Ons & hygiene | App categories/favorites, configurable Control Center tiles, dashboard card toggles, backup inspection UI, `StaticFieldLeak` cleanup, warning cleanup, migration tests. |
| **`v1.5.0+` (Optional Enhancements)** | Polish & select conveniences | Voice/AI local matching refinements, Presentation pairing polish, subtle transitions, optional themes/clock layouts (only where TCL performance remains unaffected). |
