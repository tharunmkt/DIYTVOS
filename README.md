# DIYTVOS — Professional Android TV Launcher

[![Android 9+](https://img.shields.io/badge/Android-9.0%2B%20(API%2028)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Architecture](https://img.shields.io/badge/Architecture-ARMv7%20(armeabi--v7a)-blue?style=for-the-badge)](https://developer.android.com/ndk/guides/abis)
[![License](https://img.shields.io/badge/License-MIT-green?style=for-the-badge)](LICENSE)
[![Build Status](https://img.shields.io/badge/Build-Passing-brightgreen?style=for-the-badge)](https://github.com/tharunmkt/DIYTVOS)

**DIYTVOS** is a premium, fast, highly customizable Android TV launcher designed for a 10-foot television experience. Inspired by modern tvOS visual quality, DIYTVOS combines smart home controls, a native voice assistant, system intelligence diagnostics, a built-in update center, and an entertainment dashboard into a lightweight, responsive interface optimized for Android TV hardware.

---

## 🌟 Key Features

- 📺 **Home Dashboard & Smart Widgets**: Live widgets for Weather, Prayer times, Football scores, Cricket, News, Notes, Calendar, and Upcoming Releases.
- 🎛️ **Liquid Glass Dock**: Multi-row customizable dock (1, 2, or 3 rows) with smooth focus scaling and application management.
- 🎙️ **Native Voice Assistant**: Natural language spoken control for launching applications, searching movies, toggling settings, and triggering automation scenes without third-party heavy dependencies.
- 🏠 **Smart Home Hub & Local Discovery**: Auto-discover local SSDP/UPnP devices, manage smart lights/plugs, view RTSP/HTTP IP camera streams, and execute one-click scenes (*Movie Night*, *Sleep Mode*, *Gaming Mode*, *Good Morning*).
- 📊 **System Intelligence Module**: Deep system diagnostics, storage analysis, memory monitor, network diagnostics, and diagnostic report generator.
- 🚀 **Built-in Update Center**: Directly connected to GitHub Releases API (`https://api.github.com/repos/tharunmkt/DIYTVOS/releases`) for seamless APK download, validation, and update installation.
- 🎨 **Personalization Engine**: Customize wallpaper sources (Reddit / Custom slots), color themes, app icon overrides, and launcher profiles.
- 📽️ **Presentation Engine**: Embedded web server on port `8080` for remote slide presentation management and digital signage.

---

## 📱 Hardware & Compatibility

- **Target Device**: TCL Android TV / UnionTV & all Android TV devices
- **Minimum Android Version**: Android 9.0 (API level 28+)
- **CPU Architecture**: ARMv7 (`armeabi-v7a`), ARM64 (`arm64-v8a`), x86
- **Memory Optimization**: Operates smoothly within 1.4 GB RAM constraints with 0 aggressive background polling.

---

## 🚀 Quick Installation Guide

### Option 1: Sideload APK via USB / File Commander
1. Download the latest published release `.apk` (latest published GitHub release: `v1.4.0`, `DIYTVOS-v1.4.0-release.apk`) from [DIYTVOS GitHub Releases](https://github.com/tharunmkt/DIYTVOS/releases). *(Note: `v1.5.0` / `DIYTVOS-v1.5.0-release.apk` is currently prepared locally and not yet published on GitHub Releases.)*
2. Copy the APK to a USB flash drive and insert it into your Android TV.
3. Open a File Manager on your TV, select the APK, and install in place.

### Option 2: Installation via ADB
```bash
adb connect <your-tv-ip-address>:5555
adb install -r DIYTVOS-v1.5.0-release.apk
```
*(Use `DIYTVOS-v1.4.0-release.apk` when installing from the latest published GitHub Release until `v1.5.0` is published.)*

### Setting DIYTVOS as Default Launcher
1. Open **DIYTVOS Control Center** (Gear icon on home screen).
2. Navigate to **System Intelligence** or **Settings**.
3. Press **Home** button on your remote — select **DIYTVOS** and choose **Always**.

---

## 🕹️ Remote Control Navigation

DIYTVOS is 100% remote-control friendly:
- **D-Pad Directional Keys (Up / Down / Left / Right)**: Smooth focus navigation across cards and menus.
- **Center OK / Select Button**: Launch application, select menu item, or trigger action.
- **Long-Press OK**: Open application options menu (rename, change icon, hide, app details).
- **Back Button**: Close overlay/dialog or return to home dashboard.
- **Search Key / Mic Icon**: Trigger Voice Assistant listening overlay.

---

## 📁 Repository & Documentation Directory

Detailed documentation is available in the `docs/` directory:

- 📖 [Installation Guide](docs/INSTALLATION.md)
- ⚙️ [Feature Overview](docs/FEATURES.md)
- 🎮 [Remote Control Navigation Guide](docs/REMOTE_CONTROL.md)
- 🎛️ [Settings & Customization Guide](docs/SETTINGS.md)
- 🚀 [Update Center Guide](docs/UPDATE_CENTER.md)
- 🛠️ [Troubleshooting Guide](docs/TROUBLESHOOTING.md)
- 🔒 [Privacy & Permissions Disclosure](docs/PRIVACY.md)
- 📐 [Device Compatibility](docs/COMPATIBILITY.md)
- 📦 [Release Process](docs/RELEASE_PROCESS.md)

---

## 📜 License & Governance

- Project License: [MIT License](LICENSE)
- Third-Party Notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- Contributing Guidelines: [CONTRIBUTING.md](CONTRIBUTING.md)
- Security Policy: [SECURITY.md](SECURITY.md)

---

## 👤 Credits & Author

Developed and maintained by **[tharunmkt](https://github.com/tharunmkt)**.  
GitHub Repository: [https://github.com/tharunmkt/DIYTVOS](https://github.com/tharunmkt/DIYTVOS)
