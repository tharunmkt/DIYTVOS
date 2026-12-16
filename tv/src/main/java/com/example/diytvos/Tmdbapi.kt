
package com.example.diytvos
import com.example.diytvos.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class TmdbMedia(
    val id: Int,
    val title: String,
    val overview: String,
    val posterPath: String?,
    val rating: Double,
    val releaseDate: String
) {
    val posterUrl: String?
        get() = posterPath?.let {
            "https://image.tmdb.org/t/p/w500$it"
        }
}

object TmdbApi {

    private const val BASE_URL = "https://api.themoviedb.org/3"

    suspend fun getTrendingMovies(): List<TmdbMedia> {
        return fetchTrending("movie")
    }

    suspend fun getTrendingSeries(): List<TmdbMedia> {
        return fetchTrending("tv")
    }

    private suspend fun fetchTrending(
        mediaType: String
    ): List<TmdbMedia> = withContext(Dispatchers.IO) {

        val token = BuildConfig.TMDB_READ_ACCESS_TOKEN

        if (token.isBlank()) {
            throw Exception("TMDB token is missing")
        }

        val url = URL(
            "$BASE_URL/trending/$mediaType/day"
        )

        val connection = url.openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )
            connection.setRequestProperty(
                "accept",
                "application/json"
            )

            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            val responseCode = connection.responseCode

            if (responseCode !in 200..299) {
                throw Exception("TMDB API error: HTTP $responseCode")
            }

            val response = connection.inputStream
                .bufferedReader()
                .use { it.readText() }

            val results = JSONObject(response)
                .getJSONArray("results")

            val mediaList = mutableListOf<TmdbMedia>()

            for (i in 0 until results.length()) {

                val item = results.getJSONObject(i)

                val title = item.optString(
                    if (mediaType == "movie") "title" else "name"
                )

                val releaseDate = item.optString(
                    if (mediaType == "movie")
                        "release_date"
                    else
                        "first_air_date"
                )

                mediaList.add(
                    TmdbMedia(
                        id = item.optInt("id"),
                        title = title,
                        overview = item.optString("overview"),
                        posterPath = item.optString("poster_path")
                            .takeIf { it.isNotBlank() && it != "null" },
                        rating = item.optDouble("vote_average", 0.0),
                        releaseDate = releaseDate
                    )
                )
            }

            mediaList

        } finally {
            connection.disconnect()
        }
    }
}
