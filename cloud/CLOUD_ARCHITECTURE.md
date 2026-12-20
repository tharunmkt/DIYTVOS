# DIYTVOS Cloud Architecture Specification

---

## 🏗️ Provider Abstraction & Modular Components

1. **`CloudEngine.kt`**: Manages schema-versioned local backup creation, manifest parsing, safety recovery backups, and configuration restoration.
2. **Repository Interfaces**: Decouples local backup/restore logic from cloud endpoint implementations (`AccountManager`, `CloudSyncManager`).
3. **Cross-Device Sync & Conflict Resolution**: Excludes hardware-dependent settings (resolution, audio outputs) while synchronizing non-device-specific layout and theme preferences.
