# DIYTVOS Extension API Reference (v2.0)

The **DIYTVOS Extension API** specifies how extensions communicate with the DIYTVOS Android TV launcher.

---

## 📐 API Specification

- **Current API Version**: `2.0`
- **Target OS**: Android 9.0 (API Level 28+)
- **Supported Extension Categories**:
  - `WIDGET`: Custom home dashboard widgets
  - `THEME`: Surface, accent color & UI appearance packages
  - `CONTENT`: Custom media, news, or recommendation feeds
  - `SMART_HOME`: External device discovery & automation integrations
  - `UTILITY`: Launcher shortcuts and utility modules

---

## 🛡️ Capability Permissions

| Capability | Description |
| :--- | :--- |
| `DASHBOARD_WIDGET` | Allows rendering custom widgets on the Home Dashboard. |
| `CONTENT_PROVIDER` | Allows supplying news, media, or recommendation feeds. |
| `THEME_ACCESS` | Allows overriding theme colors, radii, and focus indicators. |
| `SMART_HOME_ACCESS` | Allows registering smart home devices and scenes. |
| `NETWORK_ACCESS` | Allows making external HTTP/HTTPS network requests. |
