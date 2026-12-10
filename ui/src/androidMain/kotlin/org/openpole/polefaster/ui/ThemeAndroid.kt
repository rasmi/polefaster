package org.openpole.polefaster.ui

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation

actual val SkyFont: FontFamily = FontFamily(
    SkyWeights.map { Font(R.font.inter, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)
