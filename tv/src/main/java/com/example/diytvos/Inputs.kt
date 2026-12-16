package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import java.util.Locale

/**
 * TV inputs (HDMI, AV, component, tuner) from Android's TV input framework, and switching to
 * one the way the stock launcher does: VIEW the input's passthrough "channel" so the TV app
 * shows it. Boxes without inputs (e.g. a Mi Box) report none, and the Inputs card and button hide.
 */
internal object Inputs {
    const val K_CARD = "inputs_card"
    const val K_BUTTON = "inputs_button"

    /** File/media apps that can browse a USB drive, in order of preference. */
    val USB_APPS = arrayOf(
        "com.droidlogic.mediacenter",
        "com.droidlogic.FileBrower",
        "com.yunfang.files",
        "nextapp.fx",
        "com.android.documentsui"
    )

    internal class Input {
        var id: String = ""
        var label: String = ""
        var origLabel: String = ""
        var type: Int = 0
        var passthrough: Boolean = false
        var disconnected: Boolean = false
        var usb: Boolean = false
    }

    @JvmStatic
    fun getInputKey(input: Input?): String {
        if (input == null) return ""
        if (input.id.isNotEmpty()) return input.id
        if (input.origLabel.isNotEmpty()) return input.origLabel
        return input.label
    }

    @JvmStatic
    fun isInputHidden(c: Context, key: String?): Boolean {
        if (key.isNullOrEmpty()) return false
        return prefs(c).getBoolean("hide_$key", false)
    }

    @JvmStatic
    fun setInputHidden(c: Context, key: String?, hidden: Boolean) {
        if (key.isNullOrEmpty()) return
        prefs(c).edit().putBoolean("hide_$key", hidden).apply()
    }

    @JvmStatic
    fun getCustomInputLabel(c: Context, key: String?): String {
        if (key.isNullOrEmpty()) return ""
        return prefs(c).getString("label_$key", "").orEmpty().trim()
    }

    @JvmStatic
    fun setCustomInputLabel(c: Context, key: String?, customLabel: String?) {
        if (key.isNullOrEmpty()) return
        val trimmed = customLabel?.trim().orEmpty()
        val editor = prefs(c).edit()
        if (trimmed.isEmpty()) {
            editor.remove("label_$key")
        } else {
            editor.putString("label_$key", trimmed)
        }
        editor.apply()
    }

    @JvmStatic
    fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences("inputs", Context.MODE_PRIVATE)

    @JvmStatic
    fun showCard(c: Context): Boolean = prefs(c).getBoolean(K_CARD, true)

    @JvmStatic
    fun showButton(c: Context): Boolean = prefs(c).getBoolean(K_BUTTON, true)

    /** Hardware inputs in a natural order: HDMI first, then AV and the rest, tuner last. */
    @JvmStatic
    fun list(c: Context): List<Input> {
        val raw = listAllRaw(c)
        val out = ArrayList<Input>(raw.size)
        for (input in raw) {
            val key = getInputKey(input)
            if (isInputHidden(c, key)) continue
            val customName = getCustomInputLabel(c, key)
            if (customName.isNotEmpty()) {
                input.label = customName
            }
            out.add(input)
        }
        return out
    }

    /** Returns all inputs (including hidden ones) for Settings -> Control Panel -> Inputs manager. */
    @JvmStatic
    fun listAllForSettings(c: Context): List<Input> {
        val all = listAllRaw(c).toMutableList()
        if (all.isEmpty()) {
            val fallbacks = arrayOf(
                Triple("fallback:hdmi1", "HDMI 1", TvInputInfo.TYPE_HDMI),
                Triple("fallback:hdmi2", "HDMI 2", TvInputInfo.TYPE_HDMI),
                Triple("fallback:hdmi3", "HDMI 3", TvInputInfo.TYPE_HDMI),
                Triple("fallback:hdmi4", "HDMI 4", TvInputInfo.TYPE_HDMI),
                Triple("fallback:scart", "SCART", TvInputInfo.TYPE_SCART),
                Triple("fallback:av", "AV", TvInputInfo.TYPE_COMPOSITE),
                Triple("fallback:tv", "TV", TvInputInfo.TYPE_TUNER)
            )
            for ((fbId, fbLabel, fbType) in fallbacks) {
                all.add(
                    Input().apply {
                        id = fbId
                        origLabel = fbLabel
                        label = fbLabel
                        type = fbType
                        passthrough = fbType != TvInputInfo.TYPE_TUNER
                    }
                )
            }
        }
        for (input in all) {
            if (input.origLabel.isEmpty()) {
                input.origLabel = input.label
            }
            val key = getInputKey(input)
            val customName = getCustomInputLabel(c, key)
            if (customName.isNotEmpty()) {
                input.label = customName
            }
        }
        return all
    }

