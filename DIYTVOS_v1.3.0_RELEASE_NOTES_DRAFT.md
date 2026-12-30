# DIYTVOS v1.3.0 — Android TV Launcher Release (DRAFT)

> **Status:** **Draft release notes — not yet published.** No `v1.3.0` Git tag or GitHub Release has been created.  
> **Prepared from:** `development/v1.3.0` (`4f0e01152aedcc022558aa988bc0c5770dc86ef9`)  
> **Release baseline:** `v1.2.0` (`84227ade5e382da2c31c9349096c156d3c519432`)

## Version Metadata

- **Application ID:** `com.example.diytvos`
- **Version Name:** `1.3.0`
- **Version Code:** `5`
- **Minimum SDK:** Android 9 (API 28)
- **Target SDK:** API 37
- **Compile SDK:** API 37
- **Supported ABIs:** `arm64-v8a`, `armeabi-v7a` (ARMv7), `x86`, `x86_64`

---

## Overview

DIYTVOS v1.3.0 is a stability, navigation, and reliability update built on top of the official v1.2.0 release. It integrates the verified v1.2.0 maintenance fixes, resolves a crash when opening Compose-hosted overlays (Search and Ambient Mode), improves default-home Settings fallback feedback, adds user feedback for non-launchable applications, and strengthens Control Center layout and Update Center concurrency behavior.

---

## What Changed Since v1.2.0 (`84227ad..4f0e011`)

### User-Facing Improvements
- **Search & App Catalog overlay reliability:** Opening the Search/App Catalog overlay from the top bar no longer crashes on Android TV.
- **Ambient Mode overlay reliability:** Opening and dismissing the Ambient Mode Compose overlay works cleanly with proper lifecycle ownership.
- **Clearer default-home Settings fallback feedback:** When Android Home Settings and System Settings are both unavailable, DIYTVOS displays a clearer message: *"Unable to open Android Settings. Set DIYTVOS as your default launcher from system Settings."*
- **Missing / non-launchable app feedback:** Attempting to launch a package with no Leanback or standard launch intent now clears any launch dim state and shows the localized *"Cannot open …"* message instead of silently doing nothing.

### Stability & Navigation Improvements
- **Search / Compose lifecycle correction (`259ff1f`):** Migrated `MainActivity` from `android.app.Activity` to `androidx.activity.ComponentActivity`, providing native `ViewTreeLifecycleOwner`, `ViewTreeViewModelStoreOwner`, `ViewTreeSavedStateRegistryOwner`, and `ViewTreeOnBackPressedDispatcherOwner` resolution for both `composeCatalogView` (Search/App Catalog) and `composeAmbientView` (Ambient Mode), while preserving API 28–32 `dispatchKeyEvent` and API 33+ `OnBackInvokedCallback` behavior.
- **Control Center & dock reliability (`832b822`, `8bcd4e3`, `a94fbc4`, `259ff1f`):**
  - Enforced dock-aware panel height (`DialogManager.computeControlCenterMaxHeight`) with proper child clipping inside the scroll viewport so tiles do not overlap the launcher dock.
  - Restored reliable D-pad vertical navigation and automatic scrolling.
  - Merged duplicate `setOnFocusChangeListener` assignments so rounded focus borders, colors, and scale animations stay consistent (`F-01`).
  - Made sub-settings dialog sizing density-aware (`F-03`).
  - Removed the `dp(200)` clamp floor in `computeControlCenterMaxHeight` (`R-01`) and added zero/negative and `fallbackMaxH` boundary tests (`DH-04`).
  - Removed an unused shadowed executor extension (`F-05`).
