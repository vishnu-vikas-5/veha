package com.vishnu.veha.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import veha.core.Contact
import veha.core.ContactState
import veha.core.DeliveryStatus
import veha.core.Direction
import veha.core.Sealer
import veha.core.StoredMessage

@Composable
fun ConversationScreen(
    contact: Contact, messages: List<StoredMessage>, onBack: (() -> Unit)?, onVerify: () -> Unit, onSend: (String) -> Unit,
    avatar: @Composable () -> Unit = { Avatar(contact.name, 46.dp, Veha.Teal) },
) = Column(Modifier.fillMaxSize().background(Veha.Cream).imePadding()) {
    Row(
        Modifier.fillMaxWidth().background(Veha.Cocoa, RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).padding(8.dp, topInset(10.dp), 16.dp, 16.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (onBack != null) RoundIcon(Glyph.Back, "Back", Veha.Cream, onBack) else Spacer(Modifier.width(4.dp))
        avatar()
        Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = "Check security", onClick = onVerify), Arrangement.Center) {
            T(contact.name, 17.sp, Veha.Cream, weight = Weight.Semi, lines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (contact.state == ContactState.KEY_CHANGED) Glyph.Alert else Glyph.Lock, Veha.Cream, 12.dp, 2.4f)
                T("End-to-end encrypted · " + when (contact.state) {
                    ContactState.VERIFIED -> "verified"
                    ContactState.UNVERIFIED -> "not verified"
                    ContactState.KEY_CHANGED -> "key changed"
                }, 12.sp, Veha.Cream, weight = Weight.Medium, lines = 1)
            }
        }
    }
    val newest = messages.asReversed()
    val latestMine = newest.firstOrNull { it.direction == Direction.OUT }?.id
    val list = rememberLazyListState()
    LaunchedEffect(newest.firstOrNull()?.id) { if (newest.isNotEmpty()) list.animateScrollToItem(0) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(16.dp, 18.dp), reverseLayout = true) {
        itemsIndexed(newest, key = { _, m -> m.id.hex }) { i, m ->
            Column(Modifier.fillMaxWidth()) {
                val label = day(m.sentAt)
                if (i == newest.lastIndex || day(newest[i + 1].sentAt) != label)
                    T(label, 12.sp, Veha.Cocoa, Modifier.align(Alignment.CenterHorizontally).padding(top = if (i == newest.lastIndex) 0.dp else 14.dp, bottom = 6.dp))
                Bubble(m, m.id == latestMine)
            }
        }
    }
    Composer(onSend)
}

@Composable
private fun ColumnScope.Bubble(m: StoredMessage, latestMine: Boolean) {
    val mine = m.direction == Direction.OUT
    val still = LocalStill.current
    // A bubble sent just now lifts into place. Older ones are simply there.
    val settle = remember { Animatable(if (mine && !still && System.currentTimeMillis() - m.sentAt < 1500) 0f else 1f) }
    LaunchedEffect(Unit) { settle.animateTo(1f, spring(0.62f, Spring.StiffnessMediumLow)) }
    val side = if (mine) Alignment.End else Alignment.Start
    Box(
        Modifier.align(side).padding(top = 8.dp, start = if (mine) 60.dp else 0.dp, end = if (mine) 0.dp else 60.dp)
            .graphicsLayer { val s = settle.value; translationY = (1 - s) * 28.dp.toPx(); scaleX = 0.92f + 0.08f * s; scaleY = scaleX; alpha = s.coerceIn(0f, 1f) }
            .background(if (mine) Veha.Dark else Veha.Teal, if (mine) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp) else RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp))
            .padding(16.dp, 12.dp),
    ) { T(m.text, 15.sp, if (mine) Veha.Cream else Veha.Dark, height = 1.45.em) }
    if (mine) {
        if (latestMine && m.status != DeliveryStatus.EXPIRED) RouteStrip(m.status, m.hops, Modifier.align(side).padding(top = 10.dp, end = 6.dp))
        val tail = if (m.status == DeliveryStatus.RELAYED) " · on its way" else if (m.status == DeliveryStatus.DELIVERED) " · ${clock(m.sentAt)}" else ""
        StatusLine(statusText(m.status, m.hops) + tail, m.status, Modifier.align(side).padding(top = 4.dp, end = 6.dp), 11.sp, weight = Weight.Semi)
    } else T("${clock(m.sentAt)} · signature checked", 11.sp, Veha.Cocoa, Modifier.align(side).padding(start = 6.dp, top = 4.dp))
}