    /** Returns true for known streaming / IPTV / preview apps that register virtual TYPE_TUNER inputs. */
    private fun isVirtualChannelApp(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        val p = pkg.lowercase(Locale.ROOT)
        return p.contains("google.android.videos") ||
                p.contains("google.android.youtube") ||
                p.contains("pluto") ||
                p.contains("plex") ||
                p.contains("haystack") ||
                p.contains("xumo") ||
                p.contains("mitv") ||
                p.contains("patchwall") ||
                p.contains("videolan") ||
                p.contains("vlc") ||
                p.contains("kodi") ||
                p.contains("tivimate") ||
                p.contains("iptv") ||
                p.contains("netflix") ||
                p.contains("amazon") ||
                p.contains("disney") ||
                p.contains("spotify") ||
                p.contains("twitch") ||
                p.contains("hulu") ||
                p.contains("tubi") ||
                p.contains("rakuten") ||
                p.contains("stremio") ||
                p.contains("jellyfin") ||
                p.contains("emby") ||
                p.contains("smarttube")
    }

    private fun isSystemTunerInput(c: Context, info: TvInputInfo?): Boolean {
        if (info == null) return false
        val id = info.id
        if (id != null && id.contains("/HW")) return true
        try {
            val pkg = info.serviceInfo?.packageName ?: return false
            if (isVirtualChannelApp(pkg)) return false
            val ai = c.packageManager.getApplicationInfo(pkg, 0)
            val sysFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            if ((ai.flags and sysFlags) != 0) {
                return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    private fun listAllRaw(c: Context): List<Input> {
        val out = ArrayList<Input>()
        val tm = try {
            c.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        } catch (_: Exception) {
            null
        } ?: return out

        val infos = try {
            tm.tvInputList
        } catch (_: Exception) {
            null
        } ?: return out

        val seenIds = HashSet<String>()
        for (info in infos) {
            try {
                if (info == null || info.isHidden(c) || info.parentId != null) continue
                val isPassthrough = info.isPassthroughInput
                val inputType = info.type
                if (!isPassthrough && inputType != TvInputInfo.TYPE_TUNER) continue
                if (!isPassthrough && !isSystemTunerInput(c, info)) continue
                val inputId = info.id
                if (inputId.isNullOrEmpty() || !seenIds.add(inputId)) continue

                val customText = info.loadCustomLabel(c)
                val infoLabel = info.loadLabel(c)
                val rawLabel = when {
                    !customText.isNullOrEmpty() -> customText.toString()
                    !infoLabel.isNullOrEmpty() -> tidy(infoLabel.toString(), inputType)
                    else -> defaultLabelForType(c, inputType)
                }

                val item = Input().apply {
                    id = inputId
                    type = inputType
                    passthrough = isPassthrough
                    origLabel = rawLabel
                    label = rawLabel
                    disconnected = try {
                        tm.getInputState(inputId) == TvInputManager.INPUT_STATE_DISCONNECTED
                    } catch (_: Exception) {
                        false
                    }
                }
                out.add(item)
            } catch (_: Exception) {
                // skip inputs that can't be read
            }
        }

        out.sortWith { a, b ->
            val cmp = rank(a).compareTo(rank(b))
            if (cmp != 0) cmp else a.label.compareTo(b.label, ignoreCase = true)
        }

        // A plugged-in USB drive shows as its own source (opens the TV's file or media app).
        if (out.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val sm = c.getSystemService(StorageManager::class.java)
                val volumes = sm?.storageVolumes.orEmpty()
                for (v in volumes) {
                    if (!v.isRemovable || Environment.MEDIA_MOUNTED != v.state) continue
                    val desc = v.getDescription(c)
                    val usbLabel = if (desc.isNullOrEmpty()) "USB" else "USB \u00b7 $desc"
                    out.add(
                        Input().apply {
                            id = "usb:${v.uuid}"
                            usb = true
                            origLabel = usbLabel
                            label = usbLabel
                        }
                    )
                }
            } catch (_: Exception) {
                // no storage info
            }
        }
        return out
    }

    private fun rank(input: Input): Int = when (input.type) {
        TvInputInfo.TYPE_HDMI -> 0
        TvInputInfo.TYPE_DISPLAY_PORT -> 1
        TvInputInfo.TYPE_COMPONENT -> 2
        TvInputInfo.TYPE_COMPOSITE -> 3
        TvInputInfo.TYPE_SCART -> 4
        TvInputInfo.TYPE_SVIDEO -> 5
        TvInputInfo.TYPE_VGA, TvInputInfo.TYPE_DVI -> 6
        TvInputInfo.TYPE_TUNER -> 9
        else -> 7
    }

    private fun defaultInputLabel(c: Context): String {
        val resId = c.resources.getIdentifier("text_input", "string", c.packageName)
        return if (resId != 0) c.getString(resId) else "Input"
    }

    private fun defaultLabelForType(c: Context, type: Int): String = when (type) {
        TvInputInfo.TYPE_HDMI -> "HDMI"
        TvInputInfo.TYPE_SCART -> "SCART"
        TvInputInfo.TYPE_COMPOSITE -> "AV"
        TvInputInfo.TYPE_COMPONENT -> "Component"
        TvInputInfo.TYPE_SVIDEO -> "S-Video"
        TvInputInfo.TYPE_VGA -> "VGA"
        TvInputInfo.TYPE_DVI -> "DVI"
        TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
        TvInputInfo.TYPE_TUNER -> "TV"
        else -> defaultInputLabel(c)
    }

    /** "HDMI1" -> "HDMI 1", "AV1" -> "AV 1", "SCART1" -> "SCART 1"; generic tuners read "TV". */
    private fun tidy(s: String?, type: Int): String {
        val trimmed = s?.trim().orEmpty()
        if (type == TvInputInfo.TYPE_TUNER) {
            if (trimmed.isEmpty()) return "TV"
            val u = trimmed.uppercase(Locale.ROOT)
            if (u == "TV" || u.contains("LIVE TV") || u.contains("BUILT-IN") || u.contains("TUNER")) {
                return "TV"
            }
            return trimmed
        }
        if (trimmed.isEmpty()) {
            return when (type) {
                TvInputInfo.TYPE_SCART -> "SCART"
                TvInputInfo.TYPE_COMPOSITE -> "AV"
                TvInputInfo.TYPE_COMPONENT -> "Component"
                TvInputInfo.TYPE_SVIDEO -> "S-Video"
                TvInputInfo.TYPE_VGA -> "VGA"
                else -> "Input"
            }
        }
        return trimmed.replace(Regex("^([A-Za-z]+)(\\d+)$"), "$1 $2")
    }

    /** Glyph for an input: from its type, or its name when the type is generic (e.g. "USB", "AV"). */
    @JvmStatic
    fun glyph(input: Input): String {
        if (input.usb) return "usb"
        when (input.type) {
            TvInputInfo.TYPE_TUNER -> return "antenna"
            TvInputInfo.TYPE_HDMI -> return "hdmi"
            TvInputInfo.TYPE_COMPOSITE -> return "av"
            TvInputInfo.TYPE_COMPONENT -> return "component"
            TvInputInfo.TYPE_SVIDEO -> return "svideo"
            TvInputInfo.TYPE_SCART -> return "scart"
            TvInputInfo.TYPE_VGA, TvInputInfo.TYPE_DVI -> return "vga"
            TvInputInfo.TYPE_DISPLAY_PORT -> return "displayport"
        }
        val l = input.label.uppercase(Locale.ROOT)
        if (l.contains("USB") || l.contains("MEDIA")) return "usb"
        if (l.contains("HDMI")) return "hdmi"
        if (l.startsWith("AV") || l.contains("COMPOSITE")) return "av"
        if (l.contains("YPBPR") || l.contains("COMPONENT")) return "component"
        if (l.contains("VGA") || l.contains("PC")) return "vga"
        if (l.contains("SCART")) return "scart"
        if (l.contains("TV") || l.contains("DTV") || l.contains("ATV")) return "antenna"
        return "input"
    }

    /** Switches the TV to the input. Returns false when no app can show it. */
    @JvmStatic
    fun open(c: Context, input: Input): Boolean {
        if (input.usb) {
            for (pkg in USB_APPS) {
                val intent = c.packageManager.getLeanbackLaunchIntentForPackage(pkg)
                    ?: c.packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return true
                }
            }
            return false
        }

        val uri = if (input.passthrough) {
            TvContract.buildChannelUriForPassthroughInput(input.id)
        } else {
            TvContract.buildChannelsUriForInput(input.id)
        }
        val mimeType = if (input.passthrough) {
            TvContract.Channels.CONTENT_ITEM_TYPE
        } else {
            TvContract.Channels.CONTENT_TYPE
        }

        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            c.startActivity(intent)
            true
        } catch (_: Exception) {
            try {
                c.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) {
                if (!input.passthrough) {
                    try {
                        val tvIntent = Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI)
                            .putExtra(TvInputInfo.EXTRA_INPUT_ID, input.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        c.startActivity(tvIntent)
                        return true
                    } catch (_: Exception) {
                    }
                }
                try {
                    val tm = c.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
                    val info = tm?.getTvInputInfo(input.id)
                    val pkg = info?.serviceInfo?.packageName
                    if (!pkg.isNullOrEmpty()) {
                        val launchIntent = c.packageManager.getLeanbackLaunchIntentForPackage(pkg)
                            ?: c.packageManager.getLaunchIntentForPackage(pkg)
                        if (launchIntent != null) {
                            launchIntent.putExtra(TvInputInfo.EXTRA_INPUT_ID, input.id)
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            c.startActivity(launchIntent)
                            return true
                        }
                    }
                } catch (_: Exception) {
                }
                false
            }
        }
    }
}