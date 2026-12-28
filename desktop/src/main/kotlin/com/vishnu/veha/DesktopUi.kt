package com.vishnu.veha

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BinaryBitmap
import com.google.zxing.client.j2se.BufferedImageLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.vishnu.veha.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import veha.core.*

/** What the operating system provides. Tests replace it. */
interface Desk {
    suspend fun openFile(title: String): ByteArray?
    /** True when the file was written. */
    suspend fun saveFile(title: String, name: String, bytes: ByteArray): Boolean
    fun copy(text: String)
}

private val fonts by lazy {
    fun bytes(name: String) = checkNotNull(DesktopEngine::class.java.getResource("/$name")) { "missing $name" }.readBytes()
    val latin = bytes("plus_jakarta_sans.ttf"); val tamil = bytes("noto_sans_tamil.ttf")
    fun family(id: String, data: ByteArray, weight: Int) =
        FontFamily(Font("$id-$weight", data, FontWeight.Normal, FontStyle.Normal, FontVariation.Settings(FontVariation.weight(weight))))
    val tamils = Weight.entries.zip(listOf(400, 500, 600, 700)).associate { (w, n) -> w to family("tamil", tamil, n) }
    Fonts(family("latin", latin, 400), family("latin", latin, 500), family("latin", latin, 600), family("latin", latin, 700)) { tamils.getValue(it) }
}

@Composable
fun DesktopTheme(still: Boolean = false, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalFonts provides fonts, LocalStill provides still, LocalWords provides Words("passphrase", "device", "devices"), content = content,
)

@Composable
fun DesktopApp(engine: DesktopEngine, desk: Desk) {
    val stage by engine.stage.collectAsState()
    Box(Modifier.fillMaxSize().background(Veha.Cream)) {
        AnimatedContent(stage, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }) {
            when (it) {
                Stage.SETUP -> Setup(engine, desk)
                Stage.LOCKED -> Unlock(engine)
                Stage.UNLOCKED -> Main(engine, desk)
            }
        }
    }
}

// ---- before unlocking ----

/** A teal panel with the mark beside a form. On narrow windows the panel moves to the top. */
@Composable
private fun Split(title: String, text: String, form: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 760.dp
    val panel: @Composable (Modifier) -> Unit = { m ->
        Column(m.background(Veha.Teal, if (wide) RoundedCornerShape(topEnd = 48.dp, bottomEnd = 48.dp) else RoundedCornerShape(bottomStart = 48.dp, bottomEnd = 48.dp)).padding(40.dp), Arrangement.Center) {
            Mark(if (wide) 110.dp else 64.dp, MarkOn.TEAL)
            Title(title, if (wide) 46.sp else 32.sp, modifier = Modifier.padding(top = 18.dp))
            T(text, 16.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
    val body: @Composable (Modifier) -> Unit = { m ->
        Column(m.verticalScroll(rememberScrollState()).padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp), content = form)
        }
    }
    if (wide) Row { panel(Modifier.fillMaxHeight().weight(0.4f)); body(Modifier.fillMaxHeight().weight(0.6f)) }
    else Column { panel(Modifier.fillMaxWidth()); body(Modifier.fillMaxWidth().weight(1f)) }
}

private val secretKeys = KeyboardOptions(keyboardType = KeyboardType.Password)
private fun Modifier.onEnter(action: () -> Unit) = onPreviewKeyEvent { if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) { action(); true } else false }

