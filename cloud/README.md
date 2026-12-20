# DIYTVOS Cloud & Account Ecosystem

Welcome to the **DIYTVOS Cloud & Account Ecosystem** documentation.

DIYTVOS features an **offline-first cloud architecture**: all core launcher features (Home Dashboard, Smart Home, Presentation, Voice Controls, Widgets) operate 100% locally on Android TV hardware without cloud dependencies.

When cloud services are enabled, users can back up launcher configurations, sync dock/layout/theme preferences across TV devices, and manage personal extension libraries.

---

## 📁 Directory Overview

```
cloud/
├── README.md
├── BACKUP_SCHEMA.md
├── CLOUD_ARCHITECTURE.md
└── BACKEND_SETUP_GUIDE.md
```

---

## 🔒 Security & Privacy Commitments

1. **Strictly Optional**: Cloud account registration and backup syncing are entirely optional.
2. **Offline-First Guarantee**: DIYTVOS never blocks startup or launcher functionality when offline.
3. **No Private Secrets Uploaded**: Authentication tokens, Wi-Fi passwords, and private camera credentials are excluded from backups.
