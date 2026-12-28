package veha.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import veha.jvm.Sqlite
import veha.jvm.SqlitePrivateStore
import veha.jvm.SqliteRelayStore
import java.nio.file.Path
import java.sql.SQLException

class StoreTest {
    private val sealer = Sealer(crypto)
    private val me = Identity.create(crypto)
    private val you = Identity.create(crypto)
    private val t = 1_800_000_000_000L

    private fun item(from: Identity = me, at: Long = t, mine: Boolean = false, forMe: Boolean = false, life: Long = 3_600_000): Carried {
        val e = sealer.seal(from, you.public, Content.Text(at, "x"), Id16(crypto.randomBytes(16)), at, life, 7)
        return Carried(e.digest(crypto), e, at, mine, forMe, 8, 0, e.encode().size)
    }

    /** Both implementations must behave the same, so the simulator's fast store can be trusted. */
    @TestFactory fun `relay store contract`(): List<DynamicTest> {
        val checks = listOf<Pair<String, (RelayStore) -> Unit>>(
            "round trip" to { s ->
                val i = item(); s.insert(i); s.insert(i)
                assertArrayEquals(i.envelope.encode(), s.get(i.digest)!!.envelope.encode())
                assertEquals(i.size.toLong(), s.totalBytes())
            },
            "expiry cleanup" to { s ->
                val old = item(life = 60_000); val fresh = item()
                s.insert(old); s.insert(fresh); s.markSeen(old.digest, t + 60_000)
                assertEquals(1, s.offerable(t + 60_000).size)
                assertEquals(1, s.purgeExpired(t + 60_000))
                assertNull(s.get(old.digest)); assertFalse(s.hasSeen(old.digest)); assertNotNull(s.get(fresh.digest))
                assertEquals(fresh.size.toLong(), s.totalBytes())
            },
            "handoff" to { s ->
                val i = item(mine = true); s.insert(i); s.recordHandoff(i.digest, 4)
                assertEquals(4, s.get(i.digest)!!.copies); assertEquals(1, s.handoffs(i.envelope.id))
                s.recordHandoff(i.digest, 99); assertEquals(1, s.get(i.digest)!!.copies)
                s.deleteMine(i.envelope.id); assertNull(s.get(i.digest))
            },
            "hop count replacement" to { s ->
                val i = item(); s.insert(i); s.replaceEnvelope(i.digest, i.envelope.withHopCount(5))
                assertEquals(5, s.get(i.digest)!!.envelope.hopCount); assertEquals(8, s.get(i.digest)!!.copies)
            },
            "eviction order" to { s ->
                val heavy = Identity.create(crypto); val light = Identity.create(crypto)
                val lightOld = item(light, t); val h1 = item(heavy, t + 1); val h2 = item(heavy, t + 2)
                listOf(item(at = t - 9, mine = true), item(at = t - 8, forMe = true), lightOld, h1, h2).forEach(s::insert)
                assertEquals(h1.digest, s.evictionCandidate()); s.delete(h1.digest)
                assertEquals(lightOld.digest, s.evictionCandidate()); s.delete(lightOld.digest); s.delete(h2.digest)
                assertNull(s.evictionCandidate())
            },
            "waiting for me" to { s ->
                val i = item(forMe = true); s.insert(i)
                assertEquals(listOf(i.digest), s.waitingForMe().map { it.digest })
                assertEquals(0, s.carriedForOthers(t)); s.markOpened(i.digest); assertEquals(0, s.carriedForOthers(t))
                assertTrue(s.get(i.digest)!!.opened); assertEquals(i.digest, s.evictionCandidate()); s.insert(item()); assertEquals(1, s.carriedForOthers(t))
                assertTrue(s.waitingForMe().isEmpty()); assertNotNull(s.get(i.digest))
            },
            "tag keys and encounters" to { s ->
                s.replaceTagKeys(listOf(TagKey("b", ByteArray(32), you.public), TagKey("a", ByteArray(32), me.public)))
                assertEquals(listOf("a", "b"), s.tagKeys().map { it.contactId })
                s.encounterStarted("p", 10); s.encounterEnded("p", 20); s.encounterStarted("p", 30)
                assertEquals(listOf(Encounter("p", 10, 20), Encounter("p", 30, null)), s.encounters(0))
                assertEquals(1, s.purgeEncounters(30))
            },
        )
        return listOf("memory" to { MemoryRelayStore() }, "sqlite" to { SqliteRelayStore() }).flatMap { (kind, make) ->
            checks.map { (name, check) -> DynamicTest.dynamicTest("$kind: $name") { check(make()) } }
        }
    }

    private fun message(id: Id16, body: String = "hi", at: Long = t) =
        StoredMessage(id, "you", Direction.IN, body, at, t + 1000, DeliveryStatus.DELIVERED, 2)

    @Test fun `private store keeps messages unique and lists conversations`() {
        val s = SqlitePrivateStore()
        s.upsertContact(Contact("you", "You", you.public, ContactState.UNVERIFIED, t))
        val id = Id16(ByteArray(16))
        assertTrue(s.insertMessage(message(id)))
        assertFalse(s.insertMessage(message(id, "different text, same ID")))
        s.insertMessage(message(Id16(ByteArray(16) { 1 }), "தமிழ்", t + 5))
        assertEquals(listOf("hi", "தமிழ்"), s.messages("you").map { it.text })
        assertEquals("தமிழ்", s.conversations().single().lastText)
        s.upsertContact(Contact("you", "New name", you.public, ContactState.VERIFIED, t))
        assertEquals(2, s.messages("you").size, "updating a contact keeps the chat")
    }

    @Test fun `security log cannot be edited or deleted`() {
        val s = SqlitePrivateStore()
        s.appendSecurityEvent(SecurityEvent(t, SecurityEventType.UNLOCK_FAILED, null))
        assertThrows(SQLException::class.java) { s.db.update("DELETE FROM security_events") }
        assertThrows(SQLException::class.java) { s.db.update("UPDATE security_events SET at = 0") }
        assertEquals(1, s.securityEvents().size)
    }

    @Test fun `migrations run once, in order, and a failed one changes nothing`(@TempDir dir: Path) {
        val file = dir.resolve("m.db").toString()
        val v1 = listOf("CREATE TABLE a (x INTEGER)", "INSERT INTO a VALUES (1)")
        Sqlite(file, listOf(v1)).close()
        assertThrows(SQLException::class.java) { Sqlite(file, listOf(v1, listOf("ALTER TABLE a ADD COLUMN y INTEGER", "NOT SQL"))) }
        Sqlite(file, listOf(v1, listOf("ALTER TABLE a ADD COLUMN y INTEGER DEFAULT 5"))).use { db ->
            assertEquals(listOf(1 to 5), db.query("SELECT x, y FROM a") { it.getInt(1) to it.getInt(2) })
        }
        assertThrows(IllegalStateException::class.java) { Sqlite(file, listOf(v1)) }
    }

    @Test fun `expiry and message lookups use indices`() {
        val relay = SqliteRelayStore().db
        val private = SqlitePrivateStore().db
        fun plan(db: Sqlite, sql: String) = db.query("EXPLAIN QUERY PLAN $sql") { it.getString("detail") }.joinToString()
        assertTrue("USING INDEX" in plan(relay, "DELETE FROM relay_store WHERE expires_at <= 1"))
        assertTrue("USING INDEX" in plan(relay, "DELETE FROM seen_ids WHERE expires_at <= 1"))
        assertTrue("USING INDEX" in plan(private, "SELECT * FROM messages WHERE contact_id = 'a' ORDER BY sent_at"))
    }
}
