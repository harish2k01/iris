package dev.olympus.desk.data

import org.json.JSONObject

/** The backend's report on itself: what it runs and how much it writes. */
internal data class BackendHealth(
    val version: String, val startedAt: String, val persistent: Boolean, val records: Int, val diskBytes: Double,
    val writes: Int, val writtenBytes: Double, val since: String, val lastSave: String, val retentionDays: Int, val maxRecords: Int
)

internal fun parseBackendHealth(json: JSONObject): BackendHealth {
    val history = json.optJSONObject("history") ?: JSONObject()
    return BackendHealth(json.optString("version"), json.optString("startedAt"), history.optBoolean("persistent"), history.optInt("records"), history.optDouble("diskBytes", 0.0),
        history.optInt("writes"), history.optDouble("writtenBytes", 0.0), history.optString("since"), history.optString("lastSave"), history.optInt("retentionDays"), history.optInt("maxRecords"))
}
