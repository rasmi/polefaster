package org.openpole.polefaster.ui

import androidx.compose.ui.text.font.FontFamily

/** Set by the web app once it has loaded Inter, before the first screen. */
var webSkyFont: FontFamily = FontFamily.Default

actual val SkyFont: FontFamily get() = webSkyFont
