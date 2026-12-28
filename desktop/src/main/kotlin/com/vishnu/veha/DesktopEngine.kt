package com.vishnu.veha

import com.vishnu.veha.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import veha.core.*
import veha.jvm.JvmCrypto
import veha.jvm.SqlitePrivateStore
import veha.jvm.SqliteRelayStore
import veha.lan.LanListener
import veha.lan.LanMesh
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import java.util.concurrent.Executors

enum class Stage { SETUP, LOCKED, UNLOCKED }

private class DiskBlob(private val file: File) : Blob {
    override fun read(): ByteArray? = if (file.exists()) file.readBytes() else null
    override fun write(bytes: ByteArray) {
        val fresh = File(file.path + ".new")
        FileChannel.open(fresh.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use {
            it.write(java.nio.ByteBuffer.wrap(bytes)); it.force(true)
        }
        Files.move(fresh.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
    override fun delete() { file.delete() }
}

/** Another copy of Veha already uses this folder. */
class AlreadyRunning : Exception()

/**
 * The laptop's node. A laptop has no Android Keystore, so everything on disk, the relay database
 * included, stays closed until the passphrase is entered once. Locking the screen later hides
 * the chats but keeps relaying.
 */
class DesktopEngine(private val folder: File, port: Int = LanMesh.PORT, private val memBytes: Int = 256 * 1024 * 1024) : AutoCloseable {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "veha-engine").apply { isDaemon = true } }.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + thread)
    private val crypto = JvmCrypto.crypto

