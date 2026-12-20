# DIYTVOS Theme Package Development Guide

This guide describes building custom visual theme packages for DIYTVOS.

---

## 🎨 Theme Package Example

```json
{
  "id": "theme_cyberpunk_neon",
  "name": "Cyberpunk Neon 2077 Theme",
  "version": "1.0.0",
  "minLauncherApi": 2.0,
  "category": "THEME",
  "developer": "DIYTVOS Community",
  "description": "Vibrant cyan & magenta neon accents for DIYTVOS.",
  "capabilities": [
    "THEME_ACCESS"
  ],
  "themeColors": {
    "backgroundColor": "#0F172A",
    "accentColor": "#2563EB",
    "surfaceColor": "#1E293B",
    "cardRadiusDp": 14.0
  }
}
```
