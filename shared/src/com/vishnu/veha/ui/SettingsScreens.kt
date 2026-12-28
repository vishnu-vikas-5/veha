package com.vishnu.veha.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vishnu.veha.data.Prefs
import veha.core.Backup
import veha.core.PowerMode
import veha.core.SecurityEvent
import veha.core.SecurityEventType

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <V> Choice(title: String, note: String, options: List<Pair<V, String>>, current: V, onPick: (V) -> Unit) = Column(Modifier.padding(vertical = 12.dp)) {
    T(title, 17.sp, weight = Weight.Semi)
    T(note, 14.sp, Veha.Cocoa, Modifier.padding(top = 2.dp, bottom = 10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            val on = value == current
            Box(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (on) Veha.Teal else Veha.Card).border(1.5.dp, if (on) Veha.Dark else Veha.Line, CircleShape)
                    .clickable(role = Role.RadioButton) { onPick(value) }.semantics { selected = on }.padding(horizontal = 18.dp),
                Alignment.Center,
            ) { T(label, 14.sp, weight = if (on) Weight.Semi else Weight.Regular) }
        }
    }
}

@Composable
private fun Go(title: String, note: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) { T(title, 17.sp, weight = Weight.Semi); T(note, 14.sp, Veha.Cocoa) }
    Icon(Glyph.Next, Veha.Cocoa, 20.dp)
}

@Composable
fun SettingsScreen(
    p: Prefs, canFingerprint: Boolean, onChange: ((Prefs) -> Prefs) -> Unit, onFingerprint: (Boolean) -> Unit, onBattery: (() -> Unit)?,
    onLog: () -> Unit, onBackup: () -> Unit, onLock: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Hero {
        Title("Settings")
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Avatar(p.name, 52.dp, Veha.Cocoa)
            T(p.name, 18.sp, weight = Weight.Semi, modifier = Modifier.weight(1f), lines = 1)
            Pill("Lock now", onLock, fill = Veha.Dark, glyph = Glyph.Lock)
        }
    }
    val words = LocalWords.current
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 14.dp)) {
        if (onBattery != null) {
        Choice("Power", "How often this phone looks for others while Veha is closed.",
            listOf(PowerMode.SAVER to "Low", PowerMode.BALANCED to "Auto", PowerMode.ALWAYS_ON to "High"), p.power) { v -> onChange { it.copy(power = v) } }
        Go("Let Veha run in the background", "Android may stop relaying to save battery unless you allow it.", onBattery)
        }
        Choice("Space for messages", "Room for envelopes you carry. Yours are never removed to make space.",
            listOf(20 to "20 MB", 50 to "50 MB", 200 to "200 MB"), p.storageCapMb) { v -> onChange { it.copy(storageCapMb = v) } }
        Choice("Messages expire after", "An undelivered message stops travelling after this long.",
            listOf(12 to "12 hours", 24 to "1 day", 48 to "2 days", 168 to "7 days"), p.expiryHours) { v -> onChange { it.copy(expiryHours = v) } }
        Choice("Lock automatically", "After you leave the app.", listOf(0 to "At once", 60 to "1 minute", 300 to "5 minutes"), p.autoLockSeconds) { v -> onChange { it.copy(autoLockSeconds = v) } }
        if (canFingerprint) Choice("Fingerprint unlock", "Your ${words.secret} always works too.", listOf(true to "On", false to "Off"), p.fingerprint, onFingerprint)
        Choice("Erase after wrong ${words.secret}s", "Deletes everything on this ${words.device}. There is no way back without a backup.",
            listOf(0 to "Off", 10 to "After 10", 20 to "After 20"), p.wipeAfter) { v -> onChange { it.copy(wipeAfter = v) } }
        Go("Save a backup", "An encrypted file only your passphrase opens.", onBackup)
        Go("Security log", "Wrong ${words.secret}s, key changes, checks and backups.", onLog)
        T("Fonts: Plus Jakarta Sans and Noto Sans Tamil, SIL Open Font License.", 13.sp, Veha.Cocoa, Modifier.padding(vertical = 16.dp))
    }
}

@Composable
private fun SecurityEventType.words(name: String?) = when (this) {
    SecurityEventType.UNLOCK_FAILED -> "Wrong ${LocalWords.current.secret} entered"
    SecurityEventType.KEY_CHANGED -> "New key accepted for ${name ?: "a contact"}"
    SecurityEventType.CONTACT_ADDED -> "Added ${name ?: "a contact"}"
    SecurityEventType.CONTACT_VERIFIED -> "Verified ${name ?: "a contact"}"
    SecurityEventType.DATA_EXPORTED -> "Backup saved"
    SecurityEventType.DATA_IMPORTED -> "Restored from a backup"
}

@Composable
fun LogScreen(events: List<SecurityEvent>, names: Map<String, String>, onBack: () -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream)) {
    BackBar("Security log", onBack)
    if (events.isEmpty()) Empty("Nothing to report", "Wrong ${LocalWords.current.secret}s, key changes and backups will be listed here.")
    else LazyColumn(contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp + bottomInset())) {
        items(events) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Icon(if (e.type == SecurityEventType.UNLOCK_FAILED || e.type == SecurityEventType.KEY_CHANGED) Glyph.Alert else Glyph.Shield, Veha.Dark)
                T(e.type.words(e.contactId?.let(names::get)), 15.sp, modifier = Modifier.weight(1f), weight = Weight.Medium)
                T("${day(e.at)} ${clock(e.at)}", 13.sp, Veha.Cocoa)
            }
        }
    }
}

@Composable
fun BackupScreen(busy: Boolean, message: String?, onBack: () -> Unit, onSave: (String) -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream).imePadding()) {
    BackBar("Save a backup", onBack)
    var one by remember { mutableStateOf("") }
    var two by remember { mutableStateOf("") }
    val problem = when {
        one.length < Backup.MIN_PASSPHRASE -> "Use at least ${Backup.MIN_PASSPHRASE} characters. A few random words work well."
        one != two -> "Type the same passphrase twice."
        else -> null
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp)) {
        T("The file holds your identity, contacts and chats, encrypted with this passphrase. If you forget it, nobody can open the file.", 15.sp, Veha.Cocoa)
        val keys = KeyboardOptions(keyboardType = KeyboardType.Password)
        Field(one, { one = it }, "Passphrase", Modifier.fillMaxWidth(), keyboard = keys, hidden = PasswordVisualTransformation())
        Field(two, { two = it }, "Passphrase again", Modifier.fillMaxWidth(), keyboard = keys, hidden = PasswordVisualTransformation())
        T(message ?: problem ?: "Ready to save.", 14.sp, weight = Weight.Medium)
        Pill(if (busy) "Encrypting" else "Choose where to save", { onSave(one) }, Modifier.fillMaxWidth(), Veha.Dark, enabled = problem == null && !busy)
        T("Use a backup on one device at a time. Two devices with the same identity will both receive your messages.", 14.sp, Veha.Cocoa)
    }
}
