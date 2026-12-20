# DIYTVOS 4.0 Media Hub Documentation

Welcome to the **DIYTVOS 4.0 Media Hub** documentation.

DIYTVOS 4.0 integrates a unified TV entertainment experience bringing together Live TV & IPTV, Local Media Center, Continue Watching playback history, Music, and External Media Player handoffs into one cohesive television operating system interface.

---

## 📺 Media Hub Sections

1. **Continue Watching & Recently Played**:
   - Tracks recently launched videos, IPTV channels, and local streams with playback history and progress tracking stored in `diytvos_history_prefs`.
2. **Live TV & IPTV Channels**:
   - M3U and M3U8 playlist support with group categorization, channel searching, and legal HTTPS stream playback.
3. **Local Media Center**:
   - Scans local directories (`Movies`, `Downloads`, `Music`) for video (`.mp4`, `.mkv`, `.avi`) and audio (`.mp3`, `.flac`, `.m4a`) files.
4. **External Media Player Handoff (`ExternalPlayerManager`)**:
   - Detects installed third-party media players (VLC for Android, MX Player, Just Player, Kodi, ExoPlayer).
   - Allows users to select their preferred default player or use the system chooser via `Intent.ACTION_VIEW` and `FileProvider`.

---

## 🎙️ Voice Assistant & AI Integration

Users can control the Media Hub using natural spoken commands:
- *"Open media hub"* / *"Show media hub"*
- *"Open live tv"* / *"Show IPTV"*
- *"Open local movies"*
- *"Search for action movies"*
