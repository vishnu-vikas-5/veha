package com.vishnu.veha.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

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
