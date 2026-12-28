package veha.jvm

import org.sqlite.mc.SQLiteMCSqlCipherConfig
import veha.core.*
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** Runs the shared SQL through JDBC. Files are SQLCipher-encrypted when [key] is given; without it they are plain, for tests only. */
class Sqlite(path: String = ":memory:", migrations: List<List<String>>, key: ByteArray? = null) : AutoCloseable {
    val connection: Connection = DriverManager.getConnection("jdbc:sqlite:$path", key?.let {
        require(it.size == 32)
        // The key is already random, so the raw form skips password stretching, as on the phone.
        SQLiteMCSqlCipherConfig.getV4Defaults().withRawUnsaltedKey(it).build().toProperties()
    } ?: java.util.Properties())
    private val statements = HashMap<String, Pair<PreparedStatement, List<String>>>()

    init {
        // Close on failure too. A file left open cannot be deleted or replaced on Windows.
        try {
            connection.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
            migrate(migrations)
        } catch (e: Throwable) {
            connection.close()
            throw e
        }
    }

    private fun migrate(migrations: List<List<String>>) {
        val from = connection.createStatement().use { s -> s.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) } }
        check(from <= migrations.size) { "database is newer than this app" }
        for (version in from until migrations.size) transaction {
            connection.createStatement().use { s ->
                migrations[version].forEach(s::execute)
                s.execute("PRAGMA user_version = ${version + 1}")
            }
        }
    }

    fun <T> transaction(block: () -> T): T {
        if (!connection.autoCommit) return block()
        connection.autoCommit = false
        try {
            return block().also { connection.commit() }
        } catch (e: Throwable) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    fun update(sql: String, vararg args: Pair<String, Any?>): Int = bind(sql, args).executeUpdate()

    fun <T> query(sql: String, vararg args: Pair<String, Any?>, map: (ResultSet) -> T): List<T> =
        bind(sql, args).executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }

    private fun bind(sql: String, args: Array<out Pair<String, Any?>>): PreparedStatement {
        val (statement, names) = statements.getOrPut(sql) {
            val names = PARAM.findAll(sql).map { it.groupValues[1] }.toList()
            connection.prepareStatement(PARAM.replace(sql, "?")) to names
        }
        val values = args.toMap()
        require(values.keys == names.toSet()) { "parameters do not match the query" }
        names.forEachIndexed { i, name -> statement.setObject(i + 1, values[name]) }
        return statement
    }

    override fun close() = connection.close()

    private companion object { val PARAM = Regex(":([a-zA-Z]+)") }
}

class SqliteRelayStore(path: String = ":memory:", key: ByteArray? = null) : RelayStore, AutoCloseable {
    val db = Sqlite(path, listOf(RelaySql.SCHEMA), key)

    override fun insert(item: Carried) {
        val e = item.envelope
        db.update(
            RelaySql.INSERT, "digest" to item.digest.bytes, "messageId" to e.id.bytes, "relayPk" to e.relayPk,
            "envelope" to e.encode(), "size" to item.size, "receivedAt" to item.receivedAt, "expiresAt" to e.expiresAt,
            "mine" to item.mine.int, "forMe" to if (item.opened) 2 else item.forMe.int, "copies" to item.copies, "handoffs" to item.handoffs,
        )
    }
    override fun get(digest: Id16) = db.query(RelaySql.GET, "digest" to digest.bytes, map = ::carried).firstOrNull()
    override fun offerable(now: Long) = db.query(RelaySql.OFFERABLE, "now" to now, map = ::carried)
    override fun waitingForMe() = db.query(RelaySql.WAITING, map = ::carried)
    override fun markOpened(digest: Id16) { db.update(RelaySql.MARK_OPENED, "digest" to digest.bytes) }
    override fun replaceEnvelope(digest: Id16, envelope: Envelope) {
        db.update(RelaySql.REPLACE_ENVELOPE, "digest" to digest.bytes, "envelope" to envelope.encode())
    }
    override fun recordHandoff(digest: Id16, copiesGiven: Int) {
        db.update(RelaySql.HANDOFF, "digest" to digest.bytes, "given" to copiesGiven)
    }
    override fun handoffs(messageId: Id16) = db.query(RelaySql.HANDOFFS, "messageId" to messageId.bytes) { it.getInt(1) }.first()
    override fun deleteMine(messageId: Id16) { db.update(RelaySql.DELETE_MINE, "messageId" to messageId.bytes) }
    override fun delete(digest: Id16) { db.update(RelaySql.DELETE, "digest" to digest.bytes) }
    override fun totalBytes() = db.query(RelaySql.TOTAL_BYTES) { it.getLong(1) }.first()
    override fun carriedForOthers(now: Long) = db.query(RelaySql.CARRIED, "now" to now) { it.getInt(1) }.first()
    override fun evictionCandidate() = db.query(RelaySql.EVICTION_CANDIDATE) { Id16(it.getBytes(1)) }.firstOrNull()

