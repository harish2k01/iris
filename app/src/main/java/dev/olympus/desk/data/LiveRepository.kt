package dev.olympus.desk.data

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

/** Local pairing token is encrypted with a non-exportable Android Keystore key. */
object Pairing {
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey("olympus-pair",null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder("olympus-pair",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())}.generateKey()
    }
    fun save(context:Context,url:String,token:String){
        require(url.startsWith("https://")) {"HTTPS required"}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key())}
        val encoded=Base64.encodeToString(cipher.iv+cipher.doFinal(token.toByteArray()),Base64.NO_WRAP)
        context.getSharedPreferences("pairing",0).edit().putString("url",url.trimEnd('/')).putString("token",encoded).apply()
    }
    fun read(context:Context):Pair<String,String>?=try{
        val prefs=context.getSharedPreferences("pairing",0);val encrypted=prefs.getString("token",null)
        if(encrypted==null)null else {val bytes=Base64.decode(encrypted,Base64.NO_WRAP);val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,key(),javax.crypto.spec.GCMParameterSpec(128,bytes.copyOfRange(0,12)))};Pair(prefs.getString("url","")!!,String(cipher.doFinal(bytes.copyOfRange(12,bytes.size))))}
    }catch(_:Exception){null}
}

data class ServiceState(val name:String,val namespace:String,val health:String,val sync:String,val cpu:Float?=null,val memory:Float?=null,val pods:Int=0,val ready:Int=0,val icon:String="",val url:String="",val resources:List<String> = emptyList(),val lastSync:String="")
data class MonitorState(val id:String,val name:String,val type:String,val status:String,val responseMs:Float?,val uptime24h:Float?=null)

object LiveRepository {
    var active by mutableStateOf(emptyList<LabEvent>());private set
    var signals by mutableStateOf(mapOf<String,Boolean>());private set
    fun event(e:JSONObject)=LabEvent(e.getString("source"),e.getString("title"),e.optString("detail"),e.optString("kind"),e.getString("id"),e.optString("time"),e.optString("receivedAt"),e.optString("state","Observed"),e.optString("resolvedAt"),e.optString("lastSeen"),e.optString("evidence"),e.optString("resource"),e.optString("namespace"),e.optString("pod"),e.optString("container"),e.optString("node"),e.optString("nodeSource"),e.optJSONObject("labels")?.let{j->j.keys().asSequence().associateWith{j.optString(it)}}?:emptyMap(),e.optString("cpuLimit"),if(e.isNull("throttledPeriodsPercent"))null else e.optDouble("throttledPeriodsPercent").toFloat(),e.optString("nextStep"))
    fun stream(pair:Pair<String,String>)=callbackFlow<String>{
        val connection=URL(pair.first+"/v1/stream").openConnection() as HttpURLConnection
        val reader=launch(Dispatchers.IO){try{connection.instanceFollowRedirects=false;connection.connectTimeout=7000;connection.readTimeout=25000;connection.setRequestProperty("Authorization","Bearer "+pair.second);connection.setRequestProperty("Accept","text/event-stream");require(connection.responseCode==200);connection.inputStream.bufferedReader().use{input->while(isActive){val line=input.readLine()?:break;if(line.startsWith("data: ")){if(!trySend(line.removePrefix("data: ")).isSuccess)break}}};close()}catch(e:Exception){close(e)}finally{connection.disconnect()}}
        awaitClose{connection.disconnect();reader.cancel()}
    }
    var nodes by mutableStateOf(emptyList<NodeMetric>());private set
    var events by mutableStateOf(emptyList<LabEvent>());private set
    var services by mutableStateOf(emptyList<ServiceState>());private set
    var state by mutableStateOf("Not paired");private set
    var time by mutableStateOf("");private set
    var dashboardLinks by mutableStateOf(emptyMap<String, String>());private set
    var observedAt by mutableStateOf(emptyMap<String, String>());private set
    var lastSuccess by mutableLongStateOf(0);private set
    var actionsEnabled by mutableStateOf(false);private set
    internal var later by mutableStateOf(emptyList<Chore>());private set
    internal var certificates by mutableStateOf<CertificateSummary?>(null);private set
    private val cacheLock = Any()
    private const val maxCachedBytes = 3 * 1024 * 1024

    internal fun cachedFrame(context: Context): String? = synchronized(cacheLock) {
        runCatching {
            val file = android.util.AtomicFile(java.io.File(context.filesDir, "last-frame.json"))
            file.openRead().use { input ->
                if (input.channel.size() <= maxCachedBytes) input.bufferedReader().readText() else null
            }
        }.getOrNull()
    }

    internal fun cacheFrame(context: Context, frame: String) = synchronized(cacheLock) {
        val bytes = frame.encodeToByteArray()
        if (bytes.size > maxCachedBytes) return@synchronized
        val file = android.util.AtomicFile(java.io.File(context.filesDir, "last-frame.json"))
        val stream = runCatching { file.startWrite() }.getOrNull() ?: return@synchronized
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (_: Exception) {
            file.failWrite(stream)
        }
    }

