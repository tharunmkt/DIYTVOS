# DIYTVOS Changelog

All notable changes to the **DIYTVOS** Android TV Launcher project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [1.4.0] - 2026-12-31

### Added
- **Dashboard Widget Controls**: Added the four missing widget toggles (`Top Media`, `Now in Cinemas`, `Calendar`, `Cleanup`) in Control Center.
- **Regression Test Coverage**: Added `8` `BackupCodec` regression tests and `24` pure-JVM `UpdateCenterEngineTest` tests (total `160/160` passing in Phase 135.3).

### Fixed
- **LiquidGlass Rendering**: Restored real `MainActivity.LiquidGlass` rendering across dashboard widgets, `SceneHome` sheets, top bar, bottom dock, and active watch cards, and removed the obsolete no-op stub.
- **Modal Backdrop & Focus**: Improved Prayer Times backdrop and shared modal glass opacity (`0xF2`, ~95%), reducing underlying dashboard text visibility (minor residual backdrop bleed remains a documented visual-polish limitation); restored initial D-pad focus in native glass dialogs and Presentation Settings, and preserved toggle focus across reload repopulation.
- **Prayer Fetch Gating**: Gated automatic Prayer Times fetching behind dashboard/widget preferences.
- **Update Center Hardening**: Enforced deterministic ARMv7-first APK asset selection with delimited `tv` token matching (`UC-01`/`UC-01a`), `AtomicBoolean` download concurrency guarding (`UC-02`), SemVer prerelease comparison (`UC-03`), case-insensitive redirect handling (`UC-06`), internal downloads cleanup fallback (`UC-09`), `1500ms` monotonic install-action debounce (`UC-05`), and shared-monitor cleanup/download serialization (`UC-09a`).

### Changed
- Updated TV release metadata to `versionName = "1.4.0"` and `versionCode = 6`.

---

## [1.0.0] - 2026-03-01

### Added
- **Product Identity & Branding**: Added native **About DIYTVOS** screen displaying version information (`v1.0.0`), developer attribution (`tharunmkt`), and official GitHub links.
- **Update Center Engine**: Built official Update Center connected to GitHub Releases API (`https://api.github.com/repos/tharunmkt/DIYTVOS/releases`), featuring version parsing, APK download progress, package validation, signature check, and FileProvider installation integration.
- **System Intelligence Module**: Added hardware overview, storage intelligence, memory & performance monitoring, network diagnostics, and privacy-conscious system diagnostic report generator.
- **Smart Home Ecosystem**: Added local SSDP/UPnP M-SEARCH network device discovery (UDP port 1900), Smart Home Hub, IP camera stream configuration, device power toggles, and pre-configured Automation Scenes (*Movie Night*, *Sleep Mode*, *Good Morning*, *Gaming Mode*).
- **Native Voice Assistant & Natural Language Control**: Built local-first voice assistant with D-pad navigable pulse overlay, speech recognition (`SpeechRecognizer`), text normalization, and intent parsing for launcher navigation, app launching, content search, and device controls.
- **Personalization Engine**: Added 7-category Personalization Hub for Home Dashboard widgets, multi-row dock customization, custom/Reddit wallpaper switcher, color theme engine, custom app icon editor, hidden app management, and launcher profile switcher (`diytvos_profiles`).
- **Smart Entertainment Dashboard & Universal Search**: Integrated TMDB movies & series feeds, Continue Watching rows, genre-based recommendations, and unified D-pad voice/keyboard search.
- **tvOS Visual Refinements**: Applied dark slate glass cards, glowing blue D-pad focus indicators (`1.04x` smooth scaling), rounded button pills, and responsive 10-foot television typography.

---

*For detailed documentation and installation guides, visit [DIYTVOS GitHub Repository](https://github.com/tharunmkt/DIYTVOS).*
