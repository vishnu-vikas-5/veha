package com.vishnu.veha.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import veha.core.*

@Entity(tableName = "identity")
class IdentityRow(@PrimaryKey val id: Int, val secret: ByteArray, @ColumnInfo("created_at") val createdAt: Long)

@Entity(tableName = "contacts")
class ContactRow(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo("sign_pk") val signPk: ByteArray,
    @ColumnInfo("box_pk") val boxPk: ByteArray,
    val state: String,
    @ColumnInfo("added_at") val addedAt: Long,
)

@Entity(
    tableName = "conversations", indices = [Index("last_at")],
    foreignKeys = [ForeignKey(ContactRow::class, ["id"], ["contact_id"], onDelete = ForeignKey.CASCADE)],
)
class ConversationRow(@PrimaryKey @ColumnInfo("contact_id") val contactId: String, @ColumnInfo("last_at") val lastAt: Long)

@Entity(
    tableName = "messages", primaryKeys = ["contact_id", "message_id"],
    indices = [Index("contact_id", "sent_at", name = "index_messages_contact_sent"), Index("direction", "status", name = "index_messages_direction_status")],
    foreignKeys = [ForeignKey(ContactRow::class, ["id"], ["contact_id"], onDelete = ForeignKey.CASCADE)],
)
class MessageRow(
    @ColumnInfo("contact_id") val contactId: String,
    @ColumnInfo("message_id") val messageId: ByteArray,
    val direction: String,
    val body: String,
    @ColumnInfo("sent_at") val sentAt: Long,
    @ColumnInfo("expires_at") val expiresAt: Long,
    val status: String,
    val hops: Int,
)

@Entity(tableName = "receipts", primaryKeys = ["contact_id", "message_id", "direction"])
class ReceiptRow(
    @ColumnInfo("contact_id") val contactId: String,
    @ColumnInfo("message_id") val messageId: ByteArray,
    val direction: String,
    val hops: Int,
    val at: Long,
)

@Entity(tableName = "security_events")
class SecurityEventRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val at: Long,
    val type: String,
    @ColumnInfo("contact_id") val contactId: String?,
)

class ConversationView(
    @ColumnInfo("contact_id") val contactId: String,
    val name: String,
    @ColumnInfo("last_at") val lastAt: Long,
    val body: String,
    val status: String,
    val direction: String,
    val hops: Int,
)

@Dao
interface PrivateDao {
    @Query(PrivateSql.SAVE_IDENTITY) fun saveIdentity(secret: ByteArray, createdAt: Long)
    @Query(PrivateSql.LOAD_IDENTITY) fun loadIdentity(): ByteArray?
    @Query(PrivateSql.UPSERT_CONTACT) fun upsertContact(id: String, name: String, signPk: ByteArray, boxPk: ByteArray, state: String, addedAt: Long)
    @Query(PrivateSql.CONTACT) fun contact(id: String): ContactRow?
    @Query(PrivateSql.CONTACTS) fun contacts(): List<ContactRow>
    @Query(PrivateSql.INSERT_MESSAGE) fun insertMessage(contactId: String, messageId: ByteArray, direction: String, body: String,
        sentAt: Long, expiresAt: Long, status: String, hops: Int)
    @Query(PrivateSql.TOUCH_CONVERSATION) fun touchConversation(contactId: String, at: Long)
    @Query(PrivateSql.MESSAGE) fun message(contactId: String, messageId: ByteArray): MessageRow?
    @Query(PrivateSql.MESSAGES) fun messages(contactId: String): List<MessageRow>
    @Query(PrivateSql.CONVERSATIONS) fun conversations(): List<ConversationView>
    @Query(PrivateSql.UNDELIVERED) fun undelivered(): List<MessageRow>
    @Query(PrivateSql.UPDATE_STATUS) fun updateStatus(contactId: String, messageId: ByteArray, status: String, hops: Int)
    @Query(PrivateSql.RECORD_RECEIPT) fun recordReceipt(contactId: String, messageId: ByteArray, direction: String, hops: Int, at: Long)
    @Query(PrivateSql.HAS_RECEIPT) fun hasReceipt(contactId: String, messageId: ByteArray, direction: String): Int
    @Query(PrivateSql.APPEND_EVENT) fun appendEvent(at: Long, type: String, contactId: String?)
    @Query(PrivateSql.EVENTS) fun events(): List<SecurityEventRow>
}

