package com.example.diytvos

import android.content.Context
import android.util.Log

object RoutinesEngine {

    private const val TAG = "DIYTVOS_Routines"

    data class TvRoutine(
        val id: String,
        val name: String,
        val iconGlyph: String,
        val description: String,
        val targetPreset: AdaptiveLayoutEngine.LayoutPreset,
        val targetTheme: AdaptiveLayoutEngine.ThemePreset,
        val smartHomeSceneId: String? = null,
        val targetAppPkg: String? = null
    )

    fun getRoutines(): List<TvRoutine> {
        return listOf(
            TvRoutine("routine_morning", "Start My Day", "🌅", "Sets Info-Rich layout, bright theme, and refreshes dashboard widgets", AdaptiveLayoutEngine.LayoutPreset.INFO_RICH, AdaptiveLayoutEngine.ThemePreset.DIYTVOS_DEFAULT, "scene_morning", null),
            TvRoutine("routine_movie", "Movie Night", "🎬", "Sets Cinematic layout, Cinema theme, dims lights & opens Media Hub", AdaptiveLayoutEngine.LayoutPreset.CINEMATIC, AdaptiveLayoutEngine.ThemePreset.CINEMA, "scene_movie", null),
            TvRoutine("routine_gaming", "Gaming Session", "🎮", "Sets Classic layout, Midnight theme, and gaming ambient lights", AdaptiveLayoutEngine.LayoutPreset.CLASSIC, AdaptiveLayoutEngine.ThemePreset.MIDNIGHT, "scene_gaming", null),
            TvRoutine("routine_focus", "Focus Mode", "🎯", "Sets Minimal layout, Glass theme, and hides non-essential cards", AdaptiveLayoutEngine.LayoutPreset.MINIMAL, AdaptiveLayoutEngine.ThemePreset.GLASS, null, null),
            TvRoutine("routine_night", "Night Mode", "🌙", "Sets Minimal layout, High Contrast / Obsidian theme, turns off plugs", AdaptiveLayoutEngine.LayoutPreset.MINIMAL, AdaptiveLayoutEngine.ThemePreset.HIGH_CONTRAST, "scene_sleep", null)
        )
    }

    fun executeRoutine(host: MainActivity, routineId: String): String {
        val routine = getRoutines().find { it.id == routineId } ?: return "Routine not found"

        // 1. Apply Layout & Theme
        AdaptiveLayoutEngine.setActivePreset(host, routine.targetPreset)
        AdaptiveLayoutEngine.setActiveTheme(host, routine.targetTheme)

        // 2. Execute Smart Home Scene if configured
        if (!routine.smartHomeSceneId.isNullOrEmpty()) {
            try {
                SmartHomeEngine.load(host)
                SmartHomeEngine.executeScene(host, routine.smartHomeSceneId)
            } catch (e: Exception) {
                Log.w(TAG, "Smart home scene execute error: $e")
            }
        }

        // 3. Launch App if configured
        if (!routine.targetAppPkg.isNullOrEmpty()) {
            try {
                host.launchPackageDirect(routine.targetAppPkg, routine.name)
            } catch (_: Exception) {}
        }

        host.reload(null)
        return "Executed ${routine.name} routine"
    }
}
