package com.vishnu.veha.ui

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontStyle
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vishnu.veha.R
import kotlinx.coroutines.delay
import android.graphics.fonts.FontFamily as PlatformFamily

/** The only colours in the app. */
object Veha {
    val Cream = Color(0xFFFFF0DE)
    val Teal = Color(0xFF96C1C5)
    val Cocoa = Color(0xFF694A47)
    val Dark = Color(0xFF483432)
    val Card = Color(0xFFFFF8EE)
    val Line = Color(0xFFE8D3B6)
}

/** Plus Jakarta Sans with the bundled Noto Sans Tamil behind it, so Tamil works in every text. */
class Fonts(res: Resources) {
    val regular = family(res, 400)
    val medium = family(res, 500)
    val semi = family(res, 600)
    val bold = family(res, 700)

    private fun family(res: Resources, weight: Int) = FontFamily(typeface(res, weight))

    companion object {
        fun typeface(res: Resources, weight: Int): Typeface {
            fun face(id: Int, axes: String) = PlatformFamily.Builder(
                Font.Builder(res, id).setWeight(weight).setFontVariationSettings(axes).build(),
            ).build()
            return Typeface.CustomFallbackBuilder(face(R.font.plus_jakarta_sans, "'wght' $weight"))
                .addCustomFallback(face(R.font.noto_sans_tamil, "'wght' $weight, 'wdth' 100"))
                .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
        }
    }
}

val LocalFonts = staticCompositionLocalOf<Fonts> { error("no fonts") }

/** True when the system asks for no animation. Everything decorative then stands still. */
val LocalStill = staticCompositionLocalOf { false }

@Composable
fun VehaTheme(still: Boolean? = null, content: @Composable () -> Unit) {
    val res = LocalResources.current
    val resolver = LocalContext.current.contentResolver
    val fonts = remember(res) { Fonts(res) }
    val quiet = still ?: remember { android.provider.Settings.Global.getFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    CompositionLocalProvider(LocalFonts provides fonts, LocalStill provides quiet, content = content)
}

enum class Weight { Regular, Medium, Semi, Bold }

@Composable
fun T(
    text: String, size: TextUnit, color: Color = Veha.Dark, modifier: Modifier = Modifier, weight: Weight = Weight.Regular,
    lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified, height: TextUnit = 1.4.em, tracking: TextUnit = 0.sp,
) = BasicText(text, modifier, style(size, color, weight, align, height, tracking), maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun style(
    size: TextUnit, color: Color = Veha.Dark, weight: Weight = Weight.Regular, align: TextAlign = TextAlign.Unspecified,
    height: TextUnit = 1.4.em, tracking: TextUnit = 0.sp,
): TextStyle {
    val f = LocalFonts.current
    val family = when (weight) { Weight.Regular -> f.regular; Weight.Medium -> f.medium; Weight.Semi -> f.semi; Weight.Bold -> f.bold }
    return TextStyle(color = color, fontSize = size, fontFamily = family, textAlign = align, lineHeight = height, letterSpacing = tracking)
}

@Composable
fun Title(text: String, size: TextUnit = 34.sp, color: Color = Veha.Dark, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Unspecified) =
    T(text, size, color, modifier, Weight.Bold, align = align, height = 1.12.em, tracking = (-0.04).em)

/**
 * A 0..1 loop for decoration, limited to about 30 frames a second. Compose stops it when the
 * app is in the background or the screen is off. Stays at [rest] when motion is reduced.
 */
@Composable
fun loop(periodMs: Int, rest: Float = 0f, running: Boolean = true): State<Float> {
    val still = LocalStill.current
    val value = remember { mutableFloatStateOf(rest) }
    LaunchedEffect(periodMs, running, still) {
        if (!running || still) { value.floatValue = rest; return@LaunchedEffect }
        val start = withFrameMillis { it }
        while (true) {
            delay(25)
            withFrameMillis { value.floatValue = ((it - start) % periodMs) / periodMs.toFloat() }
        }
    }
    return value
}

/** Turns a 0..1 loop into there-and-back with soft ends. */
fun swing(t: Float): Float = ((1 - kotlin.math.cos(t * 2 * Math.PI)) / 2).toFloat()
