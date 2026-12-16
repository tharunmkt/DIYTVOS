package com.example.diytvos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class MusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val trackUrl: String
)

object MusicApi {

    suspend fun getTrendingMusic(): List<MusicTrack> =
        withContext(Dispatchers.IO) {

            val url = URL(
                "https://rss.marketingtools.apple.com/api/v2/in/music/most-played/25/songs.json"
            )

            val connection =
                url.openConnection() as HttpURLConnection

            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = 20000
                connection.readTimeout = 20000

                connection.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 9) AppleWebKit/537.36"
                )

                connection.setRequestProperty(
                    "Accept",
                    "application/json"
                )

                connection.instanceFollowRedirects = true
                val responseCode = connection.responseCode

                if (responseCode !in 200..299) {
                    throw Exception("Music API error: HTTP $responseCode")
                }

                val response = connection.inputStream
                    .bufferedReader()
                    .use { it.readText() }

                val feed = JSONObject(response)
                    .getJSONObject("feed")

                val results = feed.getJSONArray("results")

                val tracks = mutableListOf<MusicTrack>()

                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)

                    tracks.add(
                        MusicTrack(
                            id = item.optString("id"),
                            title = item.optString("name"),
                            artist = item.optString("artistName"),
                            artworkUrl = item.optString("artworkUrl100"),
                            trackUrl = item.optString("url")
                        )
                    )
                }

                tracks

            } finally {
                connection.disconnect()
            }
        }
}
