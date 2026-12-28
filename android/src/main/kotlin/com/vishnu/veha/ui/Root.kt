package com.vishnu.veha.ui

import android.content.Intent
import android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.vishnu.veha.Engine
import com.vishnu.veha.Stage
import com.vishnu.veha.Verification
import com.vishnu.veha.mesh.MeshPermissions
import com.vishnu.veha.mesh.MeshService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import veha.core.*

/** What the screens need from the activity, which owns the system fingerprint sheet. */
interface Fingerprint {
    val available: Boolean
    fun unlock(done: (Boolean) -> Unit)
    fun enable(done: (Boolean) -> Unit)
}

private sealed interface Screen {
    data class Tabs(val tab: Tab) : Screen
    data class Chat(val id: String) : Screen
    data class Verify(val id: String) : Screen
    data object MyCode : Screen
    data class Scan(val expected: String?) : Screen
    data class KeyWarning(val existing: Contact, val card: ContactCard) : Screen
    data object Log : Screen
    data object SaveBackup : Screen
    data object Explain : Screen
}

@Composable
fun Root(engine: Engine, finger: Fingerprint) = VehaTheme {
    val stage by engine.stage.collectAsState()
    Box(Modifier.fillMaxSize().background(Veha.Cream)) {
        AnimatedContent(stage, transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(220)) }, label = "stage") {
            when (it) {
                Stage.LOADING -> Box(Modifier.fillMaxSize())
                Stage.SETUP -> Setup(engine)
                Stage.LOCKED -> Unlock(engine, finger)
                Stage.UNLOCKED -> Main(engine, finger)
            }
        }
        if (stage != Stage.UNLOCKED) SystemBars(darkTop = false, darkBottom = false)
    }
}

/** Keeps the clock, battery and Android's own buttons readable on whatever is behind them. */
@Composable
private fun SystemBars(darkTop: Boolean, darkBottom: Boolean) {
    val window = LocalActivity.current?.window ?: return
    // Three-button bars get a dark strip, because not every Android build honours a request for dark buttons.
    val buttons = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val strip = buttons > 0.dp && !darkBottom
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !darkTop
            isAppearanceLightNavigationBars = !darkBottom && !strip
        }
    }
    if (strip) Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { Box(Modifier.fillMaxWidth().height(buttons).background(Veha.Dark)) }
}

@Composable
private fun Setup(engine: Engine) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var restoring by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var name by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { file = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } }
    }
    BackHandler(step > 0) { step-- }
    when (step) {
        0 -> WelcomeScreen({ restoring = false; step = 1 }, { restoring = true; step = 1 })
        1 -> NameScreen(restoring, file != null, message, { step = 0; message = null }, { pick.launch(arrayOf("*/*")) }) { n, p -> name = n; passphrase = p; message = null; step = 2 }
        else -> ChoosePin { pin ->
            scope.launch {
                if (!restoring) engine.createIdentity(name, pin)
                else if (engine.restore(name, pin, checkNotNull(file), passphrase) !is ImportResult.Done) {
                    message = "That passphrase does not open this file, or the file is damaged."
                    step = 1
                }
            }
        }
    }
}

@Composable
private fun ChoosePin(onChosen: (String) -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(typed) {
        if (typed.length < PinRules.LENGTH) return@LaunchedEffect
        delay(150)
        val chosen = first
        message = null
        if (chosen == null) { message = PinRules.problem(typed); if (message == null) first = typed; typed = "" }
        else if (chosen == typed) { busy = true; message = "Creating your keys"; onChosen(typed) }
        else { message = "Those did not match. Start again"; first = null; typed = "" }
    }
    PinScreen(typed.length, message, { if (typed.length < PinRules.LENGTH) typed += it }, { typed = typed.dropLast(1) }, !busy,
        title = if (first == null) "Choose a 6-digit PIN" else "Type it once more")
}

