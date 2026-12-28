package com.vishnu.veha.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import veha.core.PinRules

/** The unlock screen, also used to choose a PIN. */
@Composable
fun PinScreen(
    entered: Int, message: String?, onDigit: (Char) -> Unit, onDelete: () -> Unit, enabled: Boolean = true,
    burst: Float = 0f, title: String? = null, onFingerprint: (() -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxSize().background(Veha.Cream)) {
    // The design is 844 dp tall. Shorter phones get a shorter hero, then smaller keys.
    val hero = (maxHeight - 484.dp).coerceIn(210.dp, 360.dp)
    val key = ((maxHeight - hero - 160.dp) / 4 - 12.dp).coerceIn(52.dp, 72.dp)
    val small = hero < 300.dp
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(hero + 21.dp)) {
            Box(Modifier.fillMaxWidth().height(hero).clip(RoundedCornerShape(bottomStart = 48.dp, bottomEnd = 48.dp)).background(Veha.Teal)) {
                Box(Modifier.offset((-70).dp, (-50).dp).size(240.dp).alpha(.45f).background(Veha.Cocoa, CircleShape))
                Box(Modifier.align(Alignment.BottomEnd).offset(60.dp, 40.dp).size(200.dp).alpha(.4f).background(Veha.Cream, CircleShape))
                Column(Modifier.fillMaxSize().padding(bottom = 21.dp, top = if (small) 20.dp else 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Mark(if (small) 64.dp else 96.dp, MarkOn.TEAL, burst = burst)
                    if (title == null) {
                        Title("veha", if (small) 40.sp else 56.sp, modifier = Modifier.padding(top = 10.dp))
                        T("Messages that hop, offline.", 16.sp, modifier = Modifier.padding(top = 8.dp))
                    } else Title(title, 28.sp, modifier = Modifier.padding(24.dp, 14.dp, 24.dp), align = TextAlign.Center)
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).background(Veha.Dark, CircleShape).padding(22.dp, 14.dp)
                    .semantics { contentDescription = "$entered of ${PinRules.LENGTH} digits entered" },
                Arrangement.spacedBy(14.dp),
            ) {
                repeat(PinRules.LENGTH) { i ->
                    Box(Modifier.size(12.dp).then(if (i < entered) Modifier.background(Veha.Teal, CircleShape) else Modifier.border(1.5.dp, Veha.Cocoa, CircleShape)))
                }
            }
        }
        Box(Modifier.heightIn(min = 35.dp).padding(horizontal = 24.dp), Alignment.Center) {
            T(message ?: "", 14.sp, weight = Weight.Medium, align = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in listOf("123", "456", "789")) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { row.forEach { Key(it, key, enabled, onDigit) } }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Spacer(Modifier.size(key))
                Key('0', key, enabled, onDigit)
                RoundIcon(Glyph.Delete, "Delete", Veha.Cocoa, onDelete, size = key, icon = 26.dp, stroke = 1.8f)
            }
        }
        Spacer(Modifier.height(20.dp))
        if (onFingerprint != null) Pill("Use fingerprint", onFingerprint, glyph = Glyph.Finger)
        Spacer(Modifier.height(16.dp + bottomInset()))
    }
}

@Composable
private fun Key(digit: Char, size: Dp, enabled: Boolean, onDigit: (Char) -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    Box(
        Modifier.size(size).clip(CircleShape).background(if (pressed) Veha.Teal else Veha.Card).border(1.5.dp, Veha.Cocoa, CircleShape)
            .clickable(touch, null, enabled, role = Role.Button) { onDigit(digit) }.semantics { contentDescription = digit.toString() },
        Alignment.Center,
    ) { T(digit.toString(), 28.sp, weight = Weight.Medium, modifier = Modifier.clearAndSetSemantics {}) }
}
