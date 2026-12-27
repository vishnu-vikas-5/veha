package veha.core

import java.nio.ByteBuffer

sealed interface Content {
    val sentAt: Long

    data class Text(override val sentAt: Long, val text: String) : Content {
        override fun toString() = "Text(redacted)"
    }

    /** Confirms that [messageId] reached the recipient after [hops] hops. */
    data class Receipt(override val sentAt: Long, val messageId: Id16, val hops: Int) : Content
}

/** Builds and opens the end-to-end encrypted part of an envelope. */
class Sealer(private val crypto: Crypto) {

    /** A key only the two contacts know. It recognises tags and cannot decrypt anything. */
    fun tagKey(me: Identity, them: PublicIdentity): ByteArray =
        crypto.hash(32, "veha-tag-key-v1".toByteArray(), crypto.sharedKey(them.boxPk, me.box.secretKey))

    fun tag(tagKey: ByteArray, sender: PublicIdentity, id: Id16): Id16 =
        Id16(crypto.hash(Id16.SIZE, "veha-tag-v1".toByteArray() + sender.bytes + id.bytes, tagKey))

    fun seal(
        me: Identity, to: PublicIdentity, content: Content, id: Id16, now: Long,
        lifetimeMs: Long, maxHops: Int,
    ): Envelope {
        val created = now - Math.floorMod(now, MINUTE)
        val relay = me.relayKey(crypto, Math.floorDiv(now, DAY))
        val tag = tag(tagKey(me, to), me.public, id)
        val header = Envelope.header(id, created, created + lifetimeMs, maxHops, tag, relay.publicKey)
        val body = encodeContent(content)
        val sig = crypto.sign(innerSigned(header, to, body), me.sign.secretKey)
        val payload = crypto.seal(pad(sig + ByteBuffer.allocate(4).putInt(body.size).array() + body), to.boxPk)
        val outer = crypto.sign(Envelope.DOMAIN + header + payload, relay.secretKey)
        return Envelope(id, created, created + lifetimeMs, maxHops, tag, relay.publicKey, payload, outer, 0)
    }

    /** Null means it was not really from [from], not for me, or was altered. */
    fun open(me: Identity, from: PublicIdentity, envelope: Envelope): Content? = parseOrNull {
        val plain = crypto.openSealed(envelope.payload, me.box.publicKey, me.box.secretKey)
            ?: throw MalformedException("cannot open")
        val b = ByteBuffer.wrap(plain)
        val sig = b.take(Crypto.SIG)
        val body = b.take(b.getInt())
        while (b.hasRemaining()) if (b.get() != 0.toByte()) throw MalformedException("padding")
        if (!crypto.verify(sig, innerSigned(envelope.header(), me.public, body), from.signPk)) {
            throw MalformedException("inner signature")
        }
        decodeContent(body)
    }

    private fun innerSigned(header: ByteArray, to: PublicIdentity, body: ByteArray) =
        "veha-content-v1".toByteArray() + header + to.bytes + body

    private fun encodeContent(c: Content): ByteArray = when (c) {
        is Content.Text -> {
            val text = c.text.toByteArray()
            require(text.isNotEmpty() && text.size <= MAX_TEXT_BYTES) { "text length" }
            ByteBuffer.allocate(9 + text.size).put(KIND_TEXT).putLong(c.sentAt).put(text).array()
        }
        is Content.Receipt ->
            ByteBuffer.allocate(26).put(KIND_RECEIPT).putLong(c.sentAt).put(c.messageId.bytes)
                .put(c.hops.toByte()).array()
    }

    private fun decodeContent(body: ByteArray): Content {
        val b = ByteBuffer.wrap(body)
        val kind = b.get()
        val sentAt = b.getLong()
        return when (kind) {
            KIND_TEXT -> Content.Text(sentAt, b.take(b.remaining()).toString(Charsets.UTF_8))
            KIND_RECEIPT -> Content.Receipt(sentAt, Id16(b.take(16)), b.get().toInt())
            else -> throw MalformedException("kind")
        }
    }

    private fun pad(plain: ByteArray): ByteArray = plain.copyOf(BUCKETS.first { it >= plain.size })

    companion object {
        const val MAX_TEXT_BYTES = 6000
        const val MINUTE = 60_000L
        const val DAY = 86_400_000L
        private const val KIND_TEXT: Byte = 1
        private const val KIND_RECEIPT: Byte = 2
        private val BUCKETS = listOf(256, 512, 1024, 2048, 4096, 8192)

        fun validPayloadSize(size: Int) = (size - Crypto.SEAL_OVERHEAD) in BUCKETS
    }
}
