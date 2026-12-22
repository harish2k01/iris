package dev.olympus.desk.data

import org.json.JSONObject

/** Space used across the Longhorn nodes, carried by every snapshot. */
internal data class StoragePool(val usedBytes: Double, val capacityBytes: Double) {
    val percent: Int get() = if (capacityBytes > 0) Math.round(usedBytes / capacityBytes * 100).toInt() else 0
}

/** One Longhorn volume. A null figure was not reported. */
internal data class VolumeState(
    val name: String, val namespace: String, val workload: String, val state: String, val robustness: String, val replicas: Int, val lastBackup: String,
    val sizeBytes: Double, val usedBytes: Double?, val usedRatio: Double?, val growth7d: Double?, val writesPerDay: Double?, val fillsSoon: Boolean, val churn: Boolean
)

internal data class StorageReport(val time: String, val volumes: List<VolumeState>, val partial: Boolean)

private fun JSONObject.figure(key: String): Double? = if (isNull(key)) null else optDouble(key).takeIf { it.isFinite() }

internal fun parseStoragePool(json: JSONObject?): StoragePool? {
    val used = json?.figure("usedBytes") ?: return null
    val capacity = json.figure("capacityBytes")?.takeIf { it > 0 } ?: return null
    return StoragePool(used, capacity)
}

internal fun parseStorageReport(json: JSONObject): StorageReport {
    val list = json.optJSONArray("volumes")
    return StorageReport(json.optString("time"), List(list?.length() ?: 0) { index ->
        val v = list!!.getJSONObject(index)
        VolumeState(v.optString("name"), v.optString("namespace"), v.optString("workload"), v.optString("state"), v.optString("robustness"), v.optInt("replicas"), v.optString("lastBackup"),
            v.optDouble("sizeBytes", 0.0), v.figure("usedBytes"), v.figure("usedRatio"), v.figure("growth7dBytes"), v.figure("writesPerDay"), v.optBoolean("fillsSoon"), v.optBoolean("churn"))
    }, json.optBoolean("partial"))
}
