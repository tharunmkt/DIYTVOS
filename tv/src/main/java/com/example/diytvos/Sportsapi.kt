
package com.example.diytvos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class SportsMatch(
    val id: String,
    val sport: String,
    val competition: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeScore: String,
    val awayScore: String,
    val status: String
)

data class UpcomingMatch(
    val id: String,
    val sport: String,
    val competition: String,
    val homeTeam: String,
    val awayTeam: String,
    val matchTime: String,
    val status: String
)

object SportsApi {

    private const val BASE_URL =
        "https://sportscore.com/api/widget/matches/"

    private val supportedSports = listOf(
        "cricket",
        "football",
        "basketball",
        "tennis"
    )

    suspend fun getMatches(): List<SportsMatch> =
        withContext(Dispatchers.IO) {

            val allMatches = mutableListOf<SportsMatch>()

            for (sport in supportedSports) {

                val url = URL("$BASE_URL?sport=$sport&limit=20")

                val connection =
                    url.openConnection() as HttpURLConnection

                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 15000

                    val responseCode = connection.responseCode

                    if (responseCode !in 200..299) {
                        continue
                    }

                    val response = connection.inputStream
                        .bufferedReader()
                        .use { it.readText() }

                    val root = JSONObject(response)
                    val matches = root.optJSONArray("matches")
                        ?: continue

                    for (i in 0 until matches.length()) {

                        val item = matches.getJSONObject(i)

                        allMatches.add(
                            SportsMatch(
                                id = item.optString("id", "$sport-$i"),
                                sport = sport,
                                competition = item.optString("competition"),
                                homeTeam = item.optString(
                                    "home_team",
                                    item.optString("home")
                                ),
                                awayTeam = item.optString(
                                    "away_team",
                                    item.optString("away")
                                ),
                                homeScore = item.optString("home_score", ""),
                                awayScore = item.optString("away_score", ""),
                                status = item.optString("status")
                            )
                        )
                    }

                } finally {
                    connection.disconnect()
                }
            }

            allMatches
        }

    suspend fun getUpcomingMatches(date: String): List<UpcomingMatch> =
        withContext(Dispatchers.IO) {

            val allMatches = mutableListOf<UpcomingMatch>()

            for (sport in supportedSports) {

                val url = URL(
                    "https://sportscore.com/api/v1/fixtures/?sport=$sport&date=$date&status=upcoming&limit=20"
                )

                val connection =
                    url.openConnection() as HttpURLConnection

                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 15000

                    val responseCode = connection.responseCode

                    if (responseCode !in 200..299) {
                        continue
                    }

                    val response = connection.inputStream
                        .bufferedReader()
                        .use { it.readText() }

                    val root = JSONObject(response)
                    val matches = root.optJSONArray("matches")
                        ?: continue

                    for (i in 0 until matches.length()) {

                        val item = matches.getJSONObject(i)

                        allMatches.add(
                            UpcomingMatch(
                                id = "$sport-$date-$i",
                                sport = sport,
                                competition = item.optString("competition"),
                                homeTeam = item.optString("home"),
                                awayTeam = item.optString("away"),
                                matchTime = item.optString("time"),
                                status = item.optString(
                                    "status_text",
                                    "Upcoming"
                                )
                            )
                        )
                    }

                } finally {
                    connection.disconnect()
                }
            }

            allMatches
        }
}