@Composable
private fun Setup(engine: DesktopEngine, desk: Desk) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var restoring by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var name by remember { mutableStateOf("") }
    var old by remember { mutableStateOf("") }
    var one by remember { mutableStateOf("") }
    var two by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (step == 0) return Split("Messages that hop, offline.", "No internet, no phone number, no server.") {
        T("Veha devices on the same Wi-Fi or hotspot carry each other's messages, even when the internet is down.", 17.sp)
        T("Only you and the person you write to can read a message. Whoever carries it cannot.", 15.sp, Veha.Cocoa, Modifier.padding(bottom = 10.dp))
        Pill("Create my identity", { restoring = false; step = 1 }, Modifier.fillMaxWidth(), Veha.Dark)
        Pill("Restore from a backup", { restoring = true; step = 1 }, Modifier.fillMaxWidth())
    }
    val problem = when {
        name.isBlank() -> "Enter a name. People who add you will see it."
        restoring && file == null -> "Choose your backup file."
        else -> PassphraseRules.problem(one) ?: if (one != two) "Type the same passphrase twice." else null
    }
    fun go() {
        if (problem != null || busy) return
        busy = true
        scope.launch {
            if (!restoring) engine.createIdentity(name, one)
            else if (engine.restore(name, one, checkNotNull(file), old) !is ImportResult.Done) { error = "That passphrase does not open this file, or the file is damaged."; busy = false }
        }
    }
    Split(if (restoring) "Welcome back" else "Make it yours", "A laptop has no secure chip that Veha can rely on, so a passphrase protects everything here instead of a PIN.") {
        Field(name, { if (it.toByteArray().size <= 120) name = it }, "Your name", Modifier.fillMaxWidth())
        if (restoring) {
            Pill(if (file != null) "Backup file chosen" else "Choose backup file", { scope.launch { desk.openFile("Choose your Veha backup")?.let { file = it } } }, Modifier.fillMaxWidth())
            Field(old, { old = it }, "Backup passphrase", Modifier.fillMaxWidth(), keyboard = secretKeys, hidden = PasswordVisualTransformation())
        }
        Field(one, { one = it }, "New passphrase for this laptop", Modifier.fillMaxWidth(), keyboard = secretKeys, hidden = PasswordVisualTransformation())
        Field(two, { two = it }, "Passphrase again", Modifier.fillMaxWidth().onEnter(::go), keyboard = secretKeys, hidden = PasswordVisualTransformation())
        T(error ?: problem ?: "Veha cannot recover a forgotten passphrase.", 14.sp, weight = Weight.Medium)
        Pill(if (busy) "Creating your keys" else "Start", ::go, Modifier.fillMaxWidth(), Veha.Dark, enabled = problem == null && !busy)
        Pill("Back", { step = 0; error = null }, Modifier.fillMaxWidth(), Veha.Card, Veha.Dark, enabled = !busy)
    }
}

@Composable
private fun Unlock(engine: DesktopEngine) {
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { wait = engine.waitMs() }
    LaunchedEffect(wait) { while (wait > 0) { message = "Try again in ${(wait + 999) / 1000} s"; delay(minOf(1000, wait)); wait = engine.waitMs(); if (wait == 0L) message = null } }
    fun go() {
        if (typed.isEmpty() || busy || wait > 0) return
        busy = true
        scope.launch {
            when (val r = engine.unlock(typed)) {
                is UnlockResult.Wrong -> { message = "Wrong passphrase"; wait = r.waitMs }
                is UnlockResult.Wait -> wait = r.waitMs
                else -> {}
            }
            busy = false; typed = ""
        }
    }
    Split("veha", "Messages that hop, offline.") {
        Title("Unlock", 34.sp)
        Field(typed, { typed = it }, "Passphrase", Modifier.fillMaxWidth().onEnter(::go), keyboard = secretKeys, hidden = PasswordVisualTransformation())
        T(message ?: "", 14.sp, weight = Weight.Medium)
        Pill(if (busy) "Checking" else "Unlock", ::go, Modifier.fillMaxWidth(), Veha.Dark, enabled = !busy && wait == 0L, glyph = Glyph.Lock)
    }
}

// ---- after unlocking ----

private sealed interface Side {
    data class Chat(val id: String) : Side
    data class Verify(val id: String) : Side
    data object MyCode : Side
    data class Add(val expected: String?) : Side
    data class KeyWarning(val existing: Contact, val card: ContactCard) : Side
    data object Log : Side
    data object SaveBackup : Side
}