    init {
        folder.mkdirs()
        if ("posix" in folder.toPath().fileSystem.supportedFileAttributeViews()) {
            Files.setPosixFilePermissions(folder.toPath(), PosixFilePermissions.fromString("rwx------"))
        }
    }
    private val inUse = FileChannel.open(File(folder, "in-use").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        .also { if (it.tryLock() == null) { it.close(); throw AlreadyRunning() } }

    private val started = System.nanoTime()
    private val run = (System.currentTimeMillis() / 1000).toInt()
    private val pins = PinVault(crypto, { crypto.hash(32, it) }, DiskBlob(File(folder, "vault")), DiskBlob(File(folder, "attempts")),
        // A new run counts as a restart, so closing the app does not shorten a wait.
        { Uptime(run, (System.nanoTime() - started) / 1_000_000, System.currentTimeMillis()) },
        { prefsFlow.value.wipeAfter.let { LockoutPolicy(wipeAfter = if (it > 0) it else null) } }, 3, memBytes, PassphraseRules::problem)
    private val relayKey = DiskBlob(File(folder, "relay-key"))

    private val prefsFlow = MutableStateFlow(loadPrefs())
    val prefs: StateFlow<Prefs> = prefsFlow
    private val stageFlow = MutableStateFlow(if (pins.exists) Stage.LOCKED else Stage.SETUP)
    val stage: StateFlow<Stage> = stageFlow
    private val meshFlow = MutableStateFlow(MeshState())
    val mesh: StateFlow<MeshState> = meshFlow
    private val revisionFlow = MutableStateFlow(0)
    val revision: StateFlow<Int> = revisionFlow
    @Volatile var onArrival: () -> Unit = {}

    private class Open(val key: ByteArray, val store: SqlitePrivateStore, val vault: Vault, val contacts: ContactBook)
    private var open: Open? = null
    private var relay: SqliteRelayStore? = null
    private var node: VehaNode? = null
    private val handedTo = HashMap<Id16, String>()
    private val linked = LinkedHashSet<String>()

    private val lan: LanMesh = LanMesh(object : LanListener {
        override fun connected(peer: String) = on { linked += peer; transmit(it.onConnected(peer)); showMesh() }
        override fun gone(peer: String) = on { linked -= peer; transmit(it.onDisconnected(peer)); showMesh() }
        override fun received(peer: String, frame: ByteArray) = on { transmit(it.onFrame(peer, frame)) }
        override fun changed(nearby: Set<String>, problem: String?) = meshFlow.update { it.copy(running = true, searching = problem == null, nearby = nearby.toList(), problem = problem) }
        private fun on(block: (VehaNode) -> Unit) { scope.launch { node?.let(block) } }
    }, port)

    private suspend fun <T> work(block: () -> T): T = withContext(thread) { block() }
    private fun requireOpen() = open ?: throw LockedException()
    private fun changed() { revisionFlow.update { it + 1 } }
    private fun transmit(frames: List<Outbound>) { frames.forEach { lan.send(it.peer, it.bytes) } }
    private fun showMesh() {
        val carried = relay?.carriedForOthers(System.currentTimeMillis()) ?: 0
        meshFlow.update { it.copy(connected = linked.toSet(), carried = carried) }
    }

    // ---- setup and lock ----

    suspend fun createIdentity(name: String, passphrase: String) = work {
        val key = pins.create(passphrase)
        val store = SqlitePrivateStore(File(folder, PRIVATE).path, key)
        store.saveIdentity(Identity.create(crypto).secretBytes(), System.currentTimeMillis())
        update { it.copy(name = name.trim()) }
        opened(key, store, emptyList())
    }

    suspend fun restore(name: String, passphrase: String, file: ByteArray, backupPassphrase: String): ImportResult = work {
        val key = pins.create(passphrase)
        val store = SqlitePrivateStore(File(folder, PRIVATE).path, key)
        val result = Backup(crypto).import(store, file, backupPassphrase, System.currentTimeMillis())
        if (result is ImportResult.Done) {
            update { it.copy(name = name.trim()) }
            opened(key, store, emptyList())
        } else {
            store.close()
            File(folder, PRIVATE).delete()
            pins.destroy()
        }
        result
    }

    suspend fun unlock(passphrase: String): UnlockResult = work {
        pins.unlock(passphrase).also {
            when (it) {
                is UnlockResult.Opened -> opened(it.key, SqlitePrivateStore(File(folder, PRIVATE).path, it.key), it.failedAt)
                UnlockResult.Wipe -> wipe()
                else -> {}
            }
        }
    }

    suspend fun waitMs() = work { pins.waitMs() }

    private fun opened(key: ByteArray, store: SqlitePrivateStore, failedAt: List<Long>) {
        val vault = Vault(Identity.fromSecretBytes(checkNotNull(store.loadIdentity())), store)
        failedAt.forEach { store.appendSecurityEvent(SecurityEvent(it, SecurityEventType.UNLOCK_FAILED, null)) }
        open = Open(key, store, vault, ContactBook(crypto, vault, System::currentTimeMillis))
        val n = node ?: startRelaying(key)
        transmit(n.unlock(vault))
        stageFlow.value = Stage.UNLOCKED
        changed()
    }

    private fun startRelaying(key: ByteArray): VehaNode {
        val secret = relayKey.read()?.let { checkNotNull(crypto.decrypt(it, key, RELAY_CONTEXT)) { "relay key does not match" } }
            ?: crypto.randomBytes(32).also { relayKey.write(crypto.encrypt(it, key, RELAY_CONTEXT)) }
        val store = SqliteRelayStore(File(folder, RELAY).path, secret).also { relay = it }
        store.purgeEncounters(System.currentTimeMillis() - 30 * 24 * NodeConfig.HOUR)
        return VehaNode(store, crypto, config(), System::currentTimeMillis, Listener()).also { n ->
            node = n
            lan.start()
            scope.launch { while (isActive) { transmit(n.tick()); showMesh(); delay(1_000) } }
        }
    }

    private fun config() = prefsFlow.value.let { NodeConfig(lifetimeMs = it.expiryHours * NodeConfig.HOUR, storageCapBytes = it.storageCapMb * 1024L * 1024) }

    suspend fun lock() = work {
        val o = open ?: return@work
        stageFlow.value = Stage.LOCKED
        node?.lock()
        open = null
        handedTo.clear()
        o.store.close()
        o.key.fill(0)
    }

    private fun wipe() {
        lan.close(); relay?.close(); open?.store?.close(); inUse.close()
        folder.listFiles()?.forEach { it.delete() }
        Runtime.getRuntime().halt(0)
    }

    override fun close() {
        lan.close()
        thread.executor.execute { open?.store?.close(); relay?.close(); open = null; relay = null; node = null; inUse.close() }
        (thread.executor as java.util.concurrent.ExecutorService).run { shutdown(); awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS) }
    }

    // ---- chats and contacts ----