@Composable
private fun Unlock(engine: Engine, finger: Fingerprint) {
    val prefs by engine.settings.prefs.collectAsState()
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    val useFinger = prefs.fingerprint && finger.available
    fun fingerprint() = finger.unlock { ok -> if (!ok && !engine.settings.prefs.value.fingerprint) message = "Fingerprints changed. Use your PIN" }
    LaunchedEffect(Unit) { wait = engine.waitMs(); if (useFinger) fingerprint() }
    LaunchedEffect(wait) {
        while (wait > 0) { message = "Try again in ${(wait + 999) / 1000} s"; delay(minOf(1000, wait)); wait = engine.waitMs(); if (wait == 0L) message = null }
    }
    LaunchedEffect(typed) {
        if (typed.length < PinRules.LENGTH || busy) return@LaunchedEffect
        busy = true
        when (val r = engine.unlock(typed)) {
            is UnlockResult.Wrong -> { message = "Wrong PIN"; wait = r.waitMs }
            is UnlockResult.Wait -> wait = r.waitMs
            else -> {}
        }
        busy = false
        typed = ""
    }
    PinScreen(typed.length, message, { if (typed.length < PinRules.LENGTH) typed += it }, { typed = typed.dropLast(1) }, !busy && wait == 0L,
        onFingerprint = if (useFinger) ::fingerprint else null)
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Main(engine: Engine, finger: Fingerprint) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>(Screen.Tabs(Tab.CHATS)).also { if (!MeshPermissions.granted(context)) it += Screen.Explain } }
    val revision by engine.revision.collectAsState()
    val mesh by engine.mesh.collectAsState()
    val prefs by engine.settings.prefs.collectAsState()
    val still = LocalStill.current
    val top = stack.last()
    fun open(s: Screen) { if (stack.last() != s) stack += s }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun tab(t: Tab) { stack[0] = Screen.Tabs(t) }
    BackHandler(stack.size > 1 || stack[0] != Screen.Tabs(Tab.CHATS)) { if (stack.size > 1) back() else tab(Tab.CHATS) }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { MeshService.start(context); if (stack.last() == Screen.Explain) back() }
    fun askPermissions() = ask.launch((MeshPermissions.required + MeshPermissions.optional).toTypedArray())
    LaunchedEffect(Unit) { MeshService.start(context) }

    // The mark's ripple opens over the app once after unlocking.
    val burst = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { burst.animateTo(1f, tween(700)) }

    SharedTransitionLayout {
        AnimatedContent(stack.last(), transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(180)) }, contentKey = { if (it is Screen.Tabs) "tabs" else it.toString() }, label = "screen") { screen ->
            val visible = this
            @Composable fun shared(id: String, avatar: @Composable (Modifier) -> Unit) =
                avatar(if (still) Modifier else Modifier.sharedElement(rememberSharedContentState("avatar-$id"), visible))
            when (screen) {
                is Screen.Tabs -> Column(Modifier.fillMaxSize().background(Veha.Cream)) {
                    AnimatedContent(screen.tab, Modifier.weight(1f), transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) }, label = "tab") { tab ->
                        when (tab) {
                            Tab.CHATS -> {
                                val chats by produceState<List<Conversation>?>(null, revision) { value = engine.conversations() }
                                chats?.let { list ->
                                    ChatsScreen(list, mesh.nearby.size, { open(Screen.Chat(it)) }, { tab(Tab.MESH) }, { tab(Tab.CONTACTS) }) { id, name -> shared(id) { Avatar(name, 52.dp, avatarColor(id), it) } }
                                }
                            }
                            Tab.MESH -> {
                                val followed by produceState<com.vishnu.veha.Followed?>(null, revision) { value = engine.followed() }
                                MeshScreen(mesh, followed, prefs.power) { if (MeshPermissions.granted(context)) MeshService.start(context) else open(Screen.Explain) }
                            }
                            Tab.CONTACTS -> {
                                val contacts by produceState<List<Contact>?>(null, revision) { value = engine.contacts() }
                                contacts?.let { ContactsScreen(it, onChat = { id -> open(Screen.Chat(id)) }, onVerify = { id -> open(Screen.Verify(id)) }, onMyCode = { open(Screen.MyCode) }, onScan = { open(Screen.Scan(null)) }) }
                            }
                            Tab.SETTINGS -> SettingsScreen(prefs, finger.available, { engine.settings.update(it) },
                                { on -> if (on) finger.enable {} else scope.launch { engine.disableFingerprint() } },
                                { context.startActivity(Intent(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, { open(Screen.Log) }, { open(Screen.SaveBackup) }, { scope.launch { engine.lock() } })
                        }
                    }
                    BottomBar(screen.tab, ::tab)
                }
                is Screen.Chat -> {
                    val data by produceState<Pair<Contact, List<StoredMessage>>?>(null, revision) { value = engine.contact(screen.id)?.let { it to engine.messages(screen.id) } }
                    data?.let { (contact, messages) ->
                        ConversationScreen(contact, messages, ::back, { open(Screen.Verify(screen.id)) }, { text -> scope.launch { engine.trySend(screen.id, text, context) } }) { shared(screen.id) { Avatar(contact.name, 46.dp, Veha.Teal, it) } }
                    }
                }
                is Screen.Verify -> {
                    val v by produceState<Verification?>(null, revision) { value = engine.verification(screen.id) }
                    v?.let { VerifyScreen(it, onBack = ::back, onMatch = { scope.launch { engine.markVerified(screen.id) } }, onRescan = { open(Screen.Scan(screen.id)) }) }
                }
                Screen.MyCode -> {
                    val card by produceState<String?>(null) { value = engine.myCard() }
                    MyCodeScreen(prefs.name, card, ::back, copyLabel = "Send as text", onCopy = {
                        card?.let { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it), null)) }
                    }) { back(); open(Screen.Scan(null)) }
                }
                is Screen.Scan -> {
                    var message by remember { mutableStateOf<String?>(null) }
                    var busy by remember { mutableStateOf(false) }
                    ScanScreen(message, busy, ::back) { code ->
                        if (!busy) {
                            busy = true
                            scope.launch {
                                when (val r = engine.scan(code, screen.expected)) {
                                    is ScanResult.Added -> { back(); open(Screen.Verify(r.contact.id)) }
                                    is ScanResult.AlreadyKnown -> { back(); open(Screen.Verify(r.contact.id)) }
                                    is ScanResult.KeyChanged -> { back(); open(Screen.KeyWarning(r.existing, r.card)) }
                                    ScanResult.IsMe -> { message = "That is your own code."; busy = false }
                                    ScanResult.Invalid -> { message = "That is not a Veha code."; busy = false }
                                }
                            }
                        }
                    }
                }
                is Screen.KeyWarning -> KeyWarningScreen(screen.existing.name, ::back,
                    { scope.launch { engine.acceptNewKey(screen.existing.id, screen.card); back(); open(Screen.Verify(screen.existing.id)) } },
                    { scope.launch { val c = engine.addAsNewPerson(screen.card); back(); open(Screen.Verify(c.id)) } })
                Screen.Log -> {
                    val log by produceState<Pair<List<SecurityEvent>, Map<String, String>>?>(null, revision) { value = engine.securityLog() }
                    log?.let { LogScreen(it.first, it.second, ::back) }
                }
                Screen.SaveBackup -> SaveBackup(engine, ::back)
                Screen.Explain -> ExplainScreen(Build.VERSION.SDK_INT < 33, ::askPermissions, ::back)
            }
        }
    }
    SystemBars(darkTop = top is Screen.Chat || top is Screen.KeyWarning, darkBottom = top is Screen.Tabs || top is Screen.Chat)
    if (burst.value < 1f) Burst(burst.value)
}

private suspend fun Engine.trySend(id: String, text: String, context: android.content.Context) = try {
    send(id, text)
} catch (e: StorageFullException) {
    android.widget.Toast.makeText(context, e.message, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun SaveBackup(engine: Engine, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as com.vishnu.veha.VehaApp
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        app.choosingFile = false
        val data = bytes
        bytes = null
        if (uri != null && data != null) scope.launch {
            message = try {
                withContext(Dispatchers.IO) { checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) } }
                "Backup saved."
            } catch (_: java.io.IOException) { "The file could not be written. Try another place." }
        }
    }
    BackupScreen(busy, message, onBack) { pass ->
        busy = true
        scope.launch { bytes = engine.export(pass); busy = false; app.choosingFile = true; save.launch("veha-backup.veha") }
    }
}
