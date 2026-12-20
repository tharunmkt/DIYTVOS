# DIYTVOS Custom Widget Development Guide

This guide explains how to build custom dashboard widgets for DIYTVOS.

---

## 🧩 Widget Declaration Example

```json
{
  "id": "widget_world_clock",
  "name": "World Clock Widget",
  "version": "1.0.0",
  "minLauncherApi": 2.0,
  "category": "WIDGET",
  "developer": "DIYTVOS Community",
  "description": "Displays multi-timezone clocks on the home dashboard.",
  "capabilities": [
    "DASHBOARD_WIDGET"
  ],
  "widgetConfig": {
    "title": "WORLD CLOCK",
    "icon": "clock",
    "refreshIntervalSec": 60,
    "size": "MEDIUM"
  }
}
```
