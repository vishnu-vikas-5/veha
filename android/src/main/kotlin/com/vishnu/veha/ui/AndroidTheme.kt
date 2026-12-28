package com.vishnu.veha.ui

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontStyle
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontFamily
import com.vishnu.veha.R
import android.graphics.fonts.FontFamily as PlatformFamily

/** Plus Jakarta Sans with the bundled Noto Sans Tamil behind it, so Tamil works in every text. */
object AndroidFonts {
    fun typeface(res: Resources, weight: Int): Typeface {
        fun face(id: Int, axes: String) = PlatformFamily.Builder(
            Font.Builder(res, id).setWeight(weight).setFontVariationSettings(axes).build(),
        ).build()
        return Typeface.CustomFallbackBuilder(face(R.font.plus_jakarta_sans, "'wght' $weight"))
            .addCustomFallback(face(R.font.noto_sans_tamil, "'wght' $weight, 'wdth' 100"))
            .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
    }

    fun load(res: Resources): Fonts {
        fun family(weight: Int) = FontFamily(typeface(res, weight))
        return Fonts(family(400), family(500), family(600), family(700))
    }
}

@Composable
fun VehaTheme(still: Boolean? = null, content: @Composable () -> Unit) {
    val res = LocalResources.current
    val resolver = LocalContext.current.contentResolver
    val fonts = remember(res) { AndroidFonts.load(res) }
    val quiet = still ?: remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(LocalFonts provides fonts, LocalStill provides quiet, content = content)
}
