package com.vishnu.veha.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.vishnu.veha.Verification
import veha.core.Contact
import veha.core.ContactState

fun ContactState.label() = when (this) {
    ContactState.VERIFIED -> "Verified in person"
    ContactState.UNVERIFIED -> "Not verified yet"
    ContactState.KEY_CHANGED -> "Key changed. Verify again"
}

fun ContactState.glyph() = when (this) {
    ContactState.VERIFIED -> Glyph.Shield
    ContactState.UNVERIFIED -> Glyph.Unchecked
    ContactState.KEY_CHANGED -> Glyph.Alert
}

@Composable
fun BackBar(title: String, onBack: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(8.dp, topInset(8.dp), 20.dp, 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
) { RoundIcon(Glyph.Back, "Back", Veha.Dark, onBack); Title(title, 26.sp) }

@Composable
fun ContactsScreen(contacts: List<Contact>, onChat: (String) -> Unit, onVerify: (String) -> Unit, onMyCode: () -> Unit, onScan: () -> Unit) = Column(Modifier.fillMaxSize()) {
    Hero {
        Title("Contacts")
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
            Pill("My code", onMyCode, Modifier.weight(1f), Veha.Dark, glyph = Glyph.Code)
            Pill("Scan code", onScan, Modifier.weight(1f), Veha.Dark, glyph = Glyph.Scan)
        }
    }
    if (contacts.isEmpty()) Empty("Nobody here yet", "Meet in person. Show your code, then scan theirs. You both need to scan.")
    else LazyColumn(contentPadding = PaddingValues(16.dp, 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(contacts, key = { it.id }) { c ->
            CardBox(onClick = { onChat(c.id) }) {
                Avatar(c.name, 52.dp, avatarColor(c.id))
                Column(Modifier.weight(1f)) {
                    T(c.name, 16.sp, weight = Weight.Semi, lines = 1)
                    T(c.state.label(), 13.sp, Veha.Cocoa, weight = if (c.state == ContactState.KEY_CHANGED) Weight.Semi else Weight.Regular)
                }
                RoundIcon(c.state.glyph(), "Check ${c.name}", Veha.Dark, { onVerify(c.id) })
            }
        }
    }
}

@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    }
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = "Your contact code" }) {
        val cell = kotlin.math.floor(size.width / matrix.width); val pad = kotlin.math.floor((size.width - cell * matrix.width) / 2)
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix[x, y]) drawRect(Veha.Dark, Offset(pad + x * cell, pad + y * cell), Size(cell, cell))
    }
}

@Composable
fun MyCodeScreen(name: String, card: String?, onBack: () -> Unit, onScan: () -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream).verticalScroll(rememberScrollState())) {
    BackBar("My code", onBack)
    Column(Modifier.fillMaxWidth().padding(24.dp, 12.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth().background(Veha.Teal, RoundedCornerShape(40.dp)).padding(16.dp, 16.dp, 16.dp, 18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Veha.Card, RoundedCornerShape(28.dp)).padding(22.dp)) { card?.let { QrCode(it, Modifier.fillMaxSize()) } }
            Title(name, 26.sp, align = TextAlign.Center)
        }
        T("Let them scan this, then scan theirs. It holds your name and public keys, nothing secret.", 15.sp, align = TextAlign.Center)
        Pill("Scan their code", onScan, Modifier.fillMaxWidth(), Veha.Dark, glyph = Glyph.Scan)
        Spacer(Modifier.height(bottomInset()))
    }
}

@Composable
fun ScanScreen(message: String?, paused: Boolean, onBack: () -> Unit, onCode: (String) -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream)) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    Row(Modifier.padding(8.dp, topInset(8.dp), 20.dp, 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        RoundIcon(Glyph.Back, "Back", Veha.Dark, onBack); Title("Scan their code", 26.sp)
    }
    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().weight(1f).clip(RoundedCornerShape(36.dp)).background(Veha.Cocoa), Alignment.Center) {
        if (allowed) {
            val latest by rememberUpdatedState(onCode)
            val view = remember { BarcodeView(context).apply { decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE)); decodeContinuous { r -> latest(r.text) } } }
            AndroidView({ view }, Modifier.fillMaxSize())
            DisposableEffect(paused) { if (paused) view.pause() else view.resume(); onDispose { view.pause() } }
        } else Column(Modifier.padding(32.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            T("Veha needs the camera only to read a contact's code. Nothing is recorded.", 15.sp, Veha.Cream, align = TextAlign.Center)
            Pill("Allow camera", { ask.launch(Manifest.permission.CAMERA) }, fill = Veha.Teal, ink = Veha.Dark)
        }
    }
    T(message ?: "Hold the phones about a hand apart.", 15.sp, Veha.Dark, Modifier.fillMaxWidth().padding(24.dp, 20.dp, 24.dp, 28.dp + bottomInset()), align = TextAlign.Center)
}

@Composable
fun VerifyScreen(v: Verification, onBack: () -> Unit, onMatch: () -> Unit, onRescan: () -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream).verticalScroll(rememberScrollState())) {
    BackBar("Check ${v.contact.name}", onBack)
    Column(Modifier.padding(20.dp, 8.dp), Arrangement.spacedBy(18.dp)) {
        T("Compare these numbers side by side with ${v.contact.name}'s phone. If all 60 digits match, nobody is standing between you.", 15.sp, Veha.Cocoa)
        Column(Modifier.fillMaxWidth().background(Veha.Teal, RoundedCornerShape(36.dp)).padding(20.dp, 26.dp), Arrangement.spacedBy(14.dp)) {
            for (row in v.safetyNumber.split(" ").chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) { row.forEach { T(it, 24.sp, weight = Weight.Bold) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(v.contact.state.glyph(), Veha.Dark)
            T(v.contact.state.label(), 15.sp, weight = Weight.Semi)
        }
        if (v.contact.state != ContactState.VERIFIED) Pill("They match", onMatch, Modifier.fillMaxWidth(), Veha.Dark, glyph = Glyph.Shield)
        Pill("Scan their code again", onRescan, Modifier.fillMaxWidth(), glyph = Glyph.Scan)
        T("If the numbers differ, do not send anything private. Scan each other's codes again in person.", 14.sp, Veha.Cocoa)
        Spacer(Modifier.height(16.dp + bottomInset()))
    }
}

@Composable
fun KeyWarningScreen(name: String, onKeep: () -> Unit, onAccept: () -> Unit, onDifferent: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Veha.Cream).verticalScroll(rememberScrollState()),
) {
    Hero(color = Veha.Cocoa, corner = 48.dp) {
        Icon(Glyph.Alert, Veha.Teal, 48.dp, 1.6f)
        Title("This is not the key you know for $name", 30.sp, Veha.Cream, Modifier.padding(top = 10.dp))
    }
    Column(Modifier.padding(24.dp, 24.dp, 24.dp, 28.dp + bottomInset()), Arrangement.spacedBy(14.dp)) {
    T("$name may have a new phone or reinstalled Veha. It could also be someone pretending to be $name. Accept it only if $name is in front of you and says so.", 16.sp)
    Spacer(Modifier.height(10.dp))
    Pill("Keep the old key", onKeep, Modifier.fillMaxWidth(), Veha.Dark)
    Pill("$name is here. Use the new key", onAccept, Modifier.fillMaxWidth(), Veha.Card, Veha.Dark)
    Pill("A different person with this name", onDifferent, Modifier.fillMaxWidth(), Veha.Card, Veha.Dark)
    }
}