/** One filled node per phone known to have it. A hollow, pulsing node stands for the recipient until the receipt arrives. */
@Composable
fun RouteStrip(status: DeliveryStatus, hops: Int, modifier: Modifier = Modifier) {
    val done = status == DeliveryStatus.DELIVERED
    val solid = (if (status == DeliveryStatus.QUEUED) 0 else hops).coerceAtMost(7) + 1
    val t by loop(1600, running = !done)
    val gap = if (solid > 5) 28.dp else 50.dp
    val width = 16.dp + gap * (solid - 1) + (if (done) 0.dp else 64.dp)
    val device = LocalWords.current.device
    val words = if (done) "Delivered after ${hops(hops)}" else if (solid == 1) "Waiting for a $device nearby" else "Handed to a $device, waiting for the destination"
    Box(modifier.background(Veha.Dark, RoundedCornerShape(18.dp)).padding(14.dp, 10.dp).semantics { contentDescription = words }) {
        Canvas(Modifier.size(width, 24.dp)) {
            val y = size.height / 2; val u = 1.dp.toPx(); val step = gap.toPx()
            fun x(i: Int) = 8 * u + i * step
            for (i in 1 until solid) line(Veha.Teal, Offset(x(i - 1), y), Offset(x(i), y), 2.5f * u)
            for (i in 0 until solid) drawCircle(Veha.Teal, 6 * u, Offset(x(i), y))
            if (!done) {
                val end = Offset(x(solid - 1) + 64 * u, y)
                line(Veha.Cream, Offset(x(solid - 1) + 9 * u, y), Offset(end.x - 9 * u, y), 2.5f * u, 0.5f, dashed(3 * u, 5 * u))
                val s = swing(t)
                drawCircle(Veha.Teal, 6 * u * (1 + 0.25f * s), end, alpha = 1 - 0.55f * s, style = Stroke(2 * u))
            } else drawCircle(Veha.Cream, 2.5f * u, Offset(x(solid - 1), y))
        }
    }
}

@Composable
private fun Composer(onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    fun send() { val t = text.trim(); if (t.isNotEmpty() && t.toByteArray().size <= Sealer.MAX_TEXT_BYTES) { onSend(t); text = "" } }
    val tooLong = text.trim().toByteArray().size > Sealer.MAX_TEXT_BYTES
    Column(Modifier.fillMaxWidth().background(Veha.Dark, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(16.dp, 12.dp, 16.dp, 12.dp + bottomInset().coerceAtLeast(10.dp))) {
        if (tooLong) T("This message is too long to send.", 13.sp, Veha.Cream, Modifier.padding(start = 6.dp, bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            Field(text, { text = it }, "Message", Modifier.weight(1f).onPreviewKeyEvent {
                // On a real keyboard Enter sends, and Shift with Enter starts a new line.
                if (it.key != Key.Enter || it.isShiftPressed) false else { if (it.type == KeyEventType.KeyDown) send(); true }
            }, Veha.Cocoa, Veha.Cream, Veha.Cream, 25.dp, lines = 5)
            RoundIcon(Glyph.Send, "Send", Veha.Dark, ::send, fill = Veha.Teal, size = 50.dp, icon = 22.dp, stroke = 2.4f)
        }
    }
}