@Composable
private fun Main(engine: DesktopEngine, desk: Desk) {
    val scope = rememberCoroutineScope()
    val revision by engine.revision.collectAsState()
    val mesh by engine.mesh.collectAsState()
    val prefs by engine.prefs.collectAsState()
    var tab by remember { mutableStateOf(Tab.CHATS) }
    var side by remember { mutableStateOf<Side?>(null) }
    fun go(t: Tab) { tab = t; side = null }

    val list: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(Veha.Cream)) {
            when (tab) {
                Tab.CHATS -> {
                    val chats by produceState<List<Conversation>?>(null, revision) { value = engine.conversations() }
                    chats?.let { ChatsScreen(it, mesh.nearby.size, { id -> side = Side.Chat(id) }, { go(Tab.MESH) }, { go(Tab.CONTACTS) }, (side as? Side.Chat)?.id) }
                }
                Tab.CONTACTS -> {
                    val contacts by produceState<List<Contact>?>(null, revision) { value = engine.contacts() }
                    contacts?.let { ContactsScreen(it, "Add", { id -> tab = Tab.CHATS; side = Side.Chat(id) }, { id -> side = Side.Verify(id) }, { side = Side.MyCode }, { side = Side.Add(null) }) }
                }
                Tab.MESH -> {
                    val followed by produceState<Followed?>(null, revision) { value = engine.followed() }
                    MeshScreen(mesh, followed, null) {}
                }
                Tab.SETTINGS -> SettingsScreen(prefs, false, engine::update, {}, null, { side = Side.Log }, { side = Side.SaveBackup }, { scope.launch { engine.lock() } })
            }
        }
    }
    val detail: @Composable (Side, Boolean) -> Unit = { s, wide ->
        when (s) {
            is Side.Chat -> {
                val data by produceState<Pair<Contact, List<StoredMessage>>?>(null, revision, s.id) { value = engine.contact(s.id)?.let { it to engine.messages(s.id) } }
                data?.takeIf { it.first.id == s.id }?.let { (contact, messages) ->
                    var error by remember(s.id) { mutableStateOf<String?>(null) }
                    Column {
                        Box(Modifier.weight(1f)) {
                            key(s.id) {
                                ConversationScreen(contact, messages, if (wide) null else ({ side = null }), { side = Side.Verify(s.id) }, { text ->
                                    scope.launch { error = try { engine.send(s.id, text); null } catch (e: StorageFullException) { e.message } }
                                })
                            }
                        }
                        error?.let { T(it, 14.sp, Veha.Cream, Modifier.fillMaxWidth().background(Veha.Cocoa).padding(16.dp, 10.dp)) }
                    }
                }
            }
            is Side.Verify -> {
                val v by produceState<Verification?>(null, revision, s.id) { value = engine.verification(s.id) }
                v?.takeIf { it.contact.id == s.id }?.let { VerifyScreen(it, "Enter their code again", { side = null }, { scope.launch { engine.markVerified(s.id) } }, { side = Side.Add(s.id) }) }
            }
            Side.MyCode -> {
                val card by produceState<String?>(null) { value = engine.myCard() }
                MyCodeScreen(prefs.name, card, { side = null }, "Add someone", onCopy = { card?.let(desk::copy) }) { side = Side.Add(null) }
            }
            is Side.Add -> AddSomeone(engine, desk, s.expected, { side = null }) { side = it }
            is Side.KeyWarning -> KeyWarningScreen(s.existing.name, { side = null },
                { scope.launch { engine.acceptNewKey(s.existing.id, s.card); side = Side.Verify(s.existing.id) } },
                { scope.launch { side = Side.Verify(engine.addAsNewPerson(s.card).id) } })
            Side.Log -> {
                val log by produceState<Pair<List<SecurityEvent>, Map<String, String>>?>(null, revision) { value = engine.securityLog() }
                log?.let { LogScreen(it.first, it.second) { side = null } }
            }
            Side.SaveBackup -> {
                var busy by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf<String?>(null) }
                BackupScreen(busy, message, { side = null }) { pass ->
                    busy = true
                    scope.launch { if (desk.saveFile("Save your Veha backup", "veha-backup.veha", engine.export(pass))) message = "Backup saved."; busy = false }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 860.dp
        if (wide) Row {
            Rail(tab, ::go)
            list(Modifier.width(if (tab == Tab.MESH || tab == Tab.SETTINGS) 440.dp else 372.dp).fillMaxHeight())
            Box(Modifier.fillMaxHeight().width(1.5.dp).background(Veha.Line))
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.TopCenter) {
                val s = side
                if (s == null) Quiet(tab) else Box(if (s is Side.Chat) Modifier else Modifier.widthIn(max = 540.dp)) { detail(s, true) }
            }
        } else Column {
            Box(Modifier.weight(1f)) { side?.let { detail(it, false) } ?: list(Modifier.fillMaxSize()) }
            if (side == null) BottomBar(tab, ::go)
        }
    }
}

