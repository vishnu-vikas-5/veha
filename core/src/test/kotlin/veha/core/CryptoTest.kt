package veha.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CryptoTest {
    private val sealer = Sealer(crypto)
    private val alice = Identity.create(crypto)
    private val bob = Identity.create(crypto)
    private val eve = Identity.create(crypto)
    private val now = 1_800_000_030_000L

    private fun sealed(text: String = "வணக்கம் Bob", at: Long = now) =
        sealer.seal(alice, bob.public, Content.Text(at, text), Id16(crypto.randomBytes(16)), at, 48 * NodeConfig.HOUR, 7)

    @Test fun `recipient reads exactly what was sent, including Tamil`() {
        val e = Envelope.decode(sealed().encode())!!
        assertTrue(e.signatureValid(crypto))
        assertEquals("வணக்கம் Bob", (sealer.open(bob, alice.public, e) as Content.Text).text)
    }

    @Test fun `nobody else can open it, including the sender`() {
        val e = sealed()
        assertNull(sealer.open(eve, alice.public, e))
        assertNull(sealer.open(alice, alice.public, e))
    }

    @Test fun `a message claiming the wrong sender is refused`() =
        assertNull(sealer.open(bob, eve.public, sealed()))

    @Test fun `changing any signed byte breaks the signature or the format`() {
        val good = sealed("hi").encode()
        val hopIndex = Envelope.HEADER
        for (i in good.indices) {
            if (i == hopIndex) continue
            val bad = good.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            val e = Envelope.decode(bad)
            assertTrue(e == null || !e.signatureValid(crypto), "byte $i was not protected")
        }
    }

    @Test fun `an envelope signed again by a relay is refused by the recipient`() {
        val e = sealed()
        val relay = crypto.newSigningPair()
        val expires = e.expiresAt + 1_000_000
        val header = Envelope.header(e.id, e.createdAt, expires, e.maxHops, e.recipientTag, relay.publicKey)
        val sig = crypto.sign(Envelope.DOMAIN + header + e.payload, relay.secretKey)
        val forged = Envelope(e.id, e.createdAt, expires, e.maxHops, e.recipientTag, relay.publicKey, e.payload, sig, 0)
        assertTrue(forged.signatureValid(crypto), "relays cannot tell")
        assertNull(sealer.open(bob, alice.public, forged))
        assertNotEquals(e.digest(crypto), forged.digest(crypto))
    }

    @Test fun `plaintext never appears in the envelope`() {
        val bytes = sealed("findable-secret-text").encode().toString(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("findable-secret-text"))
    }

    @Test fun `tags match for the pair, differ per message and are not matched by others`() {
        val e = sealed()
        assertEquals(e.recipientTag, sealer.tag(sealer.tagKey(bob, alice.public), alice.public, e.id))
        assertNotEquals(e.recipientTag, sealer.tag(sealer.tagKey(eve, alice.public), alice.public, e.id))
        assertNotEquals(e.recipientTag, sealed().recipientTag)
    }

    @Test fun `relay key changes each day and stays the same within a day`() {
        assertArrayEquals(sealed().relayPk, sealed(at = now + 1000).relayPk)
        assertFalse(sealed().relayPk.contentEquals(sealed(at = now + Sealer.DAY).relayPk))
        assertFalse(sealed().relayPk.contentEquals(alice.public.signPk))
    }

    @Test fun `short texts and receipts have the same size`() {
        val receipt = sealer.seal(alice, bob.public, Content.Receipt(now, Id16(ByteArray(16)), 3), Id16(ByteArray(16)), now, 3_600_000, 7)
        assertEquals(sealed("a").encode().size, receipt.encode().size)
        assertEquals(sealed("a").encode().size, sealed("a".repeat(150)).encode().size)
    }

    @Test fun `creation time is rounded for relays and exact for the recipient`() {
        val e = sealed()
        assertEquals(0, e.createdAt % 60_000)
        assertEquals(now, sealer.open(bob, alice.public, e)!!.sentAt)
    }

    @Test fun `random bytes never crash the parsers`() {
        val r = java.util.Random(7)
        repeat(20_000) {
            val junk = ByteArray(r.nextInt(400)).also(r::nextBytes)
            if (junk.isNotEmpty()) junk[0] = (r.nextInt(5)).toByte()
            Wire.decode(junk)
            Envelope.decode(junk)
        }
        val good = sealed().encode()
        for (n in good.indices) assertNull(Envelope.decode(good.copyOf(n)))
    }

    @Test fun `identity survives saving, and its text form hides the keys`() {
        val again = Identity.fromSecretBytes(alice.secretBytes())
        assertEquals(alice.public, again.public)
        assertEquals("Identity(secret)", alice.toString())
        assertFalse(Content.Text(1, "secret").toString().contains("secret"))
    }
}
