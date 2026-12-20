# DIYTVOS Plugin Manifest Specification

Every DIYTVOS extension requires a JSON-formatted manifest file.

---

## 📄 Manifest JSON Format

```json
{
  "id": "extension_unique_id",
  "name": "Human Readable Extension Name",
  "version": "1.0.0",
  "minLauncherApi": 2.0,
  "category": "WIDGET",
  "developer": "Developer Name / Community",
  "description": "Short description of what the extension provides.",
  "capabilities": [
    "DASHBOARD_WIDGET",
    "NETWORK_ACCESS"
  ]
}
```

---

## 🔑 Property Definitions

- **id** (*String*): Unique reverse-domain or snake_case identifier (e.g., `com.example.world_clock`).
- **name** (*String*): Display name shown in Extension Manager.
- **version** (*String*): Extension semver version (e.g. `1.0.0`).
- **minLauncherApi** (*Double*): Minimum required DIYTVOS API version (e.g. `2.0`).
- **category** (*String*): One of `WIDGET`, `THEME`, `CONTENT`, `SMART_HOME`, `UTILITY`.
- **capabilities** (*Array of Strings*): Declared permissions needed by the extension.
