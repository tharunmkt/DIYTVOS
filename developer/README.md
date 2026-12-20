# DIYTVOS 2.0 Extension & Plugin Developer SDK

Welcome to the **DIYTVOS 2.0 Extension Platform**.

DIYTVOS 2.0 introduces a modular, versioned extension architecture that enables developers to build custom widgets, themes, dashboard content feeds, smart home providers, and utility plugins without modifying the core launcher application.

---

## 📁 SDK Structure

```
developer/
├── README.md
├── EXTENSION_API.md
├── PLUGIN_MANIFEST.md
├── WIDGET_DEVELOPMENT.md
├── THEME_DEVELOPMENT.md
└── samples/
    ├── sample-widget.json
    ├── sample-theme.json
    └── sample-content.json
```

---

## 🔒 Security & Safe Execution Model

DIYTVOS extensions run using a capability-based security model:
1. Declarative JSON extension manifests (`.json`) define widgets, themes, and content feeds.
2. Capability permissions (`DASHBOARD_WIDGET`, `CONTENT_PROVIDER`, `THEME_ACCESS`, `SMART_HOME_ACCESS`, `NETWORK_ACCESS`) must be declared in the manifest.
3. Extensions are managed through **DIYTVOS Control Center -> Extension Manager**.