    fun restore(frame:String){applyFrame(frame);lastSuccess=try{java.time.Instant.parse(time).toEpochMilli()}catch(_:Exception){0};state="Cached"}
    var monitors by mutableStateOf(emptyList<MonitorState>());private set
    val cpuPercent:Float? get()=if(nodes.isEmpty()||nodes.any{!it.available})null else ClusterTotals.cpuPercent(nodes)
    val memoryPercent:Float? get()=if(nodes.isEmpty()||nodes.any{!it.available})null else ClusterTotals.memoryPercent(nodes)
    fun request(pair:Pair<String,String>,path:String):String {
        val connection=URL(pair.first+path).openConnection() as HttpURLConnection
        try{connection.instanceFollowRedirects=false;connection.connectTimeout=7000;connection.readTimeout=12000;connection.setRequestProperty("Authorization","Bearer "+pair.second);require(connection.responseCode==200){"Backend unavailable"};return connection.inputStream.bufferedReader().use{it.readText()}}finally{connection.disconnect()}
    }
    fun apply(payload:Pair<String,String>){
        val root=JSONObject(payload.first);val list=root.getJSONArray("nodes")
        require(list.length()>0){"Cluster data unavailable"}
        nodes=(0 until list.length()).map{val n=list.getJSONObject(it);NodeMetric(n.getString("name"),n.getString("role"),n.getInt("cores"),n.optDouble("cpuPercent",0.0).toFloat(),n.optDouble("memoryUsedGiB",0.0).toFloat(),n.optDouble("memoryTotalGiB",0.0).toFloat(),!n.isNull("cpuPercent")&&!n.isNull("memoryUsedGiB")&&!n.isNull("memoryTotalGiB"),n.optBoolean("ready"),if(n.has("pods")&&!n.isNull("pods"))n.getInt("pods") else null)}
        val apps=root.getJSONArray("apps");services=(0 until apps.length()).map{val a=apps.getJSONObject(it);ServiceState(a.getString("name"),a.getString("namespace"),a.getString("health"),a.getString("sync"),if(a.isNull("cpuCores"))null else a.getDouble("cpuCores").toFloat(),if(a.isNull("memoryMiB"))null else a.getDouble("memoryMiB").toFloat(),a.optInt("pods"),a.optInt("ready"),a.optString("icon"),a.optString("url"),(a.optJSONArray("resources")?:org.json.JSONArray()).let{rs->(0 until rs.length()).map{rs.getJSONObject(it).optString("kind")}},a.optString("lastSync"))}
        val ongoing=root.optJSONArray("active")?:org.json.JSONArray();active=(0 until ongoing.length()).map{event(ongoing.getJSONObject(it))}
        val sources=root.optJSONObject("signals")?:JSONObject();signals=sources.keys().asSequence().filter{!it.startsWith("resource:")}.associateWith{sources.optBoolean(it)}
        val checks=root.optJSONArray("monitors")?:org.json.JSONArray();monitors=(0 until checks.length()).map{val m=checks.getJSONObject(it);MonitorState(m.optString("id"),m.optString("name"),m.optString("type"),m.optString("status"),if(m.isNull("responseMs"))null else m.optDouble("responseMs").toFloat(),m.optDouble("uptime24h").toFloat().takeIf { it in 0f..1f })}
        actionsEnabled=root.optBoolean("actionsEnabled",false);later=parseChores(root.optJSONArray("later"));certificates=root.optJSONObject("certificates")?.let{CertificateSummary(it.optInt("total"),it.optString("nextExpiry"),it.optString("nextName"))};Snoozes.applyServer(root.optJSONObject("snoozes"))
        val rows=org.json.JSONArray(payload.second);events=(0 until rows.length()).map{val e=rows.getJSONObject(it);event(e)}
        observedAt = root.optJSONObject("observedAt")?.let { obj -> obj.keys().asSequence().associateWith { obj.optString(it) } }.orEmpty()
        dashboardLinks = root.optJSONObject("links")?.let { obj -> obj.keys().asSequence().associateWith { obj.optString(it) }.filterValues { it.startsWith("https://") } }.orEmpty()
        time=root.getString("time");lastSuccess=System.currentTimeMillis();state=if(root.getJSONArray("errors").length()>0)"Live · Partial data" else "Live"
    }
    fun applyFrame(frame:String){val root=JSONObject(frame);apply(root.getJSONObject("snapshot").toString() to root.getJSONArray("events").toString())}
    fun checkFreshness(){if(state.startsWith("Live")&&lastSuccess>0&&System.currentTimeMillis()-lastSuccess>45000)state="Stale"}
    fun reconnecting() {
        if (!state.startsWith("Live")) state = if (lastSuccess == 0L) "Connecting…" else "Reconnecting…"
    }

    fun unavailable() {
        state = if (lastSuccess == 0L) "Offline" else "Offline · cached"
    }
}
