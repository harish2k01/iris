package dev.olympus.desk.data

import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/** Something that moved in the cluster: an Argo CD sync, a rollout or a container restart. */
internal data class ClusterChange(
    val id: String, val time: Instant, val kind: String, val app: String, val namespace: String, val name: String, val detail: String, val link: String
)

internal data class ChangeReport(val changes: List<ClusterChange>, val partial: Boolean)

internal fun parseChanges(json: JSONObject): ChangeReport {
    val list = json.optJSONArray("changes")
    return ChangeReport((0 until (list?.length() ?: 0)).mapNotNull { index ->
        val c = list!!.getJSONObject(index)
        val time = runCatching { Instant.parse(c.optString("time")) }.getOrNull() ?: return@mapNotNull null
        ClusterChange(c.optString("id"), time, c.optString("kind"), c.optString("app"), c.optString("namespace"), c.optString("name"), c.optString("detail"),
            c.optString("link").takeIf { it.startsWith("https://") }.orEmpty())
    }, json.optBoolean("partial"))
}

/** What moved in the two hours before an incident: close to it, and how much moved elsewhere. */
internal data class LeadUp(val near: List<ClusterChange>, val elsewhere: Int)

internal val leadUpWindow: Duration = Duration.ofHours(2)

/**
 * Near means the same application or namespace. The incident's own restarts are left out: they are
 * what it is reporting, not what led to it.
 */
internal fun leadUp(event: LabEvent, app: String?, changes: List<ClusterChange>): LeadUp? {
    val start = runCatching { Instant.parse(event.time) }.getOrNull() ?: return null
    val window = changes.filter { !it.time.isAfter(start) && !it.time.isBefore(start.minus(leadUpWindow)) }
        .filterNot { it.kind == "restart" && it.namespace == event.namespace && event.pod.isNotBlank() && event.pod.startsWith(it.name) }
    val (near, other) = window.partition { (!app.isNullOrBlank() && it.app == app) || (event.namespace.isNotBlank() && it.namespace == event.namespace) }
    return LeadUp(near.sortedByDescending { it.time }, other.size)
}