/** Opened only after authentication. */
@Database(
    entities = [IdentityRow::class, ContactRow::class, ConversationRow::class, MessageRow::class, ReceiptRow::class, SecurityEventRow::class],
    version = 1,
)
abstract class PrivateDatabase : RoomDatabase() {
    abstract fun dao(): PrivateDao

    companion object {
        /** Room cannot declare triggers, so the shared ones are added when the file is created. */
        val appendOnlyLog = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) =
                PrivateSql.SCHEMA.filter { it.startsWith("CREATE TRIGGER") }.forEach(db::execSQL)
        }
    }
}

class RoomPrivateStore(private val db: PrivateDatabase) : PrivateStore {
    private val dao = db.dao()

    override fun <T> transaction(block: () -> T): T = db.runInTransaction(java.util.concurrent.Callable { block() })
    override fun saveIdentity(secret: ByteArray, createdAt: Long) = dao.saveIdentity(secret, createdAt)
    override fun loadIdentity() = dao.loadIdentity()
    override fun upsertContact(contact: Contact) = dao.upsertContact(contact.id, contact.name, contact.identity.signPk,
        contact.identity.boxPk, contact.state.name, contact.addedAt)
    override fun contact(id: String) = dao.contact(id)?.contact()
    override fun contacts() = dao.contacts().map { it.contact() }

    override fun insertMessage(message: StoredMessage): Boolean = transaction {
        if (dao.message(message.contactId, message.id.bytes) != null) return@transaction false
        dao.insertMessage(message.contactId, message.id.bytes, message.direction.name, message.text, message.sentAt,
            message.expiresAt, message.status.name, message.hops)
        dao.touchConversation(message.contactId, message.sentAt)
        true
    }
    override fun message(contactId: String, id: Id16) = dao.message(contactId, id.bytes)?.message()
    override fun messages(contactId: String) = dao.messages(contactId).map { it.message() }
    override fun conversations() = dao.conversations().map {
        Conversation(it.contactId, it.name, it.body, it.lastAt, DeliveryStatus.valueOf(it.status), Direction.valueOf(it.direction), it.hops)
    }
    override fun undelivered() = dao.undelivered().map { it.message() }
    override fun updateStatus(contactId: String, id: Id16, status: DeliveryStatus, hops: Int) =
        dao.updateStatus(contactId, id.bytes, status.name, hops)

    override fun recordReceipt(contactId: String, messageId: Id16, direction: Direction, hops: Int, at: Long): Boolean = transaction {
        if (hasReceipt(contactId, messageId, direction)) return@transaction false
        dao.recordReceipt(contactId, messageId.bytes, direction.name, hops, at)
        true
    }
    override fun hasReceipt(contactId: String, messageId: Id16, direction: Direction) =
        dao.hasReceipt(contactId, messageId.bytes, direction.name) > 0

    override fun appendSecurityEvent(event: SecurityEvent) = dao.appendEvent(event.at, event.type.name, event.contactId)
    override fun securityEvents() = dao.events().map { SecurityEvent(it.at, SecurityEventType.valueOf(it.type), it.contactId) }

    private fun ContactRow.contact() = Contact(id, name, PublicIdentity(signPk, boxPk), ContactState.valueOf(state), addedAt)
    private fun MessageRow.message() = StoredMessage(Id16(messageId), contactId, Direction.valueOf(direction), body, sentAt,
        expiresAt, DeliveryStatus.valueOf(status), hops)
}
