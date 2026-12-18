package dev.olympus.desk.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

/** One request to the backend with the typed address and token, before anything is saved. */
internal sealed interface ConnectionCheck {
    data class Reached(val nodes: Int, val apps: Int) : ConnectionCheck
    data object BadAddress : ConnectionCheck
    data object Rejected : ConnectionCheck
    data object Unreachable : ConnectionCheck

    companion object {
        /** Returns the address as it should be saved, or null when it is not a plain HTTPS origin. */
        fun normalize(address: String): String? = runCatching {
            val uri = URI(address.trim())
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && uri.rawPath in listOf(null, "", "/"))
            uri.toASCIIString().trimEnd('/')
        }.getOrNull()

        fun run(address: String, token: String): ConnectionCheck {
            val origin = normalize(address) ?: return BadAddress
            val connection = runCatching { URI("$origin/v1/snapshot").toURL().openConnection() as HttpURLConnection }
                .getOrElse { return Unreachable }
            return try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 7000
                connection.readTimeout = 15000
                connection.setRequestProperty("Authorization", "Bearer $token")
                when (connection.responseCode) {
                    200 -> {
                        val body = connection.inputStream.use { it.readBytes().decodeToString() }
                        val json = JSONObject(body)
                        Reached(json.optJSONArray("nodes")?.length() ?: 0, json.optJSONArray("apps")?.length() ?: 0)
                    }
                    401, 403 -> Rejected
                    else -> Unreachable
                }
            } catch (_: Exception) {
                Unreachable
            } finally {
                connection.disconnect()
            }
        }
    }
}
