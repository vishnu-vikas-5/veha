package com.vishnu.veha.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vishnu.veha.Followed
import com.vishnu.veha.MeshState
import veha.core.DeliveryStatus
import veha.core.PowerMode
import kotlin.math.floor

fun PowerMode.label() = when (this) { PowerMode.SAVER -> "Low"; PowerMode.BALANCED -> "Auto"; PowerMode.ALWAYS_ON -> "High" }

@Composable
fun MeshScreen(state: MeshState, followed: Followed?, power: PowerMode?, onTurnOn: () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(top = topInset(16.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Title("Mesh")
                val t by loop(1800, running = state.running && state.problem == null)
                Row(Modifier.heightIn(min = 34.dp).background(Veha.Dark, CircleShape).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).alpha(1 - 0.6f * swing(t)).background(if (state.running && state.problem == null) Veha.Teal else Veha.Cocoa, CircleShape))
                    T(if (!state.running) "Off" else if (state.problem != null) "Not searching" else if (state.searching) "Live" else "Resting", 13.sp, Veha.Cream, weight = Weight.Medium)
                }
            }
            Graph(state, followed)
        }
        Column(
            Modifier.padding(16.dp, 20.dp).fillMaxWidth().background(Veha.Dark, RoundedCornerShape(28.dp)).padding(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                T(followed?.let { "Message to ${it.name}" } ?: if (state.problem != null) "Cannot carry messages yet" else if (state.running) "Ready to carry messages" else "Relaying is off", 15.sp, Veha.Cream, Modifier.weight(1f), Weight.Semi, lines = 1)
                followed?.message?.let { StatusLine(if (it.status == DeliveryStatus.QUEUED) "Queued" else if (it.status == DeliveryStatus.EXPIRED) "Expired" else statusText(it.status, it.hops), it.status, ink = Veha.Teal) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
                Stat(state.nearby.size.toString(), "${LocalWords.current.devices.replaceFirstChar(Char::uppercase)} nearby", Modifier.weight(1f))
                Stat(state.carried.toString(), "Carried for others", Modifier.weight(1.25f))
                if (power != null) Stat(power.label(), "Power mode", Modifier.weight(1f))
            }
            (state.problem ?: state.note)?.let { T(it, 14.sp, Veha.Cream, Modifier.padding(top = 14.dp)) }
            if (!state.running) Pill("Turn on relaying", onTurnOn, Modifier.fillMaxWidth().padding(top = 18.dp), Veha.Teal, Veha.Dark)
        }
    }

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) = Column(modifier) {
    T(value, 28.sp, Veha.Cream, weight = Weight.Bold, height = 1.2.em, tracking = (-0.02).em, lines = 1)
    T(label, 12.sp, Veha.Teal, Modifier.padding(top = 2.dp))
}

// Positions on a 390 x 360 board, all inside the teal disc. They are places to draw, not real directions.
private const val DISC = 172f
private val YOU = Offset(195f, 180f)
private val DEST = Offset(260f, 88f)
private val RELAY = Offset(128f, 112f)
private val PLACES = listOf(Offset(70f, 128f), Offset(328f, 145f), Offset(305f, 258f), Offset(98f, 275f), Offset(52f, 196f),
    Offset(195f, 318f), Offset(338f, 205f), Offset(155f, 45f), Offset(148f, 305f), Offset(250f, 305f))

