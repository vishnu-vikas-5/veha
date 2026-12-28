package com.vishnu.veha

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.vishnu.veha.data.Databases
import com.vishnu.veha.data.RoomPrivateStore
import com.vishnu.veha.data.RoomRelayStore
import com.vishnu.veha.security.DeviceKeys
import com.vishnu.veha.security.FileBlob
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import veha.core.*
import java.io.File

/** Needs a phone or emulator: ./gradlew :android:connectedDebugAndroidTest. It erases Veha's data there. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val crypto = Crypto(LazySodiumAndroid(SodiumAndroid()))
    private val folder = File(context.noBackupFilesDir, "test-keys").apply { mkdirs() }
    private fun blob(name: String) = FileBlob(File(folder, name))

    @Before @After fun clean() {
        context.deleteDatabase(Databases.PRIVATE); context.deleteDatabase(Databases.RELAY); folder.deleteRecursively(); folder.mkdirs()
    }

    @Test fun nothingIsReadableWithoutTheKey() {
        val key = crypto.randomBytes(32)
        val contact = Contact("a", "FindableName", PublicIdentity(ByteArray(32), ByteArray(32)), ContactState.VERIFIED, 1)
        Databases.openPrivate(context, key).let { db ->
            RoomPrivateStore(db).run {
                upsertContact(contact)
                assertTrue(insertMessage(StoredMessage(Id16(ByteArray(16)), "a", Direction.IN, "FindableText", 1, 2, DeliveryStatus.DELIVERED, 1)))
                assertFalse(insertMessage(StoredMessage(Id16(ByteArray(16)), "a", Direction.IN, "again", 1, 2, DeliveryStatus.DELIVERED, 1)))
                assertThrows(Exception::class.java) { db.openHelper.writableDatabase.execSQL("INSERT INTO security_events (at, type) VALUES (1, 'x')"); db.openHelper.writableDatabase.execSQL("DELETE FROM security_events") }
            }
            db.close()
        }
        val folder = context.getDatabasePath(Databases.PRIVATE).parentFile!!
        for (file in folder.listFiles()!!.filter { it.name.startsWith(Databases.PRIVATE) }) {
            val raw = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(raw.startsWith("SQLite format 3")); assertFalse(raw.contains("Findable")); assertFalse(raw.contains("CREATE TABLE"))
        }
        assertThrows(Exception::class.java) { Databases.openPrivate(context, crypto.randomBytes(32)).run { try { RoomPrivateStore(this).contacts() } finally { close() } } }
        assertEquals("FindableText", Databases.openPrivate(context, key).run { RoomPrivateStore(this).messages("a").single().text.also { close() } })
    }

    @Test fun keystoreBoundPinAndRelayKey() {
        val keys = DeviceKeys(context)
        val pins = PinVault(crypto, keys.pinSecret, blob("vault"), blob("attempts"), keys::uptime)
        val key = pins.create("482915")
        assertTrue(pins.unlock("482916") is UnlockResult.Wrong)
        assertArrayEquals(key, (pins.unlock("482915") as UnlockResult.Opened).key)
        val relay = keys.relayDatabaseKey(blob("relay")) { crypto.randomBytes(32) }
        assertArrayEquals(relay, DeviceKeys(context).relayDatabaseKey(blob("relay")) { error("must not make a new key") })
    }

    @Test fun twoNodesTalkThroughTheRealDatabase() {
        val db = Databases.openRelay(context, crypto.randomBytes(32))
        val store = RoomRelayStore(db)
        val a = Identity.create(crypto); val b = Identity.create(crypto)
        val e = Sealer(crypto).seal(a, b.public, Content.Text(1, "வணக்கம்"), Id16(crypto.randomBytes(16)), System.currentTimeMillis(), 3_600_000, 7)
        store.insert(Carried(e.digest(crypto), e, 1, true, false, 1, 0, e.encode().size))
        val back = store.get(e.digest(crypto))!!
        assertTrue(back.mine && back.envelope.signatureValid(crypto))
        assertEquals("வணக்கம்", (Sealer(crypto).open(b, a.public, back.envelope) as Content.Text).text)
        assertEquals(1, store.offerable(System.currentTimeMillis()).size); assertEquals(0, store.carriedForOthers(1))
        db.close()
    }
}
