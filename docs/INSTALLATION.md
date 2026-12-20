# DIYTVOS Installation & Setup Guide

This guide covers installing and configuring **DIYTVOS** on Android TV devices.

---

## 1. Prerequisites

- Target Device: TCL Android TV, Xiaomi Mi Box/TV Stick, Fire TV, or generic Android TV box.
- Operating System: Android 9.0 (API Level 28) or higher.
- Storage: At least 50 MB of free storage space.

---

## 2. Installation Methods

### Method A: Direct ADB Installation (Recommended for Developers)
1. Enable **Developer Options** on your TV:
   - Go to `Settings -> Device Preferences -> About`.
   - Click `Build` 7 times until developer mode is enabled.
2. Enable **USB Debugging** and **Network Debugging**.
3. Connect via terminal:
   ```bash
   adb connect <TV_IP_ADDRESS>:5555
   adb install -r DIYTVOS-v1.0.0-release.apk
   ```

### Method B: USB Flash Drive Sideload
1. Download the latest release `.apk` from [DIYTVOS Releases](https://github.com/tharunmkt/DIYTVOS/releases).
2. Copy the file to a FAT32/exFAT formatted USB drive.
3. Plug the USB drive into your Android TV.
4. Use a file manager app (e.g. File Commander or AnExplorer) to install `DIYTVOS-v1.0.0-release.apk`.

---

## 3. Setting DIYTVOS as Default Launcher

1. Press the **Home** button on your Android TV remote.
2. A prompt asking "Select a home app" will appear.
3. Highlight **DIYTVOS** and press **Always**.

---

## 4. Updating DIYTVOS

Updates can be installed directly through the built-in **Update Center**:
1. Open DIYTVOS Control Center (Gear icon).
2. Navigate to **Update Center**.
3. Click **Check for Updates**.
4. Click **Download Compatible APK** and then **Install Update**.
