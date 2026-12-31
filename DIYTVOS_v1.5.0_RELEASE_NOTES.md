# DIYTVOS v1.5.0 — Android TV Launcher Release

> **Status:** Officially published on GitHub Releases: [https://github.com/tharunmkt/DIYTVOS/releases/tag/v1.5.0](https://github.com/tharunmkt/DIYTVOS/releases/tag/v1.5.0)
>
> **Release tag:** `v1.5.0` (`ef788db7e2034a50ab245c14931937167a1e71ba` → `ac17613f7b66613225c23df335d84a16609d0509`)
>
> **Previous release:** `v1.4.0` (`46764247a105a985e78f4fb57144d3ace5d3e7cf`)

## Version Metadata

- **Application ID:** `com.example.diytvos`
- **Version Name:** `1.5.0`
- **Version Code:** `7`
- **Minimum SDK:** Android 9 (API 28)
- **Target SDK:** API 37
- **Compile SDK:** API 37
- **Supported ABIs:** `arm64-v8a`, `armeabi-v7a` (ARMv7), `x86`, `x86_64`

---

## Overview

DIYTVOS v1.5.0 focuses on **Update Center reliability, user-facing download cancellation, Android 9 signing compatibility, and D-pad focus polish**. It builds cleanly on top of `v1.4.0` while preserving all existing security invariants, signing continuity, and user data compatibility for safe in-place upgrades.

---

## Main Improvements Since v1.4.0

- **User-Facing Download Cancellation:** In-place `Cancel Download` / `Cancelling...` action switching inside Update Center so users can deliberately cancel active APK downloads and return to a clean retryable state.
- **More Reliable Cancellation Handling (`UC-04`):** Operation-scoped `CancellableDisconnectHandle` dispatches `HttpURLConnection.disconnect()` off-thread to interrupt blocking HTTP operations promptly.
- **Cancellation-Aware Cleanup & Promotion:** Post-EOF cancellation checks before archive/certificate validation and immediately before atomic `.part`/`.old` promotion inside `promoteDownloadedPartFile()`, preventing corrupted or unintended replacements.
- **Improved Concurrency Protection (`UC-02a`):** Synchronized `isDownloadInProgress()` predicate under `downloadStateLock` paired with the existing `1500 ms` monotonic install-action debounce.
- **Android 9 / API 28 Signing Compatibility (`UC-CERT-API28`):** Strict API 28-only `GET_SIGNATURES` fallback for archive APKs while retaining strict modern `GET_SIGNING_CERTIFICATES` verification on API 29+.
- **Cancel UI Label & Focus Restoration (`UC-FOCUS-01`, `UC-CANCEL-LABEL-01`, `UC-CANCEL-FOCUS-01`):** Recursive vertical D-pad focus wiring (`wireVerticalFocus()`), immediate active-job label detection for `CoroutineStart.LAZY` jobs (`!it.isCompleted && !it.isCancelled`), and dialog-scoped focus restoration after cancellation cleanup.

---

## Security & Reliability Invariants

- Six-host HTTPS allowlist (`EXACT_APPROVED_HOSTS`), rejecting embedded userinfo and non-443 ports.
- Per-hop redirect validation with a maximum of `5` redirects.
- `50 MB` APK size cap (`MAX_APK_SIZE_BYTES`).
- Exact single-signer SHA-256 certificate pin (`0a3a1dd6ff5cba2cfdf7d1a85b9c0c1c4b7a8e0a882c07c0a381a24968ea4d30`).
- API 28-only legacy `GET_SIGNATURES` fallback; strict modern verification on API 29+.
- Atomic `.part`/`.old` file promotion with backup restoration on failure.
- Cancellation checks before archive validation and final file promotion.
- Download state locking and concurrency guard (`downloadStateLock`).
- `1500 ms` monotonic install-action debounce.

---

## Testing & Validation Evidence

- **Automated JVM Tests (historical Phases 15/17/18):** `170 / 170` passed (`:tv` `13` suites / `169` tests including `UpdateCenterEngineTest` `33/33`; `:mobile` `1` suite / `1` test).
- **Release APK Static Verification (Phase 23):** Verified `com.example.diytvos`, `versionName=1.5.0`, `versionCode=7`, `minSdk=28`, `targetSdk=37`, `armeabi-v7a` ABI, `apksigner` v2 verification, single RSA-2048 signer matching the exact certificate pin, and dual-verified SHA-256.
- **Physical TCL UnionTV Validation (Phase 24, Android 9 / API 28, ARMv7, `1280×720 @ 213 dpi`):**
  - Clean in-place `adb install -r`; on-device `base.apk` SHA-256 matched the verified candidate byte-for-byte.
  - UID (`10076`), `firstInstallTime` (`2026-12-29 19:46:46`), default HOME, widgets, dock icons, and Update Center preferences preserved.
  - Core launcher, D-pad navigation, Control Center, and Update Center operated cleanly (`Installed Version: 1.5.0 (Build 7)`, `Update Status: Up to Date` vs `v1.4.0`).
  - Immediate `Cancel Download` switch, full download checksum verification (exact `v1.4.0` SHA-256, zero `.part`/`.old` remnants), and install-ready UI passed (`Install Downloaded Update` not pressed).
  - Zero crashes, zero ANRs, zero certificate/install errors (`PID=25985`, `62142` KB PSS, `888M` free on `/data`).

---

## Known Limitations

1. **Mid-flight cancellation before EOF & Back dismissal during active download:** Passed in earlier Phase 12/16 TCL validation, but were **not exercised** again during the fast Wi-Fi Phase 24 run.
2. **Sibling-dialog focus preservation during mid-cleanup (`LIM-FOCUS-PRESERVE`):** **Not exercised** on-device.
3. **Reopening Update Center during an active download (`LIM-REOPEN-UI`):** **Not exercised** on-device.
4. **Duplicated release title (`UC-TITLE-01`):** `Latest Release: v1.4.0 (v1.4.0)` remains as a low-severity P3 cosmetic issue.

---

## Installation Instructions (Android TV)

> Intended for Android TV devices running **Android 9 (API 28) or higher**.
> Upgrade in place (`-r`) to preserve existing preferences and user data.

```bash
adb connect <your-tv-ip-address>:5555
adb install -r DIYTVOS-v1.5.0-release.apk
```

Verify checksum before installing:
```bash
sha256sum -c SHA256SUMS.txt
```

---

## Artifact Information

- **Official APK filename:** `DIYTVOS-v1.5.0-release.apk`
- **File size:** `10,098,982` bytes
- **SHA-256:** `6CE9F56D4916D1A246E01D9B674106C69D85F489E8975A4AF06370EA85E15D9C`
- **Signing certificate SHA-256:** `0a3a1dd6ff5cba2cfdf7d1a85b9c0c1c4b7a8e0a882c07c0a381a24968ea4d30`
- **Publication status:** Officially published on GitHub Releases: [https://github.com/tharunmkt/DIYTVOS/releases/tag/v1.5.0](https://github.com/tharunmkt/DIYTVOS/releases/tag/v1.5.0) (`published_at`: `2026-12-31T16:47:48Z`).
