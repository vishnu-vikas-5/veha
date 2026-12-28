package com.vishnu.veha.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** The only colours in the app. */
object Veha {
    val Cream = Color(0xFFFFF0DE)
    val Teal = Color(0xFF96C1C5)
    val Cocoa = Color(0xFF694A47)
    val Dark = Color(0xFF483432)
    val Card = Color(0xFFFFF8EE)
    val Line = Color(0xFFE8D3B6)
}

/** Each platform builds these from the bundled Plus Jakarta Sans and Noto Sans Tamil. */
class Fonts(
    val regular: FontFamily, val medium: FontFamily, val semi: FontFamily, val bold: FontFamily,
    /** Set only where a font cannot carry its own fallback. Tamil is then marked up piece by piece. */
    val tamil: ((Weight) -> FontFamily)? = null,
)

/** Words that differ between a phone and a laptop. */
class Words(val secret: String, val device: String, val devices: String)

val LocalWords = staticCompositionLocalOf { Words("PIN", "phone", "phones") }

val LocalFonts = staticCompositionLocalOf<Fonts> { error("no fonts") }

/** True when the system asks for no animation. Everything decorative then stands still. */
val LocalStill = staticCompositionLocalOf { false }

enum class Weight { Regular, Medium, Semi, Bold }

@Composable
fun T(
    text: String, size: TextUnit, color: Color = Veha.Dark, modifier: Modifier = Modifier, weight: Weight = Weight.Regular,
    lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified, height: TextUnit = 1.4.em, tracking: TextUnit = 0.sp,
) = BasicText(marked(text, weight), modifier, style(size, color, weight, align, height, tracking), maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun style(
    size: TextUnit, color: Color = Veha.Dark, weight: Weight = Weight.Regular, align: TextAlign = TextAlign.Unspecified,
    height: TextUnit = 1.4.em, tracking: TextUnit = 0.sp,
): TextStyle {
    val f = LocalFonts.current
    val family = when (weight) { Weight.Regular -> f.regular; Weight.Medium -> f.medium; Weight.Semi -> f.semi; Weight.Bold -> f.bold }
    return TextStyle(color = color, fontSize = size, fontFamily = family, textAlign = align, lineHeight = height, letterSpacing = tracking)
}

private val TAMIL = Regex("[\\u0B80-\\u0BFF\\u200C\\u200D]+")

/** Gives runs of Tamil the bundled Tamil font where [Fonts.tamil] asks for it. */
@Composable
fun marked(text: String, weight: Weight): AnnotatedString {
    val tamil = LocalFonts.current.tamil ?: return AnnotatedString(text)
    return remember(text, weight, tamil) { markTamil(text, tamil, weight) }
}

fun markTamil(text: String, tamil: (Weight) -> FontFamily, weight: Weight) =
    AnnotatedString(text, TAMIL.findAll(text).map { AnnotatedString.Range(SpanStyle(fontFamily = tamil(weight)), it.range.first, it.range.last + 1) }.toList())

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
