package io.github.derusto.gocasa.display.server

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** `GET /healthz`, which a server must pass before the Display app saves it. Blocks: call off the main thread. */
internal object HealthCheck {
    enum class Result { OK, NOT_GOCASA, REDIRECTED, UNREACHABLE }

    private const val TIMEOUT_MS = 5_000

    fun check(serverUrl: String): Result {
        val connection = try {
            URL(ServerAddress.healthzOf(serverUrl)).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return Result.UNREACHABLE
        }
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Result.OK
                // A GoCasa whose database is down, or a proxy in front of a stopped GoCasa.
                in 500..599 -> Result.UNREACHABLE
                // Such as a proxy sending http to https: the full address is needed.
                in 300..399 -> Result.REDIRECTED
                else -> Result.NOT_GOCASA
            }
        } catch (_: IOException) {
            Result.UNREACHABLE
        } finally {
            connection.disconnect()
        }
    }
}