@Composable
private fun Graph(state: MeshState, followed: Followed?) {
    val status = followed?.message?.status
    val delivered = status == DeliveryStatus.DELIVERED
    val relayed = status == DeliveryStatus.RELAYED
    val hopCount = followed?.message?.hops ?: 0
    val viaRelay = relayed || (delivered && hopCount > 1)
    // Keep each phone in one place for as long as it is around.
    val places = remember { HashMap<String, Int>() }
    places.keys.retainAll(state.nearby.toSet())
    val others = state.nearby.filter { it != followed?.handedTo || !viaRelay }
    for (alias in others) if (alias !in places) places[alias] = PLACES.indices.firstOrNull { it !in places.values } ?: continue
    val arrive = remember { HashMap<String, Animatable<Float, *>>() }
    arrive.keys.retainAll(state.nearby.toSet())
    val still = LocalStill.current
    for (alias in others) {
        val a = arrive.getOrPut(alias) { Animatable(if (still) 1f else 0f) }
        LaunchedEffect(alias) { a.animateTo(1f, tween(700)) }
    }
    val travel by loop(3200, rest = 0.45f, running = relayed || delivered)
    val radar by loop(3200, rest = 0.6f, running = state.searching)
    val measurer = rememberTextMeasurer()
    val label = style(13.sp, Veha.Dark, Weight.Semi)
    val around = nearbyText(state.nearby.size)
    val words = buildString {
        append("You at the centre, $around. ")
        followed?.let { append("Message to ${it.name}: ${statusText(it.message.status, hopCount)}.") }
    }
    // Smaller on short phones, so the card below stays visible.
    val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val share = if (tall in 1.dp..720.dp) 0.8f else 1f
    Canvas(Modifier.fillMaxWidth(share).aspectRatio(390f / 360f).semantics { contentDescription = words }) {
        val k = size.width / 390f
        scale(k, k, Offset.Zero) {
            drawCircle(Veha.Teal, DISC, YOU)
            drawCircle(Veha.Cream, 146f, YOU, style = Stroke(1.5f, pathEffect = dashed(3f, 6f)))
            drawCircle(Veha.Cream, 98f, YOU, style = Stroke(1.5f, pathEffect = dashed(3f, 6f)))
            drawCircle(Veha.Cocoa, 52f, YOU, alpha = .45f)
            for (alias in others) places[alias]?.let { line(Veha.Cream, YOU, PLACES[it], 1.5f, if (alias in state.connected) 1f else 0.35f) }

            // Solid lines are hops this phone knows about. Dashes mean the rest of the route is unknown.
            val route = when {
                viaRelay -> listOf(YOU, RELAY, DEST)
                delivered -> listOf(YOU, DEST)
                else -> emptyList()
            }
            route.zipWithNext().forEachIndexed { i, (a, b) -> line(Veha.Dark, a, b, 3.5f, dash = if (relayed && i == 1) dashed(2f, 9f) else null) }

            for (alias in others) places[alias]?.let {
                val s = arrive[alias]?.value ?: 1f
                if (s < 1f) drawCircle(Veha.Cream, 9f + 16f * s, PLACES[it], alpha = 0.7f * (1 - s))
                drawCircle(Veha.Cream, 9f * s.coerceAtLeast(0.2f), PLACES[it])
            }
            val knownLinks = if (relayed) 1 else route.size - 1
            val at = travel(travel, knownLinks)
            if (viaRelay) {
                if (at == 1f) drawCircle(Veha.Cream, 21f, RELAY, alpha = .45f)
                drawCircle(Veha.Dark, 13f, RELAY); drawCircle(Veha.Teal, 4.5f, RELAY)
            }
            if (followed != null) {
                drawCircle(if (delivered && at >= knownLinks) Veha.Cream else Veha.Dark, 24f, DEST, alpha = .5f, style = Stroke(2f))
                drawCircle(Veha.Cream, 14f, DEST); drawCircle(Veha.Dark, 14f, DEST, style = Stroke(3f))
                name(measurer, followed.name, DEST - Offset(0f, 36f), label, k)
            }
            if (state.searching && !still) drawCircle(Veha.Dark, 44f * (0.3f + 0.7f * radar), YOU, alpha = 0.7f * (1 - radar), style = Stroke(2f))
            drawCircle(Veha.Dark, 20f, YOU); drawCircle(Veha.Teal, 7f, YOU)
            name(measurer, "You", YOU + Offset(0f, 68f), label, k)
            if (route.isNotEmpty() && !still) {
                val leg = floor(at).toInt().coerceAtMost(knownLinks - 1)
                val p = route[leg] + (route[leg + 1] - route[leg]) * (at - leg)
                drawCircle(Veha.Cream, 6.5f, p); drawCircle(Veha.Dark, 6.5f, p, style = Stroke(3f))
            }
        }
    }
}

/** First link during 0 to 45% of the loop, the next during 50 to 94%, with short rests between. */
private fun travel(t: Float, links: Int): Float {
    fun ease(x: Float) = swing(x.coerceIn(0f, 1f) / 2)
    return if (t < 0.5f || links < 2) ease(t / 0.45f) else 1 + ease((t - 0.5f) / 0.44f)
}

/** Text is measured in real pixels, so undo the board's scale while drawing it. */
private fun DrawScope.name(measurer: TextMeasurer, text: String, center: Offset, style: TextStyle, k: Float) {
    val laid = measurer.measure(text.let { if (it.length > 18) it.take(17) + "…" else it }, style, maxLines = 1)
    scale(1 / k, 1 / k, center) { drawText(laid, topLeft = center - Offset(laid.size.width / 2f, laid.size.height / 2f)) }
}
