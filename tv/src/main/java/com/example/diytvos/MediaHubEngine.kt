package com.example.diytvos

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaHubEngine {

    private const val TAG = "DIYTVOS_MediaHub"
    private const val PREFS_HISTORY = "diytvos_history_prefs"
    private const val PREFS_IPTV = "diytvos_iptv_prefs"
    private const val KEY_HISTORY_JSON = "history_json"
    private const val KEY_PLAYLISTS_JSON = "playlists_json"
    private const val KEY_PREFERRED_PLAYER = "preferred_player_pkg"

    data class IptvChannel(
        val id: String,
        val name: String,
        val logoUrl: String,
        val group: String,
        val streamUrl: String,
        val epgId: String = "",
        var isFavorite: Boolean = false
    )

    data class IptvPlaylist(
        val id: String,
        val name: String,
        val urlOrPath: String,
        val channelCount: Int
    )

    data class LocalMediaItem(
        val id: String,
        val title: String,
        val path: String,
        val mimeType: String,
        val sizeBytes: Long,
        val isVideo: Boolean
    )

    data class PlaybackHistoryItem(
        val id: String,
        val title: String,
        val pathOrUrl: String,
        val mimeType: String,
        val timestamp: Long,
        val progressPercent: Int = 0
    ) {
        fun toJson(): JSONObject {
            return JSONObject().apply {
                put("id", id)
                put("title", title)
                put("pathOrUrl", pathOrUrl)
                put("mimeType", mimeType)
                put("timestamp", timestamp)
                put("progressPercent", progressPercent)
            }
        }

        companion object {
            fun fromJson(j: JSONObject): PlaybackHistoryItem {
                return PlaybackHistoryItem(
                    id = j.optString("id", "hist_${System.currentTimeMillis()}"),
                    title = j.optString("title", "Media"),
                    pathOrUrl = j.optString("pathOrUrl", ""),
                    mimeType = j.optString("mimeType", "video/*"),
                    timestamp = j.optLong("timestamp", System.currentTimeMillis()),
                    progressPercent = j.optInt("progressPercent", 0)
                )
            }
        }
    }

    data class ExternalPlayer(
        val packageName: String,
        val displayName: String,
        val isInstalled: Boolean
    )

    private val historyList = mutableListOf<PlaybackHistoryItem>()
    private val channelsList = mutableListOf<IptvChannel>()
    private val playlistsList = mutableListOf<IptvPlaylist>()

    val POPULAR_PLAYERS = listOf(
        Pair("org.videolan.vlc", "VLC for Android"),
        Pair("com.mxtech.videoplayer.ad", "MX Player"),
        Pair("com.brouken.player", "Just Player"),
        Pair("org.xbmc.kodi", "Kodi")
    )

    fun load(c: Context) {
        historyList.clear()
        val sp = c.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_HISTORY_JSON, null)
        if (!raw.isNullOrEmpty()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    historyList.add(PlaybackHistoryItem.fromJson(arr.getJSONObject(i)))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Load history error: $e")
            }
        }

        if (channelsList.isEmpty()) {
            // Default sample live streams (public sample legal test streams)
            channelsList.add(IptvChannel("chan_1", "BBC News Stream", "", "News", "https://sample-videos.com/video123/mp4/720/big_buck_bunny_720p_1mb.mp4", "", true))
            channelsList.add(IptvChannel("chan_2", "Nature Wildlife 4K", "", "Documentary", "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4", "", true))
            channelsList.add(IptvChannel("chan_3", "Tears of Steel Sci-Fi", "", "Movies", "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4", "", false))
        }
    }

    fun recordPlayback(c: Context, title: String, pathOrUrl: String, mimeType: String, progressPct: Int = 10) {
        val existing = historyList.find { it.pathOrUrl == pathOrUrl }
        if (existing != null) historyList.remove(existing)

        val item = PlaybackHistoryItem(
            id = "hist_${System.currentTimeMillis()}",
            title = title,
            pathOrUrl = pathOrUrl,
            mimeType = mimeType,
            timestamp = System.currentTimeMillis(),
            progressPercent = progressPct
        )
        historyList.add(0, item)
        if (historyList.size > 20) historyList.removeAt(historyList.size - 1)

        saveHistory(c)
    }

    private fun saveHistory(c: Context) {
        val arr = JSONArray()
        for (item in historyList) arr.put(item.toJson())
        c.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE).edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
    }

    fun getHistory(): List<PlaybackHistoryItem> = historyList

    fun clearHistory(c: Context) {
        historyList.clear()
        c.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE).edit().remove(KEY_HISTORY_JSON).apply()
    }

    fun getChannels(): List<IptvChannel> = channelsList

    fun addIptvChannel(name: String, streamUrl: String, group: String = "General"): IptvChannel {
        val chan = IptvChannel(
            id = "chan_${System.currentTimeMillis()}",
            name = name,
            logoUrl = "",
            group = group,
            streamUrl = streamUrl,
            isFavorite = true
        )
        channelsList.add(0, chan)
        return chan
    }

    suspend fun parseM3uPlaylist(c: Context, playlistUrl: String): Int = withContext(Dispatchers.IO) {
        var count = 0
        try {
            val url = URL(playlistUrl)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000

            if (conn.responseCode in 200..299) {
                val lines = conn.inputStream.bufferedReader().readLines()
                conn.disconnect()

                var curName = ""
                var curGroup = "IPTV"

                for (line in lines) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                        val commaIdx = trimmed.indexOf(',')
                        if (commaIdx >= 0) curName = trimmed.substring(commaIdx + 1).trim()
                        if (trimmed.contains("group-title=\"")) {
                            val gStart = trimmed.indexOf("group-title=\"") + 13
                            val gEnd = trimmed.indexOf('"', gStart)
                            if (gEnd > gStart) curGroup = trimmed.substring(gStart, gEnd)
                        }
                    } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                        if (curName.isEmpty()) curName = "Channel ${channelsList.size + 1}"
                        channelsList.add(IptvChannel("chan_${System.currentTimeMillis()}_$count", curName, "", curGroup, trimmed))
                        count++
                        curName = ""
                    }
                }
            } else {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "M3U parse error: $e")
        }
        count
    }

    fun scanLocalMedia(c: Context): List<LocalMediaItem> {
        val list = mutableListOf<LocalMediaItem>()
        val dirs = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        )

        for (dir in dirs) {
            if (dir != null && dir.exists() && dir.isDirectory) {
                val files = dir.listFiles() ?: continue
                for (f in files) {
                    if (f.isFile) {
                        val name = f.name.lowercase(Locale.ROOT)
                        val isVid = name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi")
                        val isAud = name.endsWith(".mp3") || name.endsWith(".flac") || name.endsWith(".m4a")
                        if (isVid || isAud) {
                            list.add(
                                LocalMediaItem(
                                    id = "local_${f.hashCode()}",
                                    title = f.name,
                                    path = f.absolutePath,
                                    mimeType = if (isVid) "video/*" else "audio/*",
                                    sizeBytes = f.length(),
                                    isVideo = isVid
                                )
                            )
                        }
                    }
                }
            }
        }
        return list
    }

    fun getInstalledExternalPlayers(c: Context): List<ExternalPlayer> {
        val pm = c.packageManager
        val list = mutableListOf<ExternalPlayer>()

        for ((pkg, name) in POPULAR_PLAYERS) {
            var installed = false
            try {
                pm.getPackageInfo(pkg, 0)
                installed = true
            } catch (_: PackageManager.NameNotFoundException) {}
            list.add(ExternalPlayer(pkg, name, installed))
        }
        return list
    }

    fun getPreferredPlayerPkg(c: Context): String? {
        return c.getSharedPreferences(PREFS_IPTV, Context.MODE_PRIVATE).getString(KEY_PREFERRED_PLAYER, null)
    }

    fun setPreferredPlayerPkg(c: Context, pkg: String?) {
        val ed = c.getSharedPreferences(PREFS_IPTV, Context.MODE_PRIVATE).edit()
        if (pkg == null) ed.remove(KEY_PREFERRED_PLAYER) else ed.putString(KEY_PREFERRED_PLAYER, pkg)
        ed.apply()
    }

    fun playMediaIntent(c: Context, title: String, pathOrUrl: String, mimeType: String): Boolean {
        recordPlayback(c, title, pathOrUrl, mimeType, 15)

        val uri: Uri = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            Uri.parse(pathOrUrl)
        } else {
            val f = File(pathOrUrl)
            if (!f.exists()) return false
            try {
                FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
            } catch (_: Exception) {
                Uri.fromFile(f)
            }
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndTypeAndNormalize(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val prefPkg = getPreferredPlayerPkg(c)
        if (!prefPkg.isNullOrEmpty()) {
            try {
                intent.setPackage(prefPkg)
                c.startActivity(intent)
                return true
            } catch (_: Exception) {}
        }

        return try {
            c.startActivity(Intent.createChooser(intent, "Play with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}
