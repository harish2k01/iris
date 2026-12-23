package dev.olympus.desk.data

data class NodeMetric(val name: String, val role: String, val cores: Int, val cpuPercent: Float, val memoryUsedGiB: Float, val memoryTotalGiB: Float, val available:Boolean=true, val ready:Boolean=true, val pods:Int?=null)
data class LabEvent(val source: String, val title: String, val detail: String, val kind: String, val id:String="", val time:String="", val received:String="",val state:String="Observed",val resolvedAt:String="",val lastSeen:String="",val evidence:String="",val resource:String="",val namespace:String="",val pod:String="",val container:String="",val node:String="",val nodeSource:String="",val labels:Map<String,String> = emptyMap(),val cpuLimit:String="",val throttledPeriodsPercent:Float?=null,val nextStep:String="")

/** Cluster totals weigh each node by its size. */
internal object ClusterTotals {
    fun cpuPercent(nodes: List<NodeMetric>) = if (nodes.isEmpty()) 0f else nodes.sumOf { (it.cpuPercent * it.cores).toDouble() }.toFloat() / nodes.sumOf { it.cores }
    fun memoryPercent(nodes: List<NodeMetric>) = if (nodes.isEmpty()) 0f else nodes.sumOf { it.memoryUsedGiB.toDouble() }.toFloat() / nodes.sumOf { it.memoryTotalGiB.toDouble() }.toFloat() * 100
}
