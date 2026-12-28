package veha.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer

sealed interface ImportResult {
    data class Done(val contacts: Int, val messages: Int) : ImportResult
    data object WrongPassphraseOrDamaged : ImportResult
    data object NotEmpty : ImportResult
}

/**
 * A passphrase-protected copy of the identity, contacts, chats and security log. Envelopes
 * carried for other people are not included.
 */
class Backup(private val crypto: Crypto, private val ops: Int = 3, private val memBytes: Int = 128 * 1024 * 1024) {

    fun export(store: PrivateStore, passphrase: String, now: Long): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE) { "Use at least $MIN_PASSPHRASE characters" }
        store.appendSecurityEvent(SecurityEvent(now, SecurityEventType.DATA_EXPORTED, null))
        val body = ByteArrayOutputStream()
        DataOutputStream(body).run {
            bytes(checkNotNull(store.loadIdentity()))
            val contacts = store.contacts()
            writeInt(contacts.size)
            for (c in contacts) {
                text(c.id); text(c.name); bytes(c.identity.signPk); bytes(c.identity.boxPk); text(c.state.name); writeLong(c.addedAt)
                val messages = store.messages(c.id)
                writeInt(messages.size)
                for (m in messages) {
                    bytes(m.id.bytes); text(m.direction.name); text(m.text); writeLong(m.sentAt); writeLong(m.expiresAt)
                    text(m.status.name); writeInt(m.hops)
                }
            }
            val events = store.securityEvents()
            writeInt(events.size)
            for (e in events) { writeLong(e.at); text(e.type.name); text(e.contactId ?: "") }
        }
        val salt = crypto.randomBytes(Crypto.PWHASH_SALT)
        val head = ByteBuffer.allocate(HEAD).put(MAGIC).putInt(ops).putInt(memBytes).put(salt).array()
        return head + crypto.encrypt(body.toByteArray(), crypto.stretch(passphrase.toByteArray(), salt, ops, memBytes), head)
    }

    /** Only into a store with no identity yet. A failed import changes nothing. */
    fun import(store: PrivateStore, file: ByteArray, passphrase: String, now: Long): ImportResult {
        if (store.loadIdentity() != null) return ImportResult.NotEmpty
        val plain = parseOrNull {
            val b = ByteBuffer.wrap(file)
            val head = b.take(HEAD)
            val h = ByteBuffer.wrap(head)
            if (!h.take(MAGIC.size).contentEquals(MAGIC)) throw MalformedException("not a backup")
            val ops = h.getInt(); val mem = h.getInt()
            // The header is not trusted yet, so it may not ask for unlimited work.
            if (ops !in 1..10 || mem !in 8_192..512 * 1024 * 1024) throw MalformedException("limits")
            crypto.decrypt(b.take(b.remaining()), crypto.stretch(passphrase.toByteArray(), h.take(Crypto.PWHASH_SALT), ops, mem), head)
        } ?: return ImportResult.WrongPassphraseOrDamaged
        return try { store.transaction { restore(store, plain, now) } } catch (_: IOException) {
            ImportResult.WrongPassphraseOrDamaged
        } catch (_: IllegalArgumentException) {
            ImportResult.WrongPassphraseOrDamaged
        }
    }

    private fun restore(store: PrivateStore, plain: ByteArray, now: Long): ImportResult = DataInputStream(ByteArrayInputStream(plain)).run {
        var messages = 0
        store.saveIdentity(bytes(), now)
        val contacts = readInt()
        repeat(contacts) {
            val id = text()
            store.upsertContact(Contact(id, text(), PublicIdentity(bytes(), bytes()), ContactState.valueOf(text()), readLong()))
            repeat(readInt()) {
                store.insertMessage(StoredMessage(Id16(bytes()), id, Direction.valueOf(text()), text(), readLong(), readLong(),
                    DeliveryStatus.valueOf(text()), readInt()))
                messages++
            }
        }
        repeat(readInt()) { store.appendSecurityEvent(SecurityEvent(readLong(), SecurityEventType.valueOf(text()), text().ifEmpty { null })) }
        store.appendSecurityEvent(SecurityEvent(now, SecurityEventType.DATA_IMPORTED, null))
        ImportResult.Done(contacts, messages)
    }

    private fun DataOutputStream.bytes(b: ByteArray) { writeInt(b.size); write(b) }
    private fun DataOutputStream.text(s: String) = bytes(s.toByteArray())
    private fun DataInputStream.bytes(): ByteArray {
        val n = readInt()
        if (n !in 0..available()) throw IOException("length")
        return ByteArray(n).also(::readFully)
    }
    private fun DataInputStream.text() = bytes().toString(Charsets.UTF_8)

    companion object {
        const val MIN_PASSPHRASE = 12
        private val MAGIC = "VEHABK1\n".toByteArray()
        private val HEAD = MAGIC.size + 8 + Crypto.PWHASH_SALT
    }
}
