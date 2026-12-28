package com.vishnu.veha.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import veha.core.DeliveryStatus

// ---- logo ----

enum class MarkOn(val main: Color, val stroke: Color, val dest: Color, val outline: Color?, val ground: Color) {
    /** Follows the approved logo sheet: the whole V is dark on cream, and the destination is teal. */
    CREAM(Veha.Dark, Veha.Dark, Veha.Teal, Veha.Dark, Veha.Cream),
    TEAL(Veha.Dark, Veha.Cream, Veha.Cream, Veha.Dark, Veha.Teal),
    DARK(Veha.Cream, Veha.Teal, Veha.Teal, null, Veha.Dark),
    COCOA(Veha.Cream, Veha.Teal, Veha.Teal, null, Veha.Cocoa),
}

/** [burst] runs 0 to 1 once after a successful unlock. */
@Composable
fun Mark(size: Dp, on: MarkOn, modifier: Modifier = Modifier, rings: Boolean = true, burst: Float = 0f) {
    val t by loop(6400, rest = 0.25f, running = rings)
    Canvas(modifier.size(size).semantics { contentDescription = "Veha" }) {
        val k = this.size.width / 120f
        scale(k, k, Offset.Zero) {
            val dest = Offset(92f, 32f)
            if (rings) {
                val s = swing(t)
                drawCircle(on.stroke, 23f * (0.9f + 0.25f * s), dest, alpha = 0.5f * (0.9f - 0.6f * s), style = Stroke(2.5f))
                drawCircle(on.stroke, 16f, dest, alpha = 0.85f, style = Stroke(2.5f))
            }
            if (burst > 0f && burst < 1f) drawCircle(on.stroke, 16f + 150f * burst, dest, alpha = 0.8f * (1 - burst), style = Stroke(4f * (1 - burst) + 1f))
            val v = Path().apply { moveTo(20f, 32f); lineTo(56f, 92f); lineTo(92f, 32f) }
            drawPath(v, Brush.linearGradient(0f to on.main, 0.5f to on.main, 0.66f to on.stroke, 1f to on.stroke, start = Offset(20f, 0f), end = Offset(92f, 0f)),
                style = Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(on.main, 10f, Offset(20f, 32f))
            drawCircle(on.main, 12f, Offset(56f, 92f))
            drawCircle(on.ground, 4.5f, Offset(56f, 92f))
            drawCircle(on.dest, 10f, dest)
            on.outline?.let { drawCircle(it, 10f, dest, style = Stroke(3.5f)) }
        }
    }
}

// ---- icons, on the design's 24-unit grid ----

enum class Glyph(val d: String) {
    Chats("M5 6h14v10H10l-4 3v-3H5z"),
    Mesh("M8 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M20 8a2 2 0 1 1-4 0a2 2 0 1 1 4 0M14 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0M8 7.5l8 .5M7 9l4 6M17 10l-4 5"),
    Contacts("M15.5 9a3.5 3.5 0 1 1-7 0a3.5 3.5 0 1 1 7 0M5 19c1-3.5 4-5 7-5s6 1.5 7 5"),
    Settings("M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0M12 4v2M12 18v2M4 12h2M18 12h2M6.3 6.3l1.4 1.4M16.3 16.3l1.4 1.4M17.7 6.3l-1.4 1.4M7.7 16.3l-1.4 1.4"),
    Search("M17.5 11a6.5 6.5 0 1 1-13 0a6.5 6.5 0 1 1 13 0M16 16l4 4"),
    Plus("M12 5v14M5 12h14"),
    Back("M15 5l-7 7 7 7"),
    Send("M5 12h13M13 6l6 6-6 6"),
    Lock("M7 11h10a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2zM8 11V8a4 4 0 0 1 8 0v3"),
    Delete("M9 6h11v12H9l-5-6zM12.5 9.5l4 5M16.5 9.5l-4 5"),
    Finger("M7 11a5 5 0 0 1 10 0v2M5 9a7 7 0 0 1 14 0v4M12 11v5a3 3 0 0 1-3 3M9 12v3"),
    Shield("M12 4l7 3v5c0 4-3 7-7 8c-4-1-7-4-7-8V7zM9 12l2 2 4-4"),
    Unchecked("M12 4l7 3v5c0 4-3 7-7 8c-4-1-7-4-7-8V7zM9 12h6"),
    Code("M5 5h5v5H5zM14 5h5v5h-5zM5 14h5v5H5zM14 14h2v2M19 14v5h-5"),
    Scan("M5 9V5h4M15 5h4v4M19 15v4h-4M9 19H5v-4M5 12h14"),
    Next("M9 5l7 7-7 7"),
    Alert("M12 5l8 14H4zM12 10v4M12 16.5v.5"),
}

@Composable
fun Icon(glyph: Glyph, color: Color, size: Dp = 24.dp, stroke: Float = 1.9f) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.d).toPath() }
    Canvas(Modifier.size(size)) {
        val k = this.size.width / 24f
        scale(k, k, Offset.Zero) { drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

// ---- status: a shape and a word, never colour alone ----

fun hops(n: Int) = if (n == 1) "1 hop" else "$n hops"

@Composable
fun statusText(status: DeliveryStatus, hops: Int) = when (status) {
    DeliveryStatus.QUEUED -> "Queued · waiting for a ${LocalWords.current.device}"
    DeliveryStatus.RELAYED -> "Relayed · ${hops(hops)}"
    DeliveryStatus.DELIVERED -> "Delivered · ${hops(hops)}"
    DeliveryStatus.EXPIRED -> "Expired · not delivered"
}

@Composable
fun StatusDot(status: DeliveryStatus, ink: Color = Veha.Dark, size: Dp = 9.dp) {
    val glow = remember { Animatable(0f) }
    var last by remember { mutableStateOf(status) }
    val still = LocalStill.current
    LaunchedEffect(status) {
        val finished = last != status && status == DeliveryStatus.DELIVERED
        last = status
        if (finished && !still) { glow.snapTo(1f); glow.animateTo(0f, tween(900)) }
    }
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        if (glow.value > 0f) drawCircle(ink, r * (1 + 1.6f * (1 - glow.value)), alpha = 0.4f * glow.value)
        val w = 1.5.dp.toPx()
        when (status) {
            DeliveryStatus.DELIVERED -> drawCircle(ink, r)
            DeliveryStatus.RELAYED -> {
                drawArc(Veha.Teal, 90f, 180f, true, Offset.Zero, this.size)
                drawCircle(ink, r - w / 2, style = Stroke(w))
            }
            DeliveryStatus.QUEUED -> drawCircle(ink, r - w / 2, style = Stroke(w))
            DeliveryStatus.EXPIRED -> {
                drawCircle(ink, r - w / 2, style = Stroke(w))
                drawLine(ink, Offset(r * 0.6f, r * 1.4f), Offset(r * 1.4f, r * 0.6f), w)
            }
        }
    }
}

@Composable
fun StatusLine(text: String, status: DeliveryStatus, modifier: Modifier = Modifier, size: TextUnit = 12.sp, ink: Color = Veha.Dark, weight: Weight = Weight.Medium) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { StatusDot(status, ink); T(text, size, ink, weight = weight, lines = 1) }

// ---- building blocks ----

/** Room for the status bar plus the design's spacing. */
@Composable
fun topInset(extra: Dp = 14.dp): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().coerceAtLeast(24.dp) + extra

@Composable
fun bottomInset(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun Hero(modifier: Modifier = Modifier, color: Color = Veha.Teal, corner: Dp = 36.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(color, RoundedCornerShape(bottomStart = corner, bottomEnd = corner)).padding(20.dp, topInset(), 20.dp, 22.dp), content = content)

@Composable
fun Avatar(name: String, size: Dp, on: Color, modifier: Modifier = Modifier) =
    Box(modifier.size(size).background(on, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
        T(initial(name), (size.value * 0.4f).sp, if (on == Veha.Teal) Veha.Dark else Veha.Cream, weight = Weight.Bold)
    }

/** Each contact keeps one of the two avatar colours. */
fun avatarColor(contactId: String) = if (contactId.sumOf { it.code } % 2 == 0) Veha.Cocoa else Veha.Teal

/** The first letter as a reader sees it, so a Tamil vowel sign stays with its consonant. */
fun initial(name: String): String {
    val text = name.trim()
    if (text.isEmpty()) return "?"
    val it = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
    return text.substring(0, it.next()).uppercase()
}

@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color = Veha.Cocoa, ink: Color = Veha.Cream, glyph: Glyph? = null, enabled: Boolean = true) =
    Row(
        modifier.heightIn(min = 52.dp).clip(CircleShape).background(if (enabled) fill else Veha.Line)
            .then(if (fill == Veha.Card) Modifier.border(1.5.dp, Veha.Line, CircleShape) else Modifier)
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        glyph?.let { Icon(it, if (fill == Veha.Teal) Veha.Dark else Veha.Teal, 20.dp) }
        T(text, 15.sp, if (enabled) ink else Veha.Cocoa, weight = Weight.Semi, align = TextAlign.Center)
    }

@Composable
fun RoundIcon(glyph: Glyph, label: String, ink: Color, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Color = Color.Transparent, size: Dp = 48.dp, icon: Dp = 24.dp, stroke: Float = 2f) =
    Box(modifier.size(size).clip(CircleShape).background(fill).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Icon(glyph, ink, icon, stroke)
    }

@Composable
fun CardBox(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, selected: Boolean = false, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Veha.Card).border(if (selected) 2.5.dp else 1.5.dp, if (selected) Veha.Dark else Veha.Line, RoundedCornerShape(24.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp, 14.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically, content,
)

/** Uses the bundled Tamil font while typing, where the platform needs telling. */
@Composable
private fun tamilInput(): VisualTransformation {
    if (LocalFonts.current.tamil == null) return VisualTransformation.None
    val fonts = LocalFonts.current
    return remember(fonts) { VisualTransformation { TransformedText(markTamil(it.text, fonts.tamil!!, Weight.Regular), OffsetMapping.Identity) } }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, fill: Color = Veha.Card, ink: Color = Veha.Dark,
    hintInk: Color = Veha.Cocoa, corner: Dp = 16.dp, lines: Int = 1, glyph: Glyph? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default, hidden: VisualTransformation? = null,
) = BasicTextField(
    value, onChange, modifier.semantics { contentDescription = hint }, textStyle = style(15.sp, ink), maxLines = lines, singleLine = lines == 1,
    cursorBrush = SolidColor(ink), keyboardOptions = keyboard, visualTransformation = hidden ?: tamilInput(),
) { inner ->
    Row(
        Modifier.heightIn(min = 50.dp).background(fill, RoundedCornerShape(corner)).padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        glyph?.let { Icon(it, hintInk, 18.dp, 1.8f) }
        Box(Modifier.weight(1f)) { if (value.isEmpty()) T(hint, 15.sp, hintInk, Modifier.clearAndSetSemantics {}, lines = 1); inner() }
    }
}

enum class Tab(val label: String, val glyph: Glyph) { CHATS("Chats", Glyph.Chats), MESH("Mesh", Glyph.Mesh), CONTACTS("Contacts", Glyph.Contacts), SETTINGS("Settings", Glyph.Settings) }

@Composable
fun BottomBar(current: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().background(Veha.Dark, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 10.dp + bottomInset().coerceAtLeast(8.dp)),
) {
    for (tab in Tab.entries) {
        val on = tab == current
        Column(
            Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Tab) { onSelect(tab) }.semantics { selected = on },
            Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(56.dp, 30.dp).background(if (on) Veha.Teal else Color.Transparent, CircleShape), Alignment.Center) {
                Icon(tab.glyph, if (on) Veha.Dark else Veha.Cream)
            }
            T(tab.label, 11.sp, if (on) Veha.Teal else Veha.Cream, weight = if (on) Weight.Semi else Weight.Regular, lines = 1)
        }
    }
}

fun DrawScope.dashed(on: Float, off: Float) = PathEffect.dashPathEffect(floatArrayOf(on, off))
fun DrawScope.line(color: Color, a: Offset, b: Offset, width: Float, alpha: Float = 1f, dash: PathEffect? = null) =
    drawLine(color, a, b, width, StrokeCap.Round, dash, alpha)

/** One ripple across the whole screen, then gone. */
@Composable
fun Burst(progress: Float) = Canvas(Modifier.fillMaxSize()) {
    val center = Offset(size.width * 0.58f, 170.dp.toPx())
    drawCircle(Veha.Teal, size.height * progress, center, alpha = 1 - progress)
    drawCircle(Veha.Cream, size.height * progress * 0.86f, center, alpha = 0.8f * (1 - progress), style = Stroke(6.dp.toPx() * (1 - progress)))
}
