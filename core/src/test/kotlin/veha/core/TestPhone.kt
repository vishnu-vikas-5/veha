package veha.core

import veha.jvm.JvmCrypto
import veha.jvm.SqlitePrivateStore
import veha.jvm.SqliteRelayStore

val crypto = JvmCrypto.crypto

class Recorder : NodeListener {
    val delivered = mutableListOf<Id16>()
    val rejections = mutableListOf<Rejection>()
    var sent = 0
    var accepted = 0
    override fun messageDelivered(contactId: String, messageId: Id16, hops: Int) { delivered += messageId }
    override fun rejected(reason: Rejection) { rejections += reason }
    override fun envelopeSent(digest: Id16, peer: String, bytes: Int) { sent++ }
    override fun envelopeAccepted(digest: Id16, peer: String, hops: Int) { accepted++ }
}

class Phone(val name: String, val net: Net, config: NodeConfig, val relay: RelayStore = SqliteRelayStore()) {
    val identity = Identity.create(crypto)
    val private = SqlitePrivateStore()
    val vault = Vault(identity, private)
    val seen = Recorder()
    val node = VehaNode(relay, crypto, config, { net.now }, seen)

    init { node.unlock(vault) }

    fun knows(other: Phone) {
        private.upsertContact(Contact(other.name, other.name, other.identity.public, ContactState.VERIFIED, net.now))
        node.refreshContacts()
    }
    fun say(to: Phone, text: String): Id16 {
        val (message, frames) = node.send(to.name, text)
        net.pump(name, frames)
        return message.id
    }
    fun status(to: Phone, id: Id16) = private.message(to.name, id)!!
    fun inbox(from: Phone) = private.messages(from.name).filter { it.direction == Direction.IN }.map { it.text }
}

/** Delivers every frame immediately, with an optional tap that can change or drop frames. */
class Net(private val config: NodeConfig = NodeConfig()) {
    var now = 1_800_000_000_000L
    val phones = LinkedHashMap<String, Phone>()
    var tap: (from: String, to: String, bytes: ByteArray) -> ByteArray? = { _, _, b -> b }
    var frames = 0

    fun phone(name: String, config: NodeConfig = this.config, relay: RelayStore = SqliteRelayStore()) =
        Phone(name, this, config, relay).also { phones[name] = it }

    fun introduce(a: Phone, b: Phone) { a.knows(b); b.knows(a) }

    fun link(a: Phone, b: Phone) {
        val fromA = a.node.onConnected(b.name)
        val fromB = b.node.onConnected(a.name)
        pump(a.name, fromA)
        pump(b.name, fromB)
    }
    fun unlink(a: Phone, b: Phone) {
        pump(a.name, a.node.onDisconnected(b.name))
        pump(b.name, b.node.onDisconnected(a.name))
    }
    fun meet(a: Phone, b: Phone) { link(a, b); unlink(a, b) }

    fun pump(from: String, first: List<Outbound>) {
        val queue = ArrayDeque(first.map { from to it })
        while (queue.isNotEmpty()) {
            check(++frames < 1_000_000) { "frames never settle" }
            val (sender, f) = queue.removeFirst()
            val bytes = tap(sender, f.peer, f.bytes) ?: continue
            phones.getValue(f.peer).node.onFrame(sender, bytes).forEach { queue += f.peer to it }
        }
    }
    fun pass(ms: Long) {
        now += ms
        phones.values.forEach { pump(it.name, it.node.tick()) }
    }
}
