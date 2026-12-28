package com.vishnu.veha.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import veha.core.Conversation
import veha.core.DeliveryStatus
import veha.core.Direction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun nearbyText(n: Int) = if (n == 1) "1 ${LocalWords.current.device} nearby" else "$n ${LocalWords.current.devices} nearby"

fun clock(at: Long): String = DateTimeFormatter.ofPattern("H:mm", Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
fun day(at: Long, today: LocalDate = LocalDate.now()): String {
    val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (today.toEpochDay() - date.toEpochDay()) {
        0L -> "Today"
        1L -> "Yesterday"
        in 2L..6L -> DateTimeFormatter.ofPattern("EEE", Locale.getDefault()).format(date)
        else -> DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()).format(date)
    }
}
private fun shortTime(at: Long) = day(at).let { if (it == "Today") clock(at) else it }

@Composable
fun ChatsScreen(
    chats: List<Conversation>, nearby: Int, onOpen: (String) -> Unit, onMesh: () -> Unit, onNew: () -> Unit,
    selected: String? = null, avatar: @Composable (String, String) -> Unit = { id, name -> Avatar(name, 52.dp, avatarColor(id)) },
) {
    var query by remember { mutableStateOf("") }
    val shown = chats.filter { query.isBlank() || it.name.contains(query, true) || it.lastText.contains(query, true) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Hero {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Mark(34.dp, MarkOn.TEAL, rings = false)
                        // Part of the logo, so it keeps its size when the user enlarges text.
                        T("veha", with(LocalDensity.current) { 32.dp.toSp() }, weight = Weight.Bold, height = 1.1.em, tracking = (-0.04).em, lines = 1)
                    }
                    Row(
                        Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onMesh).padding(vertical = 5.dp)
                            .background(Veha.Dark, CircleShape).heightIn(min = 38.dp).padding(horizontal = 14.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(9.dp).background(Veha.Teal, CircleShape))
                        T(if (LocalDensity.current.fontScale > 1.3f) "$nearby nearby" else nearbyText(nearby), 13.sp, Veha.Cream, weight = Weight.Medium, lines = 1)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Field(query, { query = it }, "Search chats", Modifier.fillMaxWidth(), fill = Veha.Cream, glyph = Glyph.Search)
            }
            if (chats.isEmpty()) Empty("No chats yet", "Meet someone, scan each other's code, and your first message can start hopping.")
            else if (shown.isEmpty()) Empty("Nothing found", "No chat matches \"$query\".")
            else LazyColumn(contentPadding = PaddingValues(16.dp, 18.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.contactId }) { chat -> ChatRow(chat, chat.contactId == selected, Modifier.animateItem(), { onOpen(chat.contactId) }) { avatar(chat.contactId, chat.name) } }
            }
        }
        RoundIcon(Glyph.Plus, "New message", Veha.Dark, onNew, Modifier.align(Alignment.BottomEnd).padding(20.dp).shadow(12.dp, CircleShape, ambientColor = Veha.Dark, spotColor = Veha.Dark),
            fill = Veha.Teal, size = 60.dp, stroke = 2.4f)
    }
}

@Composable
private fun ChatRow(chat: Conversation, selected: Boolean, modifier: Modifier, onClick: () -> Unit, avatar: @Composable () -> Unit) = CardBox(modifier, onClick, selected) {
    avatar()
    Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(chat.name, 16.sp, weight = Weight.Semi, lines = 1, modifier = Modifier.weight(1f))
            T(shortTime(chat.lastAt), 12.sp, Veha.Cocoa)
        }
        T(chat.lastText, 14.sp, Veha.Cocoa, lines = 1, modifier = Modifier.padding(top = 2.dp))
        val text = if (chat.lastDirection == Direction.IN) "Received · ${hops(chat.lastHops)}" else statusText(chat.lastStatus, chat.lastHops)
        StatusLine(text, if (chat.lastDirection == Direction.IN) DeliveryStatus.DELIVERED else chat.lastStatus, Modifier.padding(top = 6.dp))
    }
}

@Composable
fun Empty(title: String, text: String, action: @Composable () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(40.dp, 56.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
) {
    Mark(72.dp, MarkOn.CREAM)
    Title(title, 24.sp, modifier = Modifier.padding(top = 6.dp))
    T(text, 15.sp, Veha.Cocoa, align = TextAlign.Center)
    action()
}
