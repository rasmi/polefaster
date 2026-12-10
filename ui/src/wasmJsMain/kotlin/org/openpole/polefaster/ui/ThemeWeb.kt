package org.openpole.polefaster.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.platform.Font

/** Inter once the web app has loaded it ([useSkyFont]); the browser's default until then. */
private var webSkyFont: FontFamily = FontFamily.Default

actual val SkyFont: FontFamily get() = webSkyFont

/** Uses [inter] (the bytes of inter.ttf, a variable font) for every screen. Call before the first one. */
fun useSkyFont(inter: ByteArray) {
    webSkyFont = FontFamily(SkyWeights.map { w ->
        Font("Inter-${w.weight}", inter, w, FontStyle.Normal, FontVariation.Settings(FontVariation.weight(w.weight)))
    })
}
