package veha.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import veha.jvm.SqlitePrivateStore

class AuthTest {
    @Test fun `lockout delays grow, then hold`() {
        val p = LockoutPolicy()
        assertEquals(listOf(0L, 0, 0, 0, 0, 30_000, 60_000, 300_000, 900_000, 3_600_000, 3_600_000), (0..10).map(p::delayAfter))
        assertEquals(20_000, p.remaining(5, 1000, 11_000))
        assertEquals(0, p.remaining(5, 1000, 31_000))
        assertEquals(30_000, p.remaining(5, 1000, 0), "a clock set back does not shorten the wait")
    }

    @Test fun `wipe is off by default`() {
        assertFalse(LockoutPolicy().shouldWipe(1000))
        assertTrue(LockoutPolicy(wipeAfter = 10).shouldWipe(10))
        assertFalse(LockoutPolicy(wipeAfter = 10).shouldWipe(9))
    }

    private val me = Identity.create(crypto)
    private val ann = Identity.create(crypto)
    private val store = SqlitePrivateStore()
    private val book = ContactBook(crypto, Vault(me, store)) { 5 }
    private fun card(who: Identity, name: String) = ContactCard.encode(crypto, who, name)

    @Test fun `scan, verify, then a changed key warns and drops verification`() {
        val added = (book.scan(card(ann, "Ann")) as ScanResult.Added).contact
        assertEquals(ContactState.UNVERIFIED, added.state)
        book.markVerified(added.id)
        assertInstanceOf(ScanResult.AlreadyKnown::class.java, book.scan(card(ann, "Ann")))

        val newKeys = Identity.create(crypto)
        val warned = book.scan(card(newKeys, "ann")) as ScanResult.KeyChanged
        assertEquals(ann.public, store.contact(added.id)!!.identity, "nothing changes before the user decides")
        assertInstanceOf(ScanResult.KeyChanged::class.java, book.scan(card(newKeys, "Other name"), expected = added.id))

        book.acceptNewKey(added.id, warned.card)
        assertEquals(ContactState.KEY_CHANGED, store.contact(added.id)!!.state)
        assertEquals(
            listOf(SecurityEventType.CONTACT_ADDED, SecurityEventType.CONTACT_VERIFIED, SecurityEventType.KEY_CHANGED),
            store.securityEvents().map { it.type },
        )
    }

    @Test fun `bad cards and my own card are refused`() {
        assertEquals(ScanResult.IsMe, book.scan(card(me, "Me")))
        listOf("", "veha1:", "veha1:%%%", "https://example.com", card(ann, "Ann").dropLast(3) + "AAA").forEach {
            assertEquals(ScanResult.Invalid, book.scan(it))
        }
    }

    @Test fun `safety number is the same on both sides and changes with the key`() {
        val n = safetyNumber(crypto, me.public, ann.public)
        assertEquals(n, safetyNumber(crypto, ann.public, me.public))
        assertTrue(Regex("(\\d{5} ){11}\\d{5}").matches(n))
        assertNotEquals(n, safetyNumber(crypto, me.public, Identity.create(crypto).public))
    }
}