    override fun markSeen(digest: Id16, expiresAt: Long) {
        db.update(RelaySql.MARK_SEEN, "digest" to digest.bytes, "expiresAt" to expiresAt)
    }
    override fun hasSeen(digest: Id16) = db.query(RelaySql.HAS_SEEN, "digest" to digest.bytes) { it.getInt(1) }.first() > 0
    override fun purgeExpired(now: Long): Int = db.transaction {
        db.update(RelaySql.PURGE_SEEN, "now" to now)
        db.update(RelaySql.PURGE_STORE, "now" to now)
    }

    override fun replaceTagKeys(keys: List<TagKey>) = db.transaction {
        db.update(RelaySql.CLEAR_TAG_KEYS)
        keys.forEach {
            db.update(RelaySql.INSERT_TAG_KEY, "contactId" to it.contactId, "tagKey" to it.key,
                "signPk" to it.sender.signPk, "boxPk" to it.sender.boxPk)
        }
    }
    override fun tagKeys() = db.query(RelaySql.TAG_KEYS) {
        TagKey(it.getString("contact_id"), it.getBytes("tag_key"), PublicIdentity(it.getBytes("sign_pk"), it.getBytes("box_pk")))
    }

    override fun encounterStarted(peerAlias: String, at: Long) { db.update(RelaySql.ENCOUNTER_START, "alias" to peerAlias, "at" to at) }
    override fun encounterEnded(peerAlias: String, at: Long) { db.update(RelaySql.ENCOUNTER_END, "alias" to peerAlias, "at" to at) }
    override fun encounters(since: Long) = db.query(RelaySql.ENCOUNTERS, "since" to since) {
        Encounter(it.getString("peer_alias"), it.getLong("started_at"), it.getLong("ended_at").takeUnless { _ -> it.wasNull() })
    }
    override fun purgeEncounters(before: Long) = db.update(RelaySql.PURGE_ENCOUNTERS, "before" to before)
    override fun close() = db.close()

    private fun carried(r: ResultSet) = Carried(
        Id16(r.getBytes("digest")), checkNotNull(Envelope.decode(r.getBytes("envelope"))), r.getLong("received_at"),
        r.getInt("mine") == 1, r.getInt("for_me") == 1, r.getInt("copies"), r.getInt("handoffs"), r.getInt("size"), r.getInt("for_me") == 2,
    )
}

class SqlitePrivateStore(path: String = ":memory:", key: ByteArray? = null) : PrivateStore, AutoCloseable {
    val db = Sqlite(path, listOf(PrivateSql.SCHEMA), key)

    override fun <T> transaction(block: () -> T) = db.transaction(block)
    override fun saveIdentity(secret: ByteArray, createdAt: Long) {
        db.update(PrivateSql.SAVE_IDENTITY, "secret" to secret, "createdAt" to createdAt)
    }
    override fun loadIdentity() = db.query(PrivateSql.LOAD_IDENTITY) { it.getBytes(1) }.firstOrNull()

