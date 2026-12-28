package veha.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import veha.jvm.SqlitePrivateStore

class VaultTest {
    private class Memory : Blob {
        var data: ByteArray? = null
        override fun read() = data
        override fun write(bytes: ByteArray) { data = bytes }
        override fun delete() { data = null }
    }
    private val vaultFile = Memory()
    private val attemptsFile = Memory()
    private var boot = 1
    private var elapsed = 1_000L
    private var policy = LockoutPolicy()
    private fun device(key: Byte = 1) = DeviceSecret { crypto.hash(32, it, ByteArray(32) { key }) }
    private fun vault(device: DeviceSecret = device()) =
        PinVault(crypto, device, vaultFile, attemptsFile, { Uptime(boot, elapsed, 9_000 + elapsed) }, { policy }, 1, 8 * 1024 * 1024)

    @Test fun `right PIN opens, wrong PIN does not, and failures are reported at the next unlock`() {
        val key = vault().create("482915")
        assertEquals(UnlockResult.Wrong(1, 0), vault().unlock("482916"))
        val opened = vault().unlock("482915") as UnlockResult.Opened
        assertArrayEquals(key, opened.key)
        assertEquals(listOf(10_000L), opened.failedAt)
        assertTrue((vault().unlock("482915") as UnlockResult.Opened).failedAt.isEmpty())
    }

    @Test fun `files copied to another device cannot be opened even with the right PIN`() {
        vault().create("482915")
        assertInstanceOf(UnlockResult.Wrong::class.java, vault(device(2)).unlock("482915"))
    }

    @Test fun `back-off blocks even the right PIN, and a restart does not shorten it`() {
        vault().create("482915")
        repeat(5) { vault().unlock("000001") }
        assertEquals(UnlockResult.Wait(30_000), vault().unlock("482915"))
        elapsed += 29_000
        assertEquals(UnlockResult.Wait(1_000), vault().unlock("482915"))
        boot = 2; elapsed = 500
        assertEquals(UnlockResult.Wait(30_000), vault().unlock("482915"))
        elapsed += 30_000
        assertInstanceOf(UnlockResult.Opened::class.java, vault().unlock("482915"))
    }

    @Test fun `deleting the attempt counter does not give free guesses`() {
        vault().create("482915")
        attemptsFile.delete()
        assertInstanceOf(UnlockResult.Wait::class.java, vault().unlock("482915"))
    }

    @Test fun `an attempt is counted before it is checked`() {
        vault().create("482915")
        assertThrows(IllegalStateException::class.java) { vault { error("app killed here") }.unlock("000001") }
        assertEquals(UnlockResult.Wrong(2, 0), vault().unlock("000001"))
    }

    @Test fun `wipe happens only when turned on`() {
        vault().create("482915")
        policy = LockoutPolicy(wipeAfter = 5)
        repeat(4) { assertInstanceOf(UnlockResult.Wrong::class.java, vault().unlock("000001")) }
        assertEquals(UnlockResult.Wipe, vault().unlock("000001"))
    }

    @Test fun `changing the PIN keeps the same key`() {
        val key = vault().create("482915")
        vault().changePin(key, "730264")
        assertInstanceOf(UnlockResult.Wrong::class.java, vault().unlock("482915"))
        assertArrayEquals(key, (vault().unlock("730264") as UnlockResult.Opened).key)
    }

    @Test fun `easy PINs are refused`() {
        listOf("111111", "123456", "987654", "12345", "12345a", "").forEach { assertNotNull(PinRules.problem(it), it) }
        assertNull(PinRules.problem("482915"))
    }
}

class BackupTest {
    private val backup = Backup(crypto, 1, 8 * 1024 * 1024)
    private val me = Identity.create(crypto)
    private val ann = Identity.create(crypto)
    private fun filled() = SqlitePrivateStore().apply {
        saveIdentity(me.secretBytes(), 1)
        upsertContact(Contact("a", "அம்மா", ann.public, ContactState.VERIFIED, 2))
        insertMessage(StoredMessage(Id16(ByteArray(16)), "a", Direction.IN, "சாப்பிட்டியா?", 3, 4, DeliveryStatus.DELIVERED, 2))
        appendSecurityEvent(SecurityEvent(5, SecurityEventType.CONTACT_VERIFIED, "a"))
    }

