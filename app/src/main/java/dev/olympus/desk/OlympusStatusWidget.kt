package dev.olympus.desk

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.olympus.desk.data.LiveRepository
import java.time.Instant

/** What a widget last heard. It says "Unknown" once that is too old to vouch for. */
internal data class WidgetState(val verdict: Verdict, val incidents: List<String>, val health: Map<LabDomain, DomainHealth>, val figures: String, val at: Long) {
    fun shownAt(now: Long): WidgetState =
        if (at > 0 && now - at <= WIDGET_FRESH_MS) this
        else copy(verdict = Verdict.Unknown, incidents = emptyList(), health = LabDomain.entries.associateWith { DomainHealth.Unknown }, figures = "")

    val headline: String get() = when {
        verdict == Verdict.Calm -> "All clear"
        verdict == Verdict.Unknown -> "Unknown"
        incidents.size == 1 -> "1 needs you"
        else -> "${incidents.size} need you"
    }

    fun encode(): String = listOf(verdict.name, at.toString(), LabDomain.entries.joinToString(",") { (health[it] ?: DomainHealth.Unknown).name }, figures, incidents.joinToString("\u001f")).joinToString("\u001e")

    companion object {
        val none = WidgetState(Verdict.Unknown, emptyList(), emptyMap(), "", 0)
        fun decode(text: String?): WidgetState = runCatching {
            val (verdict, at, health, figures, incidents) = text!!.split('\u001e')
            WidgetState(Verdict.valueOf(verdict), incidents.split('\u001f').filter(String::isNotEmpty),
                LabDomain.entries.zip(health.split(',').map(DomainHealth::valueOf)).toMap(), figures, at.toLong())
        }.getOrDefault(none)
    }
}

/** Android refreshes a widget every half hour at best, so a snapshot is trusted a little longer than that. */
internal const val WIDGET_FRESH_MS = 45 * 60_000L

open class OlympusStatusWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        render(context, manager, id)
    }

    companion object {
        private fun data(context: Context) = context.getSharedPreferences("status-widget", Context.MODE_PRIVATE)

        internal fun publish(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = listOf(OlympusStatusWidget::class.java, OlympusExpandedStatusWidget::class.java, OlympusLockScreenWidget::class.java)
                .flatMap { manager.getAppWidgetIds(ComponentName(context, it)).toList() }
            if (ids.isEmpty()) return
            val now = Instant.now()
            val state = currentVerdict()
            val figures = listOfNotNull(LiveRepository.cpuPercent?.let { "CPU ${clusterPercentage(it)}" }, LiveRepository.memoryPercent?.let { "memory ${clusterPercentage(it)}" }).joinToString(" · ")
            // The time is when the figures were read, to the minute: a widget need not redraw every few seconds.
            val at = runCatching { Instant.parse(LiveRepository.time).toEpochMilli() / 60_000 * 60_000 }.getOrDefault(0)
            val encoded = WidgetState(state.verdict, state.incidents.map(::glanceTitle), currentHealth(now), figures, at).encode()
            if (data(context).getString("state", null) == encoded) return
            data(context).edit().clear().putString("state", encoded).apply()
            ids.forEach { render(context, manager, it) }
        }

        private fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val state = WidgetState.decode(data(context).getString("state", null)).shownAt(System.currentTimeMillis())
            val options = manager.getAppWidgetOptions(id)
            val lockScreen = manager.getAppWidgetInfo(id)?.provider?.className == OlympusLockScreenWidget::class.java.name
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            manager.updateAppWidget(id, widgetViews(context, state, widgetShape(width, height, lockScreen)))
        }
    }
}

class OlympusExpandedStatusWidget : OlympusStatusWidget()

class OlympusLockScreenWidget : OlympusStatusWidget()

internal enum class WidgetShape { Line, Square, Wide }

/** Which layout fits: a line one cell high, a square, or the wide overview. */
internal fun widgetShape(width: Int, height: Int, lockScreen: Boolean): WidgetShape = when {
    lockScreen || height in 1..99 || height == 0 -> WidgetShape.Line
    width >= 220 -> WidgetShape.Wide
    else -> WidgetShape.Square
}

internal fun widgetViews(context: Context, state: WidgetState, shape: WidgetShape): RemoteViews {
    val views = RemoteViews(context.packageName, when (shape) { WidgetShape.Line -> R.layout.olympus_widget; WidgetShape.Square -> R.layout.olympus_widget_square; WidgetShape.Wide -> R.layout.olympus_widget_wide })
    val ring = (when (shape) { WidgetShape.Line -> 40; WidgetShape.Square -> 84; WidgetShape.Wide -> 100 } * context.resources.displayMetrics.density).toInt()
    views.setImageViewBitmap(R.id.widget_ring, widgetRing(state, ring))
    views.setTextViewText(R.id.widget_verdict, state.headline)
    views.setTextColor(R.id.widget_verdict, glanceAccent(state.verdict).toArgb())
    val time = if (state.at > 0) localTime(Instant.ofEpochMilli(state.at).toString()).substringAfter("· ").substringBeforeLast(':') else ""
    val stamp = when {
        state.at <= 0 -> "Open Iris to update"
        state.verdict == Verdict.Unknown -> "Last heard $time"
        else -> "Updated $time"
    }
    views.setTextViewText(R.id.widget_time, stamp)
    if (shape == WidgetShape.Wide) {
        val lines = state.incidents.take(2).toMutableList()
        if (state.incidents.size > 2) lines[1] = "+${state.incidents.size - 1} more"
        if (lines.isEmpty() && state.figures.isNotBlank()) lines += state.figures
        views.setTextViewText(R.id.widget_details, lines.joinToString("\n"))
        views.setViewVisibility(R.id.widget_details, if (lines.isEmpty()) View.GONE else View.VISIBLE)
    }
    views.setContentDescription(R.id.widget_body, listOf("Iris", state.headline, state.incidents.joinToString(), stamp).filter(String::isNotBlank).joinToString(". "))
    views.setOnClickPendingIntent(R.id.widget_body, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    return views
}

/** The glance's ring, with a tick, a count or a question mark where the clock would be. */
internal fun widgetRing(state: WidgetState, side: Int): Bitmap {
    val image = ImageBitmap(side, side)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
        drawIrisRing(state.health, night = false, bold = true)
        val s = size.minDimension
        if (state.verdict == Verdict.Calm) drawPath(Path().apply { moveTo(s * .34f, s * .52f); lineTo(s * .45f, s * .63f); lineTo(s * .67f, s * .39f) }, Glance.ok, style = Stroke(s * .075f, cap = StrokeCap.Round))
        else drawContext.canvas.nativeCanvas.drawText(if (state.verdict == Verdict.Unknown) "?" else state.incidents.size.coerceAtMost(99).toString(), center.x, center.y + s * .125f,
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = glanceAccent(state.verdict).toArgb(); textSize = s * .36f; textAlign = android.graphics.Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD })
    }
    return image.asAndroidBitmap()
}
