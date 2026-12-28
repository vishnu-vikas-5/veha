package com.vishnu.veha

import android.app.ActivityManager
import android.content.Context
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.vishnu.veha.data.Databases
import com.vishnu.veha.data.PrivateDatabase
import com.vishnu.veha.data.RoomPrivateStore
import com.vishnu.veha.data.RoomRelayStore
import com.vishnu.veha.data.Settings
import com.vishnu.veha.security.DeviceKeys
import com.vishnu.veha.security.FileBlob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import veha.core.*
import java.io.File
import java.util.concurrent.Executors
import javax.crypto.Cipher

enum class Stage { LOADING, SETUP, LOCKED, UNLOCKED }

/** Owns the node and both databases. Everything touching them runs on one thread. */
class Engine(private val context: Context, val settings: Settings) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "veha-engine") }.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + thread)

    private val crypto by lazy { Crypto(LazySodiumAndroid(SodiumAndroid())) }
    private val keys = DeviceKeys(context)
    private val folder = File(context.noBackupFilesDir, "keys").apply { mkdirs() }
    private val biometricBlob = FileBlob(File(folder, "biometric"))
    private val pins by lazy {
        PinVault(crypto, keys.pinSecret, FileBlob(File(folder, "vault")), FileBlob(File(folder, "attempts")), keys::uptime,
            { settings.prefs.value.wipeAfter.let { LockoutPolicy(wipeAfter = if (it > 0) it else null) } })
    }
    private val relay by lazy {
        RoomRelayStore(Databases.openRelay(context, keys.relayDatabaseKey(FileBlob(File(folder, "relay"))) { crypto.randomBytes(32) }))
    }
    private val node by lazy { VehaNode(relay, crypto, config(), System::currentTimeMillis, Listener()) }

    private class Open(val key: ByteArray, val db: PrivateDatabase, val vault: Vault, val contacts: ContactBook)
    private var open: Open? = null
    private val handedTo = HashMap<Id16, String>()

    private val stageFlow = MutableStateFlow(Stage.LOADING)
    val stage: StateFlow<Stage> = stageFlow
    private val meshFlow = MutableStateFlow(MeshState())
    val mesh: StateFlow<MeshState> = meshFlow
    private val revisionFlow = MutableStateFlow(0)
    /** Goes up whenever something on screen may have changed. */
    val revision: StateFlow<Int> = revisionFlow
    /** Goes up when this phone gains an envelope, so idle neighbours are worth reconnecting to. */
    @Volatile var cargo = 0L; private set

    @Volatile var transmit: (List<Outbound>) -> Unit = {}
    /** Devices on the same Wi-Fi. Frames for others are ignored by it. */
    @Volatile var transmitWifi: (List<Outbound>) -> Unit = {}
    @Volatile var onArrival: () -> Unit = {}

    init {
        scope.launch {
            stageFlow.value = if (pins.exists) Stage.LOCKED else Stage.SETUP
            settings.prefs.collect { node.updateLimits(it.expiryHours * NodeConfig.HOUR, it.storageCapMb * 1024L * 1024) }
        }
    }

    private fun config() = settings.prefs.value.let {
        NodeConfig(routing = Routing.Epidemic, lifetimeMs = it.expiryHours * NodeConfig.HOUR, storageCapBytes = it.storageCapMb * 1024L * 1024)
    }

    private fun sendOut(frames: List<Outbound>) { if (frames.isNotEmpty()) { transmit(frames); transmitWifi(frames) } }
    private suspend fun <T> work(block: () -> T): T = withContext(thread) { block() }
    private fun requireOpen() = open ?: throw LockedException()
    private fun changed() { revisionFlow.update { it + 1 } }

    // ---- setup and lock ----

    suspend fun createIdentity(name: String, pin: String) = work {
        val key = pins.create(pin)
        val db = Databases.openPrivate(context, key)
        RoomPrivateStore(db).saveIdentity(Identity.create(crypto).secretBytes(), System.currentTimeMillis())
        settings.update { it.copy(name = name.trim()) }
        opened(key, db, emptyList())
    }

    suspend fun restore(name: String, pin: String, file: ByteArray, passphrase: String): ImportResult = work {
        val key = pins.create(pin)
        val db = Databases.openPrivate(context, key)
        val result = Backup(crypto).import(RoomPrivateStore(db), file, passphrase, System.currentTimeMillis())
        if (result is ImportResult.Done) {
            settings.update { it.copy(name = name.trim()) }
            opened(key, db, emptyList())
        } else {
            db.close()
            context.deleteDatabase(Databases.PRIVATE)
            pins.destroy()
        }
        result
    }

    suspend fun unlock(pin: String): UnlockResult = work {
        pins.unlock(pin).also {
            when (it) {
                is UnlockResult.Opened -> opened(it.key, Databases.openPrivate(context, it.key), it.failedAt)
                UnlockResult.Wipe -> wipe()
                else -> {}
            }
        }
    }

    suspend fun waitMs(): Long = work { pins.waitMs() }

    /** Null when fingerprint unlock is off or fingerprints changed. */
    suspend fun fingerprintUnlockCipher(): Cipher? = work {
        if (!settings.prefs.value.fingerprint) return@work null
        biometricBlob.read()?.let(keys::biometricDecryptCipher).also { if (it == null) forgetFingerprint() }
    }

    suspend fun unlock(cipher: Cipher) = work {
        val key = keys.openWith(cipher, checkNotNull(biometricBlob.read()))
        opened(key, Databases.openPrivate(context, key), pins.clearFailures())
    }

    suspend fun fingerprintEnrolCipher(): Cipher = work { keys.biometricEncryptCipher() }

    suspend fun enableFingerprint(cipher: Cipher) = work {
        biometricBlob.write(keys.sealWith(cipher, requireOpen().key))
        settings.update { it.copy(fingerprint = true) }
    }

    suspend fun disableFingerprint() = work { forgetFingerprint() }

    private fun forgetFingerprint() {
        biometricBlob.delete()
        settings.update { it.copy(fingerprint = false) }
    }

    private fun opened(key: ByteArray, db: PrivateDatabase, failedAt: List<Long>) {
        val store = RoomPrivateStore(db)
        val vault = Vault(Identity.fromSecretBytes(checkNotNull(store.loadIdentity())), store)
        failedAt.forEach { store.appendSecurityEvent(SecurityEvent(it, SecurityEventType.UNLOCK_FAILED, null)) }
        open = Open(key, db, vault, ContactBook(crypto, vault, System::currentTimeMillis))
        sendOut(node.unlock(vault))
        stageFlow.value = Stage.UNLOCKED
        changed()
    }

    suspend fun lock() = work {
        val o = open ?: return@work
        stageFlow.value = Stage.LOCKED
        node.lock()
        open = null
        handedTo.clear()
        o.db.close()
        o.key.fill(0)
    }

    /** Erases every database, key and setting, and closes the app. */
    fun wipe() { context.getSystemService(ActivityManager::class.java).clearApplicationUserData() }

    // ---- chats and contacts ----

    suspend fun conversations() = work { open?.vault?.store?.conversations().orEmpty() }
    suspend fun messages(contactId: String) = work { open?.vault?.store?.messages(contactId).orEmpty() }
    suspend fun contacts() = work { open?.vault?.store?.contacts().orEmpty() }
    suspend fun contact(id: String) = work { open?.vault?.store?.contact(id) }

    suspend fun send(contactId: String, text: String) = work {
        requireOpen()
        val (_, frames) = node.send(contactId, text)
        sendOut(frames)
        changed()
    }

    suspend fun myCard() = work { ContactCard.encode(crypto, requireOpen().vault.identity, settings.prefs.value.name) }

    suspend fun scan(text: String, expected: String? = null) = work { requireOpen().contacts.scan(text, expected).also { contactsChanged() } }
    suspend fun addAsNewPerson(card: ContactCard) = work { requireOpen().contacts.addAsNewPerson(card).also { contactsChanged() } }
    suspend fun acceptNewKey(id: String, card: ContactCard) = work { requireOpen().contacts.acceptNewKey(id, card).also { contactsChanged() } }
    suspend fun markVerified(id: String) = work { requireOpen().contacts.markVerified(id); changed() }
    suspend fun verification(id: String) = work {
        val o = requireOpen()
        Verification(checkNotNull(o.vault.store.contact(id)), o.contacts.safetyNumber(id))
    }

    private fun contactsChanged() { node.refreshContacts(); changed() }

    suspend fun followed(): Followed? = work {
        val store = open?.vault?.store ?: return@work null
        val m = store.undelivered().lastOrNull()
            ?: store.conversations().flatMap { store.messages(it.contactId) }.filter { it.direction == Direction.OUT }.maxByOrNull { it.sentAt }
            ?: return@work null
        Followed(checkNotNull(store.contact(m.contactId)).name, m, handedTo[m.id])
    }

    suspend fun securityLog() = work { open?.vault?.store?.run { securityEvents().reversed() to contacts().associate { it.id to it.name } } }

    suspend fun export(passphrase: String) = work {
        Backup(crypto).export(requireOpen().vault.store, passphrase, System.currentTimeMillis()).also { changed() }
    }

    // ---- network ----

    fun peerConnected(alias: String) = scope.launch { sendOut(node.onConnected(alias)); refreshMesh() }
    fun peerGone(alias: String) = scope.launch { sendOut(node.onDisconnected(alias)); refreshMesh() }
    fun received(alias: String, bytes: ByteArray) = scope.launch { sendOut(node.onFrame(alias, bytes)) }
    fun tick() = scope.launch { sendOut(node.tick()); refreshMesh() }
    suspend fun hasCargo() = work { relay.offerable(System.currentTimeMillis()).isNotEmpty() }

    /** What one kind of link sees: Nearby Connections, or the shared Wi-Fi. */
    data class Radio(val searching: Boolean = false, val nearby: List<String> = emptyList(), val connected: Set<String> = emptySet(), val problem: String? = null)
    private var direct = Radio()
    private var wifi = Radio()

    @Synchronized fun meshChanged(running: Boolean, radio: Radio) { direct = radio; showRadios(running) }
    @Synchronized fun wifiChanged(running: Boolean, radio: Radio) { wifi = radio; showRadios(running) }

    private fun showRadios(running: Boolean) = meshFlow.update {
        val wifiWorks = wifi.searching && wifi.problem == null || wifi.connected.isNotEmpty()
        it.copy(running = running, searching = direct.searching || wifiWorks, nearby = direct.nearby + wifi.nearby, connected = direct.connected + wifi.connected,
            problem = direct.problem.takeIf { !wifiWorks },
            note = if (direct.problem != null && wifiWorks) "Only devices on the same Wi-Fi can be found. ${direct.problem}" else null)
    }

    private fun refreshMesh() { val n = relay.carriedForOthers(System.currentTimeMillis()); meshFlow.update { it.copy(carried = n) } }

    /** Runs from WorkManager. Needs no unlock. */
    suspend fun retention() = work {
        sendOut(node.tick())
        relay.purgeEncounters(System.currentTimeMillis() - 30 * 24 * NodeConfig.HOUR)
        refreshMesh()
    }

    private inner class Listener : NodeListener {
        override fun created(digest: Id16, messageId: Id16, isReceipt: Boolean) { cargo++ }
        override fun envelopeAccepted(digest: Id16, peer: String, hops: Int) { cargo++ }
        override fun handedOver(messageId: Id16, mine: Boolean, peer: String) { if (mine) { handedTo[messageId] = peer; changed() } }
        override fun arrivedWhileLocked() = onArrival()
        override fun messageDelivered(contactId: String, messageId: Id16, hops: Int) { changed(); onArrival() }
        override fun statusChanged(contactId: String, messageId: Id16, status: DeliveryStatus, hops: Int) = changed()
    }
}
