# DIYTVOS Backup Manifest Schema (v1.0)

This document specifies the versioned JSON backup format used by DIYTVOS.

---

## 📄 Manifest & Backup Format

```json
{
  "manifest": {
    "id": "backup_1772320000000",
    "timestamp": 1772320000000,
    "dateString": "Manual Backup (2026-03-01 10:00)",
    "versionName": "1.0.0",
    "deviceModel": "TCL UnionTV",
    "schemaVersion": 1,
    "categories": ["layout", "dock", "themes", "widgets", "smart_home", "plugins"]
  },
  "preferences": {
    "diytvos_prefs": {
      "dock_rows": 2,
      "theme_mode": "Dark Slate"
    },
    "home_dashboard_prefs": {
      "enabled": true,
      "widget_weather": true
    },
    "diytvos_profiles": {
      "active_profile": "Default Profile"
    }
  }
}
```
