@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.olympus.desk

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

private fun variable(resource: Int) = FontFamily(listOf(400, 500, 600, 700).map { weight ->
    Font(resource, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
})

/** Headings, numerals and body text. */
internal val Geist = variable(R.font.geist)

/** Resource names, namespaces and logs. */
internal val GeistMono = variable(R.font.geist_mono)

/** Fixed-width digits, so clocks and counters don't shift as they change. */
internal const val TabularNumbers = "tnum"
