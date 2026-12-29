# DIYTVOS SharedPreferences Ownership Reference

**Status:** Documentation only (no stores migrated, renamed, or deleted).  
**Baseline:** `832b82245af2cc262c51291a36e89f1c6be8cdd2` (`development/v1.2.0`)

## Canonical Core Stores

| Preference File | Status | Canonical Owner(s) | Notes |
|---|---|---|---|
| `profiles` | **Canonical** | `Profile.kt` (`Profiles.store`) | Profile list, active profile ID, emoji/color metadata |
| `diytvos_profiles` | **Legacy** | `CloudEngine.kt` (`LEGACY_PREFS_PROFILES`) | Retained read-only for backward-compatible backup/restore migration; do not write new keys |
| `settings` | **Canonical** | `Scenes.kt`, `PowerService.kt` | Global launcher look, dock rows/scale, power/caffeine settings |
| `diytvos_prefs` | **Canonical (mixed legacy)** | `AdaptiveLayoutEngine.kt`, `ControlPanelOverlay.kt`, `SmartHomeEngine.kt` | `theme_mode`, layout preset toggles; avoid adding unrelated keys |
| `home_dashboard_prefs` | **Canonical** | `HomeDashboard.kt`, `AdaptiveLayoutEngine.kt`, `ControlPanelOverlay.kt` | Dashboard card visibility, widget layout configuration |

## Feature-Scoped Stores

| Preference File | Owner | Purpose |
|---|---|---|
| `diytvos_update_prefs` | `UpdateCenterEngine.kt` | Auto-check toggle, last check timestamp, cached release JSON |
| `diytvos_cloud_prefs` | `CloudEngine.kt` | Local guest/account metadata, auto-sync flag, last backup timestamp |
| `diytvos_community_prefs` | `CommunityEngine.kt` | Community marketplace cached entries |
| `screensaver` | `MainActivity.kt`, `PowerService.kt` | Idle timeout minutes and screensaver allow flag |
| `app_custom_names` | `MainActivity.kt` | User-assigned custom app labels |
| `pinned_apps` / `PinnedAppsManager.PREFS_NAME` | `PinnedAppsManager.kt` | Shared pinned app keys |
| `notes_calendar` / `NotesCalendarWidgets.PREF` | `NotesCalendarWidgets.kt` | Notes & calendar widget data |
| `suggestions` / `Suggestions.PREFS` | `Suggestions.kt` | Suggestion cache & state |
| `custom_media` / `CustomMedia.PREF_NAME` | `CustomMedia.kt` | Custom wallpaper & SAF URI persistence metadata |
| `media_hub_history` / `media_hub_iptv` | `MediaHubEngine.kt` | Playback history and preferred player |
| `smart_home` / `SmartHomeEngine.PREFS_NAME` | `SmartHomeEngine.kt` | Smart home device list JSON |
| `plugins` / `PluginEngine.PREFS_NAME` | `PluginEngine.kt` | Installed extension metadata JSON |
| `recent_apps` / `RecentAppsOverlay.PREFS_NAME` | `RecentAppsOverlay.kt` | Cleaned-packages tracking |

## Guidelines for Future Changes
1. Always read/write through the owning engine's helper methods rather than duplicating `getSharedPreferences(...)` calls.
2. Never add new keys to legacy `diytvos_profiles`.
3. Update `BackupCodec.kt` schema validation whenever adding or renaming persisted categories.