    suspend fun conversations() = work { open?.store?.conversations().orEmpty() }
    suspend fun messages(contactId: String) = work { open?.store?.messages(contactId).orEmpty() }
    suspend fun contacts() = work { open?.store?.contacts().orEmpty() }
    suspend fun contact(id: String) = work { open?.store?.contact(id) }
    suspend fun send(contactId: String, text: String) = work {
        requireOpen()
        transmit(checkNotNull(node).send(contactId, text).second)
        changed()
    }

    suspend fun myCard() = work { ContactCard.encode(crypto, requireOpen().vault.identity, prefsFlow.value.name) }
    suspend fun scan(text: String, expected: String? = null) = work { requireOpen().contacts.scan(text.trim(), expected).also { contactsChanged() } }
    suspend fun addAsNewPerson(card: ContactCard) = work { requireOpen().contacts.addAsNewPerson(card).also { contactsChanged() } }
    suspend fun acceptNewKey(id: String, card: ContactCard) = work { requireOpen().contacts.acceptNewKey(id, card).also { contactsChanged() } }
    suspend fun markVerified(id: String) = work { requireOpen().contacts.markVerified(id); changed() }
    suspend fun verification(id: String) = work { requireOpen().let { Verification(checkNotNull(it.store.contact(id)), it.contacts.safetyNumber(id)) } }
    private fun contactsChanged() { node?.refreshContacts(); changed() }

    suspend fun followed(): Followed? = work {
        val store = open?.store ?: return@work null
        val m = store.undelivered().lastOrNull()
            ?: store.conversations().flatMap { store.messages(it.contactId) }.filter { it.direction == Direction.OUT }.maxByOrNull { it.sentAt }
            ?: return@work null
        Followed(checkNotNull(store.contact(m.contactId)).name, m, handedTo[m.id])
    }

    suspend fun securityLog() = work { open?.store?.run { securityEvents().reversed() to contacts().associate { it.id to it.name } } }
    suspend fun export(passphrase: String) = work { Backup(crypto).export(requireOpen().store, passphrase, System.currentTimeMillis()).also { changed() } }

    // ---- settings ----

    fun update(change: (Prefs) -> Prefs) {
        val p = change(prefsFlow.value)
        prefsFlow.value = p
        val file = Properties().apply {
            setProperty("name", p.name); setProperty("cap", "${p.storageCapMb}"); setProperty("expiry", "${p.expiryHours}")
            setProperty("autolock", "${p.autoLockSeconds}"); setProperty("wipe", "${p.wipeAfter}")
        }
        File(folder, SETTINGS).writer().use { file.store(it, null) }
        scope.launch { node?.updateLimits(p.expiryHours * NodeConfig.HOUR, p.storageCapMb * 1024L * 1024) }
    }

    private fun loadPrefs(): Prefs {
        val file = Properties()
        try { File(folder, SETTINGS).reader().use(file::load) } catch (_: IOException) {}
        fun number(key: String, otherwise: Int) = file.getProperty(key)?.toIntOrNull() ?: otherwise
        return Prefs(file.getProperty("name", ""), storageCapMb = number("cap", 50), expiryHours = number("expiry", 48), autoLockSeconds = number("autolock", 300), wipeAfter = number("wipe", 0))
    }

    private inner class Listener : NodeListener {
        override fun handedOver(messageId: Id16, mine: Boolean, peer: String) { if (mine) { handedTo[messageId] = peer; changed() } }
        override fun arrivedWhileLocked() = onArrival()
        override fun messageDelivered(contactId: String, messageId: Id16, hops: Int) { changed(); onArrival() }
        override fun statusChanged(contactId: String, messageId: Id16, status: DeliveryStatus, hops: Int) = changed()
    }

    companion object {
        private const val PRIVATE = "private.db"
        private const val RELAY = "relay.db"
        private const val SETTINGS = "settings.properties"
        private val RELAY_CONTEXT = "veha-laptop-relay-key-v1".toByteArray()

        fun defaultFolder(): File {
            System.getProperty("veha.home")?.let { return File(it) }
            val home = System.getProperty("user.home")
            val os = System.getProperty("os.name").lowercase()
            return when {
                "mac" in os -> File(home, "Library/Application Support/Veha")
                "win" in os -> File(System.getenv("APPDATA") ?: home, "Veha")
                else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "veha")
            }
        }
    }
}
