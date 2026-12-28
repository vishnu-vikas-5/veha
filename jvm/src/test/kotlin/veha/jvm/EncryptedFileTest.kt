package veha.jvm

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import veha.core.*
import java.nio.file.Path
import java.sql.SQLException
import kotlin.io.path.readBytes

class EncryptedFileTest {
    @Test fun `nothing in the file is readable, and a wrong key fails`(@TempDir dir: Path) {
        val file = dir.resolve("private.db")
        val key = JvmCrypto.crypto.randomBytes(32)
        val contact = Contact("a", "FindableName", PublicIdentity(ByteArray(32), ByteArray(32)), ContactState.VERIFIED, 1)
        fun open(k: ByteArray?) = SqlitePrivateStore(file.toString(), k)
        open(key).use { s ->
            s.upsertContact(contact)
            repeat(200) { n -> s.insertMessage(StoredMessage(Id16(ByteArray(16) { n.toByte() }), "a", Direction.IN, "FindableText $n", n.toLong(), 2, DeliveryStatus.DELIVERED, 1)) }
            for (f in dir.toFile().listFiles()!!) assertHidden(f.readBytes())
        }
        assertHidden(file.readBytes())
        assertThrows(SQLException::class.java) { open(null).use { it.contacts() } }
        assertThrows(SQLException::class.java) { open(JvmCrypto.crypto.randomBytes(32)).use { it.contacts() } }
        open(key).use { assertEquals(200, it.messages("a").size) }
    }
    private fun assertHidden(bytes: ByteArray) {
        val raw = bytes.toString(Charsets.ISO_8859_1)
        for (word in listOf("SQLite format 3", "Findable", "CREATE TABLE")) assertFalse(raw.contains(word), word)
    }
}
