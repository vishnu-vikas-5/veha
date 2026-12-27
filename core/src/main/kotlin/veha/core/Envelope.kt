package veha.core

import java.nio.ByteBuffer

/**
 * One sealed message as relays see it. Everything except [hopCount] is covered by the
 * signature. [hopCount] changes at every relay, so it cannot be signed and is only a hint.
 */
class Envelope(
    val id: Id16,
    val createdAt: Long,
    val expiresAt: Long,
    val maxHops: Int,
    val recipientTag: Id16,
    val relayPk: ByteArray,
    val payload: ByteArray,
    val signature: ByteArray,
    val hopCount: Int,
) {
    val ttl: Int get() = maxHops - hopCount

    fun header() = header(id, createdAt, expiresAt, maxHops, recipientTag, relayPk)
    fun signedBytes(): ByteArray = header() + payload
    fun withHopCount(hops: Int) =
        Envelope(id, createdAt, expiresAt, maxHops, recipientTag, relayPk, payload, signature, hops)

    fun signatureValid(crypto: Crypto) = crypto.verify(signature, DOMAIN + signedBytes(), relayPk)

    /** Identifies the exact signed content. Used for dedupe and summaries. */
    fun digest(crypto: Crypto) = Id16(crypto.hash(Id16.SIZE, "veha-digest-v1".toByteArray() + signedBytes()))

    fun encode(): ByteArray = ByteBuffer.allocate(HEADER + 1 + Crypto.SIG + payload.size)
        .put(header()).put(hopCount.toByte()).put(signature).put(payload).array()

    companion object {
        const val VERSION: Byte = 1
        const val HEADER = 1 + 16 + 8 + 8 + 1 + 16 + 32
        const val DEFAULT_MAX_HOPS = 7
        const val HOP_CEILING = 15
        val DOMAIN = "veha-envelope-v1".toByteArray()

        fun header(
            id: Id16, createdAt: Long, expiresAt: Long, maxHops: Int, tag: Id16, relayPk: ByteArray,
        ): ByteArray = ByteBuffer.allocate(HEADER)
            .put(VERSION).put(id.bytes).putLong(createdAt).putLong(expiresAt)
            .put(maxHops.toByte()).put(tag.bytes).put(relayPk).array()

        fun decode(bytes: ByteArray): Envelope? = parseOrNull {
            val b = ByteBuffer.wrap(bytes)
            if (b.get() != VERSION) throw MalformedException("version")
            val id = Id16(b.take(16))
            val created = b.getLong()
            val expires = b.getLong()
            val maxHops = b.get().toInt()
            val tag = Id16(b.take(16))
            val pk = b.take(32)
            val hops = b.get().toInt()
            val sig = b.take(Crypto.SIG)
            val payload = b.take(b.remaining())
            if (maxHops !in 1..HOP_CEILING || hops !in 0..maxHops) throw MalformedException("hops")
            if (!Sealer.validPayloadSize(payload.size)) throw MalformedException("payload size")
            Envelope(id, created, expires, maxHops, tag, pk, payload, sig, hops)
        }
    }
}
