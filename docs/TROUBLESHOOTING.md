# DIYTVOS Troubleshooting Guide

---

## 🛠️ Common Issues & Fixes

### 1. Voice Assistant Not Hearing Commands
- Ensure **Microphone Permission** (`RECORD_AUDIO`) is granted.
- Verify your Android TV remote has a functional microphone or connected USB microphone.

### 2. Smart Home SSDP Devices Not Found
- Ensure TV and smart devices are connected to the same Wi-Fi subnet.
- Try adding IP camera or smart device manually via IP address.

### 3. Unknown Apps Installation Permission Error
- On Android 8.0+, go to `Settings -> Apps -> Special App Access -> Install Unknown Apps` and allow **DIYTVOS**.

### 4. Bluetooth Settings Not Opening
- DIYTVOS incorporates fallbacks for Leanback TV Bluetooth settings (`com.android.tv.settings.connectivity.BluetoothPairingDetailActivity`).
