package com.vishnu.veha

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.vishnu.veha.data.PrivateDatabase
import com.vishnu.veha.data.RoomPrivateStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import veha.core.*
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The real app engine, Keystore and encrypted databases talking to a second person, "Meera",
 * who runs in memory. Only the radio is replaced. Needs a fresh install.
 */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine = (context.applicationContext as VehaApp).engine
    private val crypto = Crypto(LazySodiumAndroid(SodiumAndroid()))
    private val identity = Identity.create(crypto)
    private val store = RoomPrivateStore(Room.inMemoryDatabaseBuilder(context, PrivateDatabase::class.java).build())
    private val meera = VehaNode(MemoryRelayStore(), crypto, NodeConfig(), System::currentTimeMillis)
    private val vault = Vault(identity, store)
    private val toMeera = ConcurrentLinkedQueue<ByteArray>()

    private fun answer(frames: List<Outbound>) = frames.forEach { engine.received("meera", it.bytes) }
    private suspend fun settle() = repeat(12) { delay(60); while (true) answer(meera.onFrame("me", toMeera.poll() ?: break)) }
    private suspend fun until(what: String, check: suspend () -> Boolean) { repeat(100) { if (check()) return; delay(50) }; fail(what) }

    @Test fun twoPeopleTalkIncludingWhileLocked() = runBlocking {
        until("engine loads") { engine.stage.value != Stage.LOADING }
        assumeTrue("needs a fresh install", engine.stage.value == Stage.SETUP)
        engine.transmit = { frames -> frames.forEach { toMeera += it.bytes } }
        engine.createIdentity("Vishnu", "482915")
        meera.unlock(vault)

        val added = engine.scan(ContactCard.encode(crypto, identity, "Meera")) as ScanResult.Added
        val book = ContactBook(crypto, vault, System::currentTimeMillis)
        val me = (book.scan(engine.myCard()) as ScanResult.Added).contact
        meera.refreshContacts()
        assertEquals("both phones show the same number", book.safetyNumber(me.id), engine.verification(added.contact.id).safetyNumber)
        engine.markVerified(added.contact.id)

        engine.send(added.contact.id, "Are you near the bus stand?")
        assertEquals(DeliveryStatus.QUEUED, engine.messages(added.contact.id).single().status)
        engine.peerConnected("meera"); answer(meera.onConnected("me")); settle()
        assertEquals("Are you near the bus stand?", store.messages(me.id).single().text)
        assertEquals(DeliveryStatus.DELIVERED, engine.messages(added.contact.id).single().status)

        answer(meera.send(me.id, "ஆமா, கிழக்கு வாசலில் இருக்கேன்").second); settle()
        engine.lock()
        assertTrue("locked shows nothing", engine.messages(added.contact.id).isEmpty())
        answer(meera.send(me.id, "Come soon, it is about to rain").second); settle()
        assertTrue(engine.unlock("482916") is UnlockResult.Wrong)
        assertTrue(engine.unlock("482915") is UnlockResult.Opened); settle()
        val texts = engine.messages(added.contact.id).map { it.text }
        assertEquals(listOf("Are you near the bus stand?", "ஆமா, கிழக்கு வாசலில் இருக்கேன்", "Come soon, it is about to rain"), texts)
        assertTrue("Meera got both receipts", store.undelivered().isEmpty())

        engine.send(added.contact.id, "Two minutes away"); settle()
        assertEquals(DeliveryStatus.DELIVERED, engine.messages(added.contact.id).last().status)
        val file = engine.export("correct horse battery")
        val other = RoomPrivateStore(Room.inMemoryDatabaseBuilder(context, PrivateDatabase::class.java).build())
        assertEquals(ImportResult.Done(1, 4), Backup(crypto).import(other, file, "correct horse battery", 1))
        // Left behind on purpose, waiting for a phone, so the chat can be looked at afterwards.
        engine.peerGone("meera"); settle()
        engine.send(added.contact.id, "Reached. I am at the east gate now")
        assertEquals(DeliveryStatus.QUEUED, engine.messages(added.contact.id).last().status)
    }
}