    @Test fun `everything comes back, and both sides are logged`() {
        val file = backup.export(filled(), "correct horse battery", 10)
        val fresh = SqlitePrivateStore()
        assertEquals(ImportResult.Done(1, 1), backup.import(fresh, file, "correct horse battery", 20))
        assertEquals(me.public, Identity.fromSecretBytes(fresh.loadIdentity()!!).public)
        assertEquals("சாப்பிட்டியா?", fresh.messages("a").single().text)
        assertEquals(ContactState.VERIFIED, fresh.contact("a")!!.state)
        assertEquals(listOf(SecurityEventType.CONTACT_VERIFIED, SecurityEventType.DATA_EXPORTED, SecurityEventType.DATA_IMPORTED),
            fresh.securityEvents().map { it.type })
    }

    @Test fun `wrong passphrase, damage, and hostile headers are refused without changes`() {
        val file = backup.export(filled(), "correct horse battery", 10)
        val fresh = SqlitePrivateStore()
        assertEquals(ImportResult.WrongPassphraseOrDamaged, backup.import(fresh, file, "correct horse batterz", 20))
        for (i in listOf(0, 9, 20, 40, file.size - 1)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 64).toByte() }
            assertEquals(ImportResult.WrongPassphraseOrDamaged, backup.import(fresh, bad, "correct horse battery", 20), "byte $i")
        }
        assertEquals(ImportResult.WrongPassphraseOrDamaged, backup.import(fresh, ByteArray(3), "correct horse battery", 20))
        assertNull(fresh.loadIdentity())
        assertEquals(ImportResult.NotEmpty, backup.import(filled(), file, "correct horse battery", 20))
        assertThrows(IllegalArgumentException::class.java) { backup.export(filled(), "short", 1) }
    }

    @Test fun `names and messages are not readable in the file`() {
        val file = backup.export(filled(), "correct horse battery", 10).toString(Charsets.UTF_8)
        assertFalse(file.contains("சாப்பிட்டியா") || file.contains("அம்மா"))
    }
}

class DutyCycleTest {
    private val modes = PowerMode.entries
    private val plans = modes.flatMap { m -> listOf(true, false).flatMap { w -> listOf(null, 5_000L, 3_600_000L).map { DutyCycle.plan(m, false, w, it) } } }.distinct()

    @Test fun `it searches more when there is a reason to`() {
        fun share(m: PowerMode, waiting: Boolean, since: Long?) = DutyCycle.plan(m, false, waiting, since).let { it.activeMs.toDouble() / it.periodMs }
        assertTrue(share(PowerMode.BALANCED, true, 1_000) > share(PowerMode.BALANCED, true, null))
        assertTrue(share(PowerMode.BALANCED, true, null) > share(PowerMode.BALANCED, false, null))
        assertTrue(share(PowerMode.SAVER, false, null) < share(PowerMode.BALANCED, false, null))
        assertTrue(DutyCycle.plan(PowerMode.SAVER, true, false, null).alwaysOn)
    }

    @Test fun `any two phones have a shared window, even with clocks 10 seconds apart`() {
        for (a in plans) for (b in plans) {
            val shared = (0 until 2 * maxOf(a.periodMs, b.periodMs) step 1_000).count { a.isActive(it) && b.isActive(it + 10_000) }
            assertTrue(shared >= 15, "$a $b shared $shared s")
        }
    }

    @Test fun `the wait always ends at a change`() {
        for (p in plans.filter { !it.alwaysOn }) for (t in 0 until p.periodMs step 7_000) {
            assertNotEquals(p.isActive(t), p.isActive(t + p.msUntilChange(t)))
        }
    }
}
