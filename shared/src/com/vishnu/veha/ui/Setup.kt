package com.vishnu.veha.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WelcomeScreen(onStart: () -> Unit, onRestore: () -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream).verticalScroll(rememberScrollState())) {
    Column(Modifier.fillMaxWidth().background(Veha.Teal, RoundedCornerShape(bottomStart = 48.dp, bottomEnd = 48.dp)).padding(28.dp, topInset(28.dp), 28.dp, 34.dp)) {
        Mark(96.dp, MarkOn.TEAL)
        Title("Messages that hop, offline.", 42.sp, modifier = Modifier.padding(top = 20.dp))
    }
    Column(Modifier.padding(28.dp, 28.dp, 28.dp, 20.dp + bottomInset()), Arrangement.spacedBy(12.dp)) {
        T("No internet, no phone number, no server. ${LocalWords.current.devices.replaceFirstChar(Char::uppercase)} running Veha carry each other's messages.", 17.sp)
        T("Only you and the person you write to can read a message. Whoever carries it cannot.", 15.sp, Veha.Cocoa, Modifier.padding(bottom = 12.dp))
        Pill("Create my identity", onStart, Modifier.fillMaxWidth(), Veha.Dark)
        Pill("Restore from a backup", onRestore, Modifier.fillMaxWidth())
    }
}

@Composable
fun NameScreen(restoring: Boolean, fileChosen: Boolean, message: String?, onBack: () -> Unit, onPickFile: () -> Unit, onNext: (String, String) -> Unit) =
    Column(Modifier.fillMaxSize().background(Veha.Cream).imePadding()) {
        BackBar(if (restoring) "Restore" else "Your name", onBack)
        var name by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp)) {
            T("People you meet will see this name when they scan your code. You can use any name.", 15.sp, Veha.Cocoa)
            Field(name, { if (it.toByteArray().size <= 120) name = it }, "Name", Modifier.fillMaxWidth(), keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
            if (restoring) {
                Pill(if (fileChosen) "Backup file chosen" else "Choose backup file", onPickFile, Modifier.fillMaxWidth())
                Field(pass, { pass = it }, "Backup passphrase", Modifier.fillMaxWidth(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), hidden = PasswordVisualTransformation())
            }
            message?.let { T(it, 14.sp, weight = Weight.Medium) }
            Pill("Next: choose a ${LocalWords.current.secret}", { onNext(name, pass) }, Modifier.fillMaxWidth(), Veha.Dark, enabled = name.isNotBlank() && (!restoring || (fileChosen && pass.isNotEmpty())))
        }
    }

@Composable
fun ExplainScreen(needsLocation: Boolean, onAllow: () -> Unit, onLater: () -> Unit) = Column(Modifier.fillMaxSize().background(Veha.Cream).verticalScroll(rememberScrollState())) {
    Hero(corner = 48.dp) {
        Mark(72.dp, MarkOn.TEAL)
        Title("Let your phone find others", 34.sp, modifier = Modifier.padding(top = 14.dp))
    }
    Column(Modifier.padding(28.dp, 28.dp, 28.dp, 24.dp + bottomInset()), Arrangement.spacedBy(20.dp)) {
    Reason("Nearby devices", "Bluetooth and Wi-Fi radios pass messages directly between phones. Nothing goes to the internet." +
        if (needsLocation) " Your Android version calls this location access. Veha never reads your position." else "")
    Reason("Notifications", "To tell you something arrived, and to show while your phone is carrying messages.")
    Spacer(Modifier.height(4.dp))
    Pill("Continue", onAllow, Modifier.fillMaxWidth(), Veha.Dark)
    Pill("Not now", onLater, Modifier.fillMaxWidth(), Veha.Card, Veha.Dark)
    }
}

@Composable
private fun Reason(title: String, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Box(Modifier.padding(top = 7.dp).size(10.dp).background(Veha.Teal, CircleShape))
    Column { T(title, 17.sp, weight = Weight.Semi); T(text, 15.sp, Veha.Cocoa, Modifier.padding(top = 2.dp)) }
}