@Composable
private fun Quiet(tab: Tab) = Column(Modifier.fillMaxSize().padding(48.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Mark(120.dp, MarkOn.CREAM)
    val (title, text) = when (tab) {
        Tab.CHATS -> "Pick a chat" to "Messages wait here until a device nearby can carry them."
        Tab.CONTACTS -> "Add people you know" to "Swap codes, then compare the 60-digit number together."
        Tab.MESH -> "Carrying for others" to "Keep Veha open on a shared Wi-Fi or hotspot and this laptop passes messages along."
        Tab.SETTINGS -> "Your laptop, your keys" to "Nothing here is stored online."
    }
    Title(title, 28.sp, modifier = Modifier.padding(top = 18.dp), align = TextAlign.Center)
    T(text, 16.sp, Veha.Cocoa, Modifier.padding(top = 8.dp).widthIn(max = 380.dp), align = TextAlign.Center)
}

@Composable
private fun Rail(current: Tab, onSelect: (Tab) -> Unit) = Column(
    Modifier.fillMaxHeight().background(Veha.Cream).background(Veha.Dark, RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)).width(100.dp).padding(8.dp, 24.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
) {
    for (tab in Tab.entries) {
        val on = tab == current
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Tab) { onSelect(tab) }.semantics { selected = on }.padding(vertical = 8.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(58.dp, 32.dp).background(if (on) Veha.Teal else Color.Transparent, CircleShape), Alignment.Center) { Icon(tab.glyph, if (on) Veha.Dark else Veha.Cream) }
            T(tab.label, 12.sp, if (on) Veha.Teal else Veha.Cream, weight = if (on) Weight.Semi else Weight.Regular, lines = 1)
        }
    }
}

@Composable
private fun AddSomeone(engine: DesktopEngine, desk: Desk, expected: String?, onBack: () -> Unit, onNext: (Side) -> Unit) = Column(Modifier.fillMaxSize()) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    fun add(code: String) = scope.launch {
        when (val r = engine.scan(code, expected)) {
            is ScanResult.Added -> onNext(Side.Verify(r.contact.id))
            is ScanResult.AlreadyKnown -> onNext(Side.Verify(r.contact.id))
            is ScanResult.KeyChanged -> onNext(Side.KeyWarning(r.existing, r.card))
            ScanResult.IsMe -> message = "That is your own code."
            ScanResult.Invalid -> message = "That is not a Veha code."
        }
    }
    BackBar("Add someone", onBack)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 8.dp), Arrangement.spacedBy(14.dp)) {
        T("On their device they open Contacts, then My code. Paste the text here, or open a picture of the code.", 15.sp, Veha.Cocoa)
        Field(text, { text = it; message = null }, "Paste their code", Modifier.fillMaxWidth(), lines = 5)
        Pill("Add", { add(text) }, Modifier.fillMaxWidth(), Veha.Dark, enabled = text.isNotBlank())
        Pill("Open a picture of the code", {
            scope.launch {
                val bytes = desk.openFile("Choose a picture of their code") ?: return@launch
                val code = withContext(Dispatchers.Default) { readQr(bytes) }
                if (code == null) message = "No code found in that picture." else add(code)
            }
        }, Modifier.fillMaxWidth(), glyph = Glyph.Scan)
        message?.let { T(it, 14.sp, weight = Weight.Medium) }
        T("A code sent through someone else could be swapped on the way. Always compare the 60-digit number together before you trust it.", 14.sp, Veha.Cocoa)
    }
}

/** Null when the picture holds no readable QR code. */
fun readQr(bytes: ByteArray): String? {
    val image = try { javax.imageio.ImageIO.read(bytes.inputStream()) } catch (_: java.io.IOException) { null } ?: return null
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(image))), mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text
    } catch (_: com.google.zxing.ReaderException) { null }
}
