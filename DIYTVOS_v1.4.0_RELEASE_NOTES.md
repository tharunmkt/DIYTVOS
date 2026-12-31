# DIYTVOS v1.4.0 — Android TV Launcher Release

> **Status:** Release notes and local release bundle prepared; `v1.4.0` Git tag and GitHub Release publication are pending separate authorization.
>
> **Prepared from:** `development/v1.4.0` (`3d7601227f33db8c9ae517283f932e9d075e37ab`)
>
> **Release baseline:** `v1.3.0` (`68f043f228332ff0290bdb5fea0831d29b60007d`)

## Version Metadata

- **Application ID:** `com.example.diytvos`
- **Version Name:** `1.4.0`
- **Version Code:** `6`
- **Minimum SDK:** Android 9 (API 28)
- **Target SDK:** API 37
- **Compile SDK:** API 37
- **Supported ABIs:** `arm64-v8a`, `armeabi-v7a` (ARMv7), `x86`, `x86_64`

---

## Overview

DIYTVOS v1.4.0 is a rendering, D-pad navigation, widget control, and Update Center hardening release built on top of `v1.3.0`. It restores true `LiquidGlass` rendering across active dashboard and launcher surfaces, removes the obsolete no-op stub, improves modal backdrop opacity and dialog focus behavior, completes dashboard widget toggles with Prayer Times fetch gating, expands `BackupCodec` regression coverage, and hardens Update Center asset selection, download/cleanup concurrency, and install activation safety.

---

## Main Improvements Since v1.3.0 (`68f043f..3d76012`)

### Visual & Rendering Remediation
- **LiquidGlass rendering restored across active surfaces** (`1b967e9`, `74efe4c`, `c01ef26`, `a436498`, `dc11b55`): Qualified calls to use the real `MainActivity.LiquidGlass` implementation across dashboard widget cards (`createBaseGlassCard`), `SceneHome` overlay sheets, top bar controls, bottom dock, and active watch cards.
- **Obsolete stub removed** (`6e228cc`): Removed the shadowing no-op `LiquidGlass` stub after migrating all active call sites and `ghostWatchCard()`.
- **Modal backdrop & opacity correction** (`4a57846`, `fdee869`, `ea53b3a`): Cleaned up overlay lifecycle handling and improved shared modal glass opacity to `0xF2` (~95%), reducing underlying dashboard text visibility (removing the redundant Prayer Times override). Minor residual backdrop bleed remains a documented visual-polish limitation.

### D-Pad Focus & Navigation
- **Initial modal focus & restoration** (`aceb8fe`, `a77d2a9`, `bda29e9`, `8e970be`): Restored predictable initial D-pad focus inside native glass dialogs and Presentation Settings, and preserved logical toggle focus across `host.reload(null)` repopulation in Home Screen & Widgets and Control Panel dialogs.

### Dashboard Widgets, Data & Tests
- **Dashboard widget toggles & Prayer fetch gating** (`7c736e8`): Added the four missing dashboard widget controls (`Top Media`, `Now in Cinemas`, `Calendar`, `Cleanup`) in Control Center and gated automatic Prayer Times fetching behind dashboard/widget preferences.
- **BackupCodec regression coverage** (`20e89b3`): Added `8` pure-JVM regression tests for `BackupCodec`.

### Update Center Hardening & Release Metadata
- **Asset selection, concurrency, version & redirect hardening** (`0b27f73`):
  - Deterministic APK asset selection prioritizing compatible release ARMv7 builds while excluding incompatible pure ABIs (`x86`, `x86_64`, `arm64-v8a`), non-`.apk`, oversized, or unsafe URLs (`UC-01`).
  - `AtomicBoolean` download concurrency guard with guaranteed `finally` release (`UC-02`).
  - Semantic prerelease version comparison (`UC-03`).
  - Case-insensitive redirect `Location` scheme handling in both API fetch and APK download loops (`UC-06`).
  - Internal `files/downloads` cleanup fallback with canonical-path deduplication (`UC-09`).
- **TV token asset-selection fix** (`a3bbbb0`): Matched `tv` as a delimited token so the `"diytvos"` prefix does not grant TV priority to mobile-named APKs (`UC-01a`).
- **Install debounce & cleanup serialization** (`3d76012`):
  - Added a `1500ms` monotonic `SystemClock.elapsedRealtime()` debounce scoped to the `Install Downloaded Update` action pill (`UC-05`).
  - Serialized cleanup and download guard acquisition/release under a single private monitor (`downloadStateLock`) never held across disk or network I/O (`UC-09a`).
  - Bumped TV release metadata to `versionCode = 6` and `versionName = "1.4.0"`.

---

