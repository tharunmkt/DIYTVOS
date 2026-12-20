# DIYTVOS 5.0 Advanced Ecosystem Expansion

Welcome to the **DIYTVOS 5.0 Advanced Ecosystem Expansion** documentation.

DIYTVOS 5.0 evolves the launcher into an interconnected, fault-tolerant Android TV platform coordinating 11 core subsystems without single points of failure.

---

## ⚡ Ecosystem Architecture & Module Registry

The central `EcosystemEngine.kt` monitors and coordinates 11 integrated modules:

1. **Launcher Core & Home Dashboard**: Primary 10-foot television launcher interface.
2. **Media Hub 4.0 & IPTV**: Live TV, local media center, and external player handoffs.
3. **AI Intelligence 3.0**: Natural language understanding, conversational assistant, and smart suggestions.
4. **Smart Home Engine**: SSDP device discovery, smart lights/plugs, IP cameras, and automation scenes.
5. **Native Voice Assistant**: On-demand SpeechRecognizer voice controls.
6. **System Intelligence**: Hardware, RAM, storage, and network diagnostics.
7. **GitHub Update Center**: Official GitHub Releases API installer.
8. **Extension & Plugin Platform**: Extension API v2.0 runner for custom widgets and themes.
9. **Community Marketplace**: In-app marketplace for verified community extensions.
10. **Presentation Engine**: Digital signage and remote slide presentation web server on port `8080`.
11. **Cloud & Accounts**: Offline-first configuration backup and restore.

---

## 🔔 Notification Center

Collects system notifications from all modules (Update Center, Smart Home, Extension Platform, Cloud Sync, Diagnostics) and presents them in a TV-optimized D-pad navigable overlay.

---

## 🛠️ Developer Mode & Diagnostics

Optional Developer Mode providing:
- Real-time module health and API status inspection.
- Event Bus log buffer (`EcosystemEventBus`).
- Exportable developer diagnostic reports.

---

## 🎙️ Voice & AI Integration

Users can control ecosystem features via natural spoken commands:
- *"Open notification center"* / *"Show notifications"*
- *"Open developer mode"*
- *"Open ecosystem manager"*
