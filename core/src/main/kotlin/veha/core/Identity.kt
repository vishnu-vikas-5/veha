package veha.core

import java.nio.ByteBuffer
import java.util.Base64

/** The public half of a person: what a QR code carries. */
class PublicIdentity(val signPk: ByteArray, val boxPk: ByteArray) {
    init { require(signPk.size == Crypto.SIGN_PK && boxPk.size == Crypto.BOX_PK) }

    val bytes: ByteArray get() = signPk + boxPk

    override fun equals(other: Any?) =
        other is PublicIdentity && signPk.contentEquals(other.signPk) && boxPk.contentEquals(other.boxPk)
    override fun hashCode() = signPk.contentHashCode() * 31 + boxPk.contentHashCode()
}

/** My long-term keys. Never log or serialise this except into the encrypted private database. */
class Identity(val sign: KeyPairBytes, val box: KeyPairBytes, private val relaySecret: ByteArray) {
    val public = PublicIdentity(sign.publicKey, box.publicKey)

    /** The outer signing key for one UTC day. Relays cannot link two days to each other. */
    fun relayKey(crypto: Crypto, day: Long): KeyPairBytes {
        val input = "veha-relay-key-v1".toByteArray() + ByteBuffer.allocate(8).putLong(day).array()
        return crypto.signingPairFromSeed(crypto.hash(32, input, relaySecret))
    }

    fun secretBytes(): ByteArray =
        sign.publicKey + sign.secretKey + box.publicKey + box.secretKey + relaySecret

    override fun toString() = "Identity(secret)"

    companion object {
        fun create(crypto: Crypto) =
            Identity(crypto.newSigningPair(), crypto.newBoxPair(), crypto.randomBytes(32))

        fun fromSecretBytes(bytes: ByteArray): Identity {
            val b = ByteBuffer.wrap(bytes)
            val sign = KeyPairBytes(b.take(Crypto.SIGN_PK), b.take(Crypto.SIGN_SK))
            val box = KeyPairBytes(b.take(Crypto.BOX_PK), b.take(Crypto.BOX_SK))
            val relay = b.take(32)
            if (b.hasRemaining()) throw MalformedException("identity length")
            return Identity(sign, box, relay)
        }
    }
}

/** What a QR code contains. The signature proves the encryption key belongs to the signing key. */
class ContactCard(val name: String, val identity: PublicIdentity) {
    companion object {
        private const val PREFIX = "veha1:"
        private const val MAX_NAME_BYTES = 120
        private val DOMAIN = "veha-card-v1".toByteArray()

        fun encode(crypto: Crypto, me: Identity, name: String): String {
            val nameBytes = name.toByteArray()
            require(name.isNotBlank() && nameBytes.size <= MAX_NAME_BYTES) { "bad name length" }
            val body = me.public.bytes + nameBytes
            val sig = crypto.sign(DOMAIN + body, me.sign.secretKey)
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(sig + body)
        }

        fun decode(crypto: Crypto, text: String): ContactCard? = parseOrNull {
            if (!text.startsWith(PREFIX) || text.length > 600) throw MalformedException("not a card")
            val b = ByteBuffer.wrap(Base64.getUrlDecoder().decode(text.substring(PREFIX.length)))
            val sig = b.take(Crypto.SIG)
            val id = PublicIdentity(b.take(Crypto.SIGN_PK), b.take(Crypto.BOX_PK))
            val nameBytes = b.take(b.remaining())
            val name = nameBytes.toString(Charsets.UTF_8)
            if (name.isBlank() || nameBytes.size > MAX_NAME_BYTES) throw MalformedException("name")
            if (!crypto.verify(sig, DOMAIN + id.bytes + nameBytes, id.signPk)) {
                throw MalformedException("card signature")
            }
            ContactCard(name, id)
        }
    }
}

/** Sixty digits both people compare. The order of the two people does not matter. */
fun safetyNumber(crypto: Crypto, a: PublicIdentity, b: PublicIdentity): String {
    val (first, second) = listOf(a.bytes, b.bytes).sortedBy { it.toHex() }
    val h = crypto.hash(64, "veha-safety-v1".toByteArray() + first + second)
    return (0 until 12).joinToString(" ") { i ->
        var v = 0L
        for (j in 0 until 5) v = (v shl 8) or (h[i * 5 + j].toLong() and 0xff)
        "%05d".format(v % 100_000)
    }
}
