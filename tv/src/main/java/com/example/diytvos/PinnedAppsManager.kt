package com.example.diytvos

import android.content.Context
import org.json.JSONArray

/**
 * Manages up to [MAX_PINNED] user-pinned quick-access applications.
 * Stores ordered package names in the existing `diytvos_prefs` SharedPreferences
 * and resolves metadata against the launcher's already-loaded app entries (zero extra PackageManager queries).
 */
object PinnedAppsManager {

    const val MAX_PINNED = 6
    private const val PREFS_NAME = "diytvos_prefs"
    private const val KEY_PINNED_PACKAGES = "pinned_app_packages"

    enum class PinResult {
        PINNED,
        ALREADY_PINNED,
        LIMIT_REACHED,
        INVALID
    }

    @Volatile
    private var cachedOrder: List<String>? = null

    fun getPinnedPackages(c: Context): List<String> {
        cachedOrder?.let { return it }
        val raw = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PINNED_PACKAGES, null)
        val result = ArrayList<String>(MAX_PINNED)
        if (!raw.isNullOrEmpty()) {
            try {
                val arr = JSONArray(raw)
                val seen = HashSet<String>()
                for (i in 0 until arr.length()) {
                    if (result.size >= MAX_PINNED) break
                    val pkg = arr.optString(i, "").trim()
                    if (pkg.isNotEmpty() && seen.add(pkg)) {
                        result.add(pkg)
                    }
                }
            } catch (_: Exception) {
                // Corrupt pref value: fall back cleanly to empty list
            }
        }
        val immutable = result.toList()
        cachedOrder = immutable
        return immutable
    }

    fun isPinned(c: Context, pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return getPinnedPackages(c).contains(pkg)
    }

    fun pin(c: Context, pkg: String?): PinResult {
        val clean = pkg?.trim().orEmpty()
        if (clean.isEmpty()) return PinResult.INVALID
        val current = getPinnedPackages(c).toMutableList()
        if (current.contains(clean)) return PinResult.ALREADY_PINNED
        if (current.size >= MAX_PINNED) return PinResult.LIMIT_REACHED
        current.add(clean)
        save(c, current)
        return PinResult.PINNED
    }

    fun unpin(c: Context, pkg: String?): Boolean {
        val clean = pkg?.trim().orEmpty()
        if (clean.isEmpty()) return false
        val current = getPinnedPackages(c).toMutableList()
        if (!current.remove(clean)) return false
        save(c, current)
        return true
    }

    fun move(c: Context, pkg: String?, delta: Int): Boolean {
        val clean = pkg?.trim().orEmpty()
        if (clean.isEmpty() || delta == 0) return false
        val current = getPinnedPackages(c).toMutableList()
        val idx = current.indexOf(clean)
        if (idx < 0) return false
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return false
        val item = current.removeAt(idx)
        current.add(target, item)
        save(c, current)
        return true
    }

    /**
     * Resolves persisted package names against already-loaded [MainActivity.AppEntry] instances,
     * preserving user ordering and safely skipping uninstalled or disabled packages.
     */
    internal fun resolveEntries(
        c: Context,
        installed: List<MainActivity.AppEntry>
    ): List<MainActivity.AppEntry> {
        val pinned = getPinnedPackages(c)
        if (pinned.isEmpty() || installed.isEmpty()) return emptyList()

        val byPkg = HashMap<String, MainActivity.AppEntry>(installed.size)
        for (entry in installed) {
            val p = entry.pkg
            if (!p.isNullOrBlank() && !byPkg.containsKey(p)) {
                byPkg[p] = entry
            }
        }

        val resolved = ArrayList<MainActivity.AppEntry>(pinned.size)
        for (pkg in pinned) {
            val match = byPkg[pkg]
            if (match != null) {
                resolved.add(match)
            }
        }
        return resolved
    }

    private fun save(c: Context, list: List<String>) {
        val bounded = list.distinct().take(MAX_PINNED)
        val arr = JSONArray()
        for (pkg in bounded) {
            arr.put(pkg)
        }
        cachedOrder = bounded
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PINNED_PACKAGES, arr.toString())
            .apply()
    }
}