    override fun upsertContact(contact: Contact) {
        db.update(PrivateSql.UPSERT_CONTACT, "id" to contact.id, "name" to contact.name,
            "signPk" to contact.identity.signPk, "boxPk" to contact.identity.boxPk,
            "state" to contact.state.name, "addedAt" to contact.addedAt)
    }
    override fun contact(id: String) = db.query(PrivateSql.CONTACT, "id" to id, map = ::contact).firstOrNull()
    override fun contacts() = db.query(PrivateSql.CONTACTS, map = ::contact)

    override fun insertMessage(message: StoredMessage): Boolean = db.transaction {
        val added = db.update(PrivateSql.INSERT_MESSAGE, "contactId" to message.contactId, "messageId" to message.id.bytes,
            "direction" to message.direction.name, "body" to message.text, "sentAt" to message.sentAt,
            "expiresAt" to message.expiresAt, "status" to message.status.name, "hops" to message.hops) == 1
        if (added) db.update(PrivateSql.TOUCH_CONVERSATION, "contactId" to message.contactId, "at" to message.sentAt)
        added
    }
    override fun message(contactId: String, id: Id16) =
        db.query(PrivateSql.MESSAGE, "contactId" to contactId, "messageId" to id.bytes, map = ::message).firstOrNull()
    override fun messages(contactId: String) = db.query(PrivateSql.MESSAGES, "contactId" to contactId, map = ::message)
    override fun conversations() = db.query(PrivateSql.CONVERSATIONS) {
        Conversation(it.getString(1), it.getString(2), it.getString(4), it.getLong(3),
            DeliveryStatus.valueOf(it.getString(5)), Direction.valueOf(it.getString(6)), it.getInt(7))
    }
    override fun undelivered() = db.query(PrivateSql.UNDELIVERED, map = ::message)
    override fun updateStatus(contactId: String, id: Id16, status: DeliveryStatus, hops: Int) {
        db.update(PrivateSql.UPDATE_STATUS, "contactId" to contactId, "messageId" to id.bytes, "status" to status.name, "hops" to hops)
    }

    override fun recordReceipt(contactId: String, messageId: Id16, direction: Direction, hops: Int, at: Long) =
        db.update(PrivateSql.RECORD_RECEIPT, "contactId" to contactId, "messageId" to messageId.bytes,
            "direction" to direction.name, "hops" to hops, "at" to at) == 1
    override fun hasReceipt(contactId: String, messageId: Id16, direction: Direction) =
        db.query(PrivateSql.HAS_RECEIPT, "contactId" to contactId, "messageId" to messageId.bytes,
            "direction" to direction.name) { it.getInt(1) }.first() > 0

    override fun appendSecurityEvent(event: SecurityEvent) {
        db.update(PrivateSql.APPEND_EVENT, "at" to event.at, "type" to event.type.name, "contactId" to event.contactId)
    }
    override fun securityEvents() = db.query(PrivateSql.EVENTS) {
        SecurityEvent(it.getLong("at"), SecurityEventType.valueOf(it.getString("type")), it.getString("contact_id"))
    }
    override fun close() = db.close()

    private fun contact(r: ResultSet) = Contact(r.getString("id"), r.getString("name"),
        PublicIdentity(r.getBytes("sign_pk"), r.getBytes("box_pk")), ContactState.valueOf(r.getString("state")), r.getLong("added_at"))
    private fun message(r: ResultSet) = StoredMessage(Id16(r.getBytes("message_id")), r.getString("contact_id"),
        Direction.valueOf(r.getString("direction")), r.getString("body"), r.getLong("sent_at"), r.getLong("expires_at"),
        DeliveryStatus.valueOf(r.getString("status")), r.getInt("hops"))
}

private val Boolean.int get() = if (this) 1 else 0