- **Default-home feedback safety (`259ff1f`):** Preserved `ACTION_HOME_SETTINGS` → `ACTION_SETTINGS` fallback ordering with `FLAG_ACTIVITY_NEW_TASK`, narrow `ActivityNotFoundException`/`SecurityException` handling, defensive `applicationContext ?: context` selection, and main-thread `Looper`/`Handler` Toast dispatch.
- **Missing-app launch feedback (`4f0e011`):** Added an explicit `else` branch in `MainActivity.launchPackageDirect()` matching the existing `ActivityNotFoundException` and `SecurityException` handlers (`clearLaunchDim()` + `R.string.message_cannot_open_app` with `label ?: packageName`).
- **Update Center concurrency & deduplication (`8bcd4e3`, `a94fbc4`):**
  - Prevented duplicate dynamic action buttons and rewired focus cleanly (`F-02`).
  - Added generation/tag/URL guards so repeated update checks cannot invalidate an active download or expose a stale Install action (`UPD-01`).

### Documentation Added on Branch (`7ea0ff5`)
- `DIYTVOS_v1.3.0_DEVELOPMENT_CHECKPOINT.md`
- `DIYTVOS_PRODUCT_ROADMAP.md`
- `PREFERENCE_OWNERSHIP_REFERENCE.md` (`8bcd4e3`)

---

## Testing & Validation Summary

- **Automated JVM tests:** `11` suites, `128` tests, `0` failures, `0` errors, `0` skipped.
- **Target hardware tested:** TCL / UnionTV — Android 9 (API 28), ARMv7 (`armeabi-v7a`), `1280×720 @ 213 dpi`, ~1.4 GB RAM.
- **Physical validation highlights (on `development/v1.3.0` builds prior to this version bump):**
  - Phase 31 (`259ff1f` build): Search overlay `5/5` open/navigate/Back-dismiss cycles PASS; Ambient Mode `1/1` open/dismiss cycle PASS; `0` crashes, `0` ANRs, `0` missing `ViewTree` owner exceptions.
  - Phase 46 (`4f0e011` build): In-place `adb install -r` update PASS, normal app launch (`Prime Video`) & return PASS, Control Center recovery/D-pad/zero stale launch dim PASS, `0` crashes, `0` ANRs, `firstInstallTime` (`2026-12-29 19:46:46`) and default HOME preserved.
- **Note:** A release-candidate APK with `versionCode 5` / `versionName 1.3.0` has **not yet been built or installed**.

---

## Target Platform & Compatibility

- **Minimum OS:** Android 9 (API 28) — includes the AGP 9 R8 compatibility safeguard keeping `"kotlin.**"` out of `optimization.packageScope` (`setOf("androidx.**", "kotlinx.**")`).
- **ABIs:** Universal APK packaging `arm64-v8a`, `armeabi-v7a` (ARMv7), `x86`, and `x86_64`.

---

## Known Limitations & Validation Disclosures

- **Update Center (`R-02`):** Source hardening and UI validation are complete. Full live download/install handoff and active-download concurrency testing remain pending a safe test manifest, release-signed test APK, and hosting endpoint.
- **Backup & restore (`R-03`):** Backup codec/checksum implementation and 48 JVM tests are complete. Physical USB backup/restore round-trip and USB SAF picker cancel/delay testing remain pending attached USB storage on the TCL TV.
- **Default-home prompt & DH-01 feedback:** Source implementation and 12 JVM state tests exist. Natural physical observation of all prompt states and the Settings-unavailable failure Toast remains incomplete.
- **Missing-app launch Toast (`4f0e011`):** Source implementation, commit, and independent audit are complete, and normal app launch/recovery passed on TCL. Exact runtime observation of the null-intent Toast remains unverified because no safe non-launchable package trigger was available without modifying installed packages.
- **API 33+ predictive Back:** Source API gating and JVM tests are in place; runtime predictive Back gesture validation on an API 33+ device/emulator remains pending.
- **Multi-row & scaled dock (`R-01`):** Geometry unit tests and single-row TCL validation exist; physical two-row and three-row scaled dock validation remains pending.
- **Ambient Mode & Search reuse:** Ambient Mode was physically exercised for one cycle in Phase 31 (not repeated), and Search's already-open update path was not separately triggered from the top-bar UI.

---

## Installation & Data-Preservation Note

To preserve existing launcher preferences, pinned apps, and app data, upgrade an existing release-signed DIYTVOS installation **in place** using the matching release signing certificate (`adb install -r`). Do not uninstall or clear app data unless intentionally resetting the launcher.
