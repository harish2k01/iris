package dev.olympus.desk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** The two icons Iris needs, drawn so they don't depend on system fonts. */
@Composable internal fun LabGlyph(kind: String, color: Color, size: Dp = 24.dp, decorative: Boolean = false) {
 Canvas(Modifier.size(size).then(if (decorative) Modifier else Modifier.semantics { contentDescription = kind })) {
  val u = this.size.width / 24f
  fun line(x: Float, y: Float, a: Float, b: Float) = drawLine(color, Offset(x * u, y * u), Offset(a * u, b * u), 1.65f * u, StrokeCap.Round)
  when (kind) {
   "Back" -> { line(15f, 4f, 7f, 12f); line(7f, 12f, 15f, 20f) }
   "Sliders" -> {
    line(4f, 7f, 20f, 7f); line(16f, 5f, 16f, 9f)
    line(4f, 17f, 20f, 17f); line(8f, 15f, 8f, 19f)
   }
  }
 }
}
