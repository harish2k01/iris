package dev.olympus.desk

import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/** What the brightness rules look at. [lux] is null when the phone has no light sensor. */
internal data class BrightnessInput(val lux: Float?, val verdict: Verdict, val night: Boolean, val glance: Boolean, val preference: Int = 0)

/** Leave it to the phone. */
internal const val PHONE_BRIGHTNESS = -1f
internal const val NIGHT_BRIGHTNESS = .01f
private const val CRITICAL_FLOOR = .6f
private const val IN_USE_FLOOR = .3f
private const val NEEDS_YOU_STEP = .1f

private val roomCurve = listOf(0f to .1f, 10f to .2f, 50f to .35f, 300f to .6f, 1_000f to .85f, 3_000f to 1f)

/** Brightness for a room, joined smoothly on a logarithmic scale because that is how light is perceived. */
internal fun roomBrightness(lux: Float): Float {
    val upper = roomCurve.indexOfFirst { it.first >= lux }
    if (upper == 0) return roomCurve.first().second
    if (upper < 0) return 1f
    val (fromLux, from) = roomCurve[upper - 1]
    val (toLux, to) = roomCurve[upper]
    fun scale(value: Float) = log10(value + 1)
    return from + (to - from) * (scale(lux) - scale(fromLux)) / (scale(toLux) - scale(fromLux))
}

/**
 * The rules, strongest first: the glance at night is as dim as it goes; a critical incident is always
 * noticeable; a screen being read is always readable; something that needs you is a step brighter than
 * the room asks for; otherwise the room decides. The caller ends the night for a critical incident.
 */
internal fun brightnessFor(input: BrightnessInput): Float {
    if (input.night && input.glance) return NIGHT_BRIGHTNESS
    val room = input.lux?.let { roomBrightness(it) * when { input.preference < 0 -> .7f; input.preference > 0 -> 1.4f; else -> 1f } }
    if (room == null) return if (input.verdict == Verdict.Critical) CRITICAL_FLOOR else PHONE_BRIGHTNESS
    var level = room
    if (input.verdict == Verdict.Attention) level += NEEDS_YOU_STEP
    if (input.verdict == Verdict.Critical) level = maxOf(level, CRITICAL_FLOOR)
    if (!input.glance) level = maxOf(level, IN_USE_FLOOR)
    return level.coerceIn(.02f, 1f)
}

/** Small drifts in the room's light are not worth a visible change. */
internal fun settledBrightness(current: Float, wanted: Float): Float =
    if (current < 0 || wanted < 0 || wanted == NIGHT_BRIGHTNESS || current == NIGHT_BRIGHTNESS || abs(current - wanted) >= .04f) wanted else current

/** Applies the rules to Iris's window. Outside Iris the phone's own brightness is untouched. */
@Composable
internal fun ScreenBrightness(prefs: SharedPreferences, glance: Boolean) {
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val hour by produceState(LocalTime.now().hour) { while (true) { delay(15_000); value = LocalTime.now().hour } }
    val automatic = remember(revision) { prefs.getBoolean("followRoomLight", true) }
    val lux = if (automatic) rememberRoomLux() else null
    val verdict = currentVerdict().verdict
    val night = remember(revision, hour, verdict) { isNightNow(prefs, hour, verdict) }
    val wanted = when {
        automatic -> brightnessFor(BrightnessInput(lux, verdict, night, glance, prefs.getInt("brightnessLevel", 0)))
        night && glance -> NIGHT_BRIGHTNESS
        else -> PHONE_BRIGHTNESS
    }
    var applied by remember { mutableFloatStateOf(PHONE_BRIGHTNESS) }
    LaunchedEffect(wanted, glance) { applied = if (applied < 0) wanted else settledBrightness(applied, wanted) }
    val activity = androidx.activity.compose.LocalActivity.current
    // The light follows the picture into the night and out of it; everything else is immediate.
    val byClock = remember(revision, hour) { isNightByClock(prefs, hour) }
    val fade = remember { object { var byClock = byClock; var until = 0L; var level = PHONE_BRIGHTNESS } }
    if (fade.byClock != byClock) { fade.byClock = byClock; fade.until = SystemClock.elapsedRealtime() + NIGHT_FADE_MS }
    val inUse by rememberUpdatedState(!glance || verdict == Verdict.Critical)
    LaunchedEffect(applied, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        fun set(level: Float) { fade.level = level; window.attributes = window.attributes.apply { screenBrightness = level } }
        val from = fade.level
        val time = when {
            inUse || from <= 0 || applied <= 0 -> 0L
            else -> maxOf(fade.until - SystemClock.elapsedRealtime(), if (applied == NIGHT_BRIGHTNESS) NIGHT_RETURN_MS else 0L)
        }
        val steps = (time / BRIGHTNESS_STEP_MS).toInt()
        for (step in 1 until steps) { set(fadedBrightness(from, applied, step.toFloat() / steps)); delay(BRIGHTNESS_STEP_MS) }
        set(applied)
    }
}

private const val BRIGHTNESS_STEP_MS = 100L

/** Equal steps to the eye rather than to the panel. */
internal fun fadedBrightness(from: Float, to: Float, part: Float): Float = from * (to / from).pow(part)

/** Whether it is night by the clock alone. */
internal fun isNightByClock(prefs: SharedPreferences, hour: Int): Boolean =
    prefs.getBoolean("nightMode", true) && isNightHour(hour, prefs.getInt("nightStart", 23), prefs.getInt("nightEnd", 7))

/** Whether the glance shows its night view: inside the night hours, unless a critical incident may wake it. */
internal fun isNightNow(prefs: SharedPreferences, hour: Int, verdict: Verdict): Boolean =
    isNightByClock(prefs, hour) && !(verdict == Verdict.Critical && prefs.getBoolean("wakeOnCritical", true))

/** Ambient light in lux from the phone's sensor, smoothed; null when the phone has none. Off while Iris is hidden. */
@Composable
private fun rememberRoomLux(): Float? {
    val context = LocalContext.current
    var lux by remember { mutableStateOf<Float?>(null) }
    LifecycleStartEffect(context) {
        val manager = context.getSystemService(android.content.Context.SENSOR_SERVICE) as SensorManager
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { val reading = event.values[0]; lux = lux?.let { it * .8f + reading * .2f } ?: reading }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        manager.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        onStopOrDispose { manager.unregisterListener(listener) }
    }
    return lux
}