## Reliability & Compatibility

- **Minimum OS:** Android 9 (API 28)
- **Form factor:** Android TV / Leanback launcher
- **Architecture:** Universal APK including `armeabi-v7a` (ARMv7), `arm64-v8a`, `x86`, and `x86_64`
- **Signing continuity:** Signed with the existing official DIYTVOS release certificate for safe in-place upgrades (`adb install -r`) without losing user data or preferences.

---

## Validation Summary

- **Phase 135.3 — Compilation & JVM unit tests:**
  - `:tv:compileDebugKotlin`, `:mobile:compileDebugKotlin`, and `:tv:testDebugUnitTest` passed.
  - `13` suites, **`160/160` JVM tests passed** (`0` failures, `0` errors, `0` skipped), including `24/24` in `UpdateCenterEngineTest` and `3` deterministic `CountDownLatch`/`AtomicBoolean` concurrency tests.
- **Phase 135.5 — Release APK static verification:**
  - `tv-release.apk` (`10,082,602` bytes) verified for `com.example.diytvos`, `versionName=1.4.0`, `versionCode=6`, `minSdk=28`, `targetSdk=37`, `armeabi-v7a`, `apksigner` v2 verification, and exact signer certificate match.
- **Phase 135.6 — Physical TCL validation (`TCL / UnionTV`, Android 9 / API 28, ARMv7, `1280×720 @ 213 dpi`):**
  - In-place `adb install -r` succeeded; on-device APK SHA-256 matched the verified candidate exactly.
  - UID (`10076`), data directory (`/data/user/0/com.example.diytvos`), `firstInstallTime` (`2026-12-29 19:46:46`), and HOME resolver remained preserved.
  - `MainActivity` launch, D-pad responsiveness, and stability passed with `0` crashes, `0` ANRs, and `0` fatal exceptions.
- **Earlier Phase 125 TCL checks (prior v1.4.0 dev APK):** Ambient Mode passed `3/3` cycles; `Favorite Teams` and `Cricket` initial focus passed; live `2`-row and `3`-row dock navigation and Control Center clearance passed.

---

## Known Limitations & Unexercised Validation

- **Update Center live download/install E2E:** **Not exercised** (no live test release endpoint used).
- **Install button debounce (`UC-05`) physical double-tap:** **Not exercised** (no genuine downloaded update APK present on the TCL TV; verified by code inspection).
- **Cleanup/download physical concurrency (`UC-09a`):** **Not exercised** on device (proven via static analysis and `3` deterministic JVM concurrency tests).
- **USB/SAF backup & restore roundtrip:** **Not exercised** physically on the TCL TV.
- **API 33+ predictive Back:** **Not exercised** (TCL TV runs Android 9 / API 28).
- **Reset Hidden Apps action:** **Not exercised** (zero hidden apps configured on the test device).
- **Prayer fetch HTTP suppression:** Gating logic is implemented; full runtime HTTP-suppression trace was not captured on device.
- **Watch-card visual evidence:** Some visual/backdrop states remain dependent on live media content.
- **Residual modal backdrop bleed:** Shared modal glass opacity was improved to `0xF2` (~95%), reducing underlying dashboard text visibility; minor residual backdrop bleed remains a documented visual-polish limitation.
- **Deferred Update Center polish:** `UC-04` (blocking `connect()`/`read()` cancellation latency bounded by `15s`/`12s` timeouts) and `UC-02a` (API-level stale failure state on concurrent rejection, mitigated in normal UI by `updateDownloadJob?.isActive`).

---

## Installation Instructions (Android TV)

> Intended for Android TV devices running **Android 9 (API 28) or higher**.
>
> **Upgrade in place** to preserve existing preferences, pinned apps, and data — do **not** uninstall or clear app data.

### ADB In-Place Install
```bash
adb connect <your-tv-ip-address>:5555
adb install -r DIYTVOS-v1.4.0-release.apk
```

After the GitHub Release is published, download `DIYTVOS-v1.4.0-release.apk` and `SHA256SUMS.txt` from the official release page and verify the checksum before installing:
```bash
sha256sum -c SHA256SUMS.txt
```

---

## Artifact Information

- **Official APK filename:** `DIYTVOS-v1.4.0-release.apk`
- **File size:** `10,082,602` bytes
- **SHA-256:** `4A332E957CDE49CDA72C6E3F01D5CF7CCB1FA044503DD633A7BCBCE48B5EA638`
- **Signing certificate SHA-256:** `0a3a1dd6ff5cba2cfdf7d1a85b9c0c1c4b7a8e0a882c07c0a381a24968ea4d30`
- **Publication status:** Not yet published (no release download URL assigned yet).
