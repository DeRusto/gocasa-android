package io.github.derusto.gocasa.display.server

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class DisplayMember(val id: Long, val name: String, val admin: Boolean)

internal enum class PinResult { YES, NO, BLOCKED, UNAVAILABLE }

/** Native client for the saved GoCasa server. Call from a worker thread. */
internal class GoCasaApi(private val serverUrl: String) {
    fun admins(): List<DisplayMember>? = members()?.filter { it.admin }

    /** The v1 list contains only active non-pet Members. Null means it could not be loaded. */
    fun members(): List<DisplayMember>? = request("members")?.let { body ->
        try {
            val members = JSONArray(body)
            buildList {
                for (index in 0 until members.length()) {
                    val member = members.getJSONObject(index)
                    add(DisplayMember(member.getLong("id"), member.getString("name"), member.getBoolean("admin")))
                }
            }
        } catch (_: JSONException) {
            null
        }
    }

    fun verify(memberId: Long, pin: String): PinResult {
        val payload = JSONObject().put("memberId", memberId).put("pin", pin)
        val response = request("pin", payload) ?: return PinResult.UNAVAILABLE
        return try {
            when (JSONObject(response).opt("result")) {
                "yes" -> PinResult.YES
                "no" -> PinResult.NO
                "blocked" -> PinResult.BLOCKED
                else -> PinResult.UNAVAILABLE
            }
        } catch (_: JSONException) {
            PinResult.UNAVAILABLE
        }
    }

    private fun request(endpoint: String, payload: JSONObject? = null): String? {
        val connection = (URI.create(serverUrl + "api/v1/" + endpoint).toURL().openConnection() as HttpURLConnection)
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // Keep Admin PINs on the selected server, including when a proxy redirects a request.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (payload != null) {
                val bytes = payload.toString().toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000
    }
}
