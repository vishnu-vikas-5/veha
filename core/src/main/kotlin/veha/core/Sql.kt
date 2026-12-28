package veha.core

/**
 * The SQL for both databases. These are constants so that Room's @Query annotations on
 * Android and the JDBC stores used in tests run the same text.
 */
object RelaySql {
    // for_me: 0 not addressed to me, 1 waiting for an unlock, 2 read.
    val SCHEMA = listOf(
        """CREATE TABLE relay_store (
            digest BLOB NOT NULL PRIMARY KEY,
            message_id BLOB NOT NULL,
            relay_pk BLOB NOT NULL,
            envelope BLOB NOT NULL,
            size INTEGER NOT NULL,
            received_at INTEGER NOT NULL,
            expires_at INTEGER NOT NULL,
            mine INTEGER NOT NULL,
            for_me INTEGER NOT NULL,
            copies INTEGER NOT NULL,
            handoffs INTEGER NOT NULL)""",
        "CREATE INDEX index_relay_store_expires_at ON relay_store(expires_at)",
        "CREATE INDEX index_relay_store_message_id ON relay_store(message_id)",
        "CREATE INDEX index_relay_store_relay_pk ON relay_store(relay_pk)",
        "CREATE TABLE seen_ids (digest BLOB NOT NULL PRIMARY KEY, expires_at INTEGER NOT NULL)",
        "CREATE INDEX index_seen_ids_expires_at ON seen_ids(expires_at)",
        """CREATE TABLE tag_keys (
            contact_id TEXT NOT NULL PRIMARY KEY, tag_key BLOB NOT NULL,
            sign_pk BLOB NOT NULL, box_pk BLOB NOT NULL)""",
        """CREATE TABLE encounters (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, peer_alias TEXT NOT NULL,
            started_at INTEGER NOT NULL, ended_at INTEGER)""",
        "CREATE INDEX index_encounters_started_at ON encounters(started_at)",
    )

    const val INSERT = """INSERT OR IGNORE INTO relay_store
        (digest, message_id, relay_pk, envelope, size, received_at, expires_at, mine, for_me, copies, handoffs)
        VALUES (:digest, :messageId, :relayPk, :envelope, :size, :receivedAt, :expiresAt, :mine, :forMe, :copies, :handoffs)"""
    const val GET = "SELECT * FROM relay_store WHERE digest = :digest"
    const val OFFERABLE = "SELECT * FROM relay_store WHERE expires_at > :now ORDER BY received_at, rowid"
    const val WAITING = "SELECT * FROM relay_store WHERE for_me = 1 ORDER BY received_at, rowid"
    const val MARK_OPENED = "UPDATE relay_store SET for_me = 2 WHERE digest = :digest"
    const val REPLACE_ENVELOPE = "UPDATE relay_store SET envelope = :envelope WHERE digest = :digest"
    const val HANDOFF = "UPDATE relay_store SET handoffs = handoffs + 1, copies = MAX(1, copies - :given) WHERE digest = :digest"
    const val HANDOFFS = "SELECT COALESCE(MAX(handoffs), 0) FROM relay_store WHERE message_id = :messageId AND mine = 1"
    const val DELETE_MINE = "DELETE FROM relay_store WHERE message_id = :messageId AND mine = 1"
    const val DELETE = "DELETE FROM relay_store WHERE digest = :digest"
    const val TOTAL_BYTES = "SELECT COALESCE(SUM(size), 0) FROM relay_store"
    const val CARRIED = "SELECT COUNT(*) FROM relay_store WHERE mine = 0 AND for_me = 0 AND expires_at > :now"
    const val EVICTION_CANDIDATE = """SELECT digest FROM relay_store
        WHERE mine = 0 AND for_me <> 1 AND relay_pk = (
            SELECT relay_pk FROM relay_store WHERE mine = 0 AND for_me <> 1
            GROUP BY relay_pk ORDER BY SUM(size) DESC, MIN(received_at), MIN(rowid) LIMIT 1)
        ORDER BY received_at, rowid LIMIT 1"""
    const val MARK_SEEN = "INSERT OR IGNORE INTO seen_ids (digest, expires_at) VALUES (:digest, :expiresAt)"
    const val HAS_SEEN = "SELECT COUNT(*) FROM seen_ids WHERE digest = :digest"
    const val PURGE_STORE = "DELETE FROM relay_store WHERE expires_at <= :now"
    const val PURGE_SEEN = "DELETE FROM seen_ids WHERE expires_at <= :now"
    const val CLEAR_TAG_KEYS = "DELETE FROM tag_keys"
    const val INSERT_TAG_KEY = "INSERT INTO tag_keys (contact_id, tag_key, sign_pk, box_pk) VALUES (:contactId, :tagKey, :signPk, :boxPk)"
    const val TAG_KEYS = "SELECT * FROM tag_keys ORDER BY contact_id"
    const val ENCOUNTER_START = "INSERT INTO encounters (peer_alias, started_at, ended_at) VALUES (:alias, :at, NULL)"
    const val ENCOUNTER_END = "UPDATE encounters SET ended_at = :at WHERE peer_alias = :alias AND ended_at IS NULL"
    const val ENCOUNTERS = "SELECT * FROM encounters WHERE started_at >= :since ORDER BY started_at, id"
    const val PURGE_ENCOUNTERS = "DELETE FROM encounters WHERE started_at < :before"
}

object PrivateSql {
    val SCHEMA = listOf(
        "CREATE TABLE identity (id INTEGER NOT NULL PRIMARY KEY CHECK (id = 1), secret BLOB NOT NULL, created_at INTEGER NOT NULL)",
        """CREATE TABLE contacts (
            id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, sign_pk BLOB NOT NULL,
            box_pk BLOB NOT NULL, state TEXT NOT NULL, added_at INTEGER NOT NULL)""",
        """CREATE TABLE conversations (
            contact_id TEXT NOT NULL PRIMARY KEY REFERENCES contacts(id) ON DELETE CASCADE,
            last_at INTEGER NOT NULL)""",
        "CREATE INDEX index_conversations_last_at ON conversations(last_at)",
        """CREATE TABLE messages (
            contact_id TEXT NOT NULL REFERENCES contacts(id) ON DELETE CASCADE,
            message_id BLOB NOT NULL, direction TEXT NOT NULL, body TEXT NOT NULL,
            sent_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, status TEXT NOT NULL,
            hops INTEGER NOT NULL, PRIMARY KEY (contact_id, message_id))""",
        "CREATE INDEX index_messages_contact_sent ON messages(contact_id, sent_at)",
        "CREATE INDEX index_messages_direction_status ON messages(direction, status)",
        """CREATE TABLE receipts (
            contact_id TEXT NOT NULL, message_id BLOB NOT NULL, direction TEXT NOT NULL,
            hops INTEGER NOT NULL, at INTEGER NOT NULL,
            PRIMARY KEY (contact_id, message_id, direction))""",
        """CREATE TABLE security_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, at INTEGER NOT NULL,
            type TEXT NOT NULL, contact_id TEXT)""",
        """CREATE TRIGGER security_events_no_update BEFORE UPDATE ON security_events
            BEGIN SELECT RAISE(ABORT, 'security_events is append-only'); END""",
        """CREATE TRIGGER security_events_no_delete BEFORE DELETE ON security_events
            BEGIN SELECT RAISE(ABORT, 'security_events is append-only'); END""",
    )

    const val SAVE_IDENTITY = "INSERT INTO identity (id, secret, created_at) VALUES (1, :secret, :createdAt)"
    const val LOAD_IDENTITY = "SELECT secret FROM identity WHERE id = 1"
    const val UPSERT_CONTACT = """INSERT INTO contacts (id, name, sign_pk, box_pk, state, added_at)
        VALUES (:id, :name, :signPk, :boxPk, :state, :addedAt)
        ON CONFLICT(id) DO UPDATE SET name = excluded.name, sign_pk = excluded.sign_pk,
            box_pk = excluded.box_pk, state = excluded.state"""
    const val CONTACT = "SELECT * FROM contacts WHERE id = :id"
    const val CONTACTS = "SELECT * FROM contacts ORDER BY name COLLATE NOCASE, id"
    const val INSERT_MESSAGE = """INSERT OR IGNORE INTO messages
        (contact_id, message_id, direction, body, sent_at, expires_at, status, hops)
        VALUES (:contactId, :messageId, :direction, :body, :sentAt, :expiresAt, :status, :hops)"""
    const val TOUCH_CONVERSATION = """INSERT INTO conversations (contact_id, last_at) VALUES (:contactId, :at)
        ON CONFLICT(contact_id) DO UPDATE SET last_at = MAX(last_at, excluded.last_at)"""
    const val MESSAGE = "SELECT * FROM messages WHERE contact_id = :contactId AND message_id = :messageId"
    const val MESSAGES = "SELECT * FROM messages WHERE contact_id = :contactId ORDER BY sent_at, rowid"
    const val CONVERSATIONS = """SELECT c.contact_id, k.name, c.last_at, m.body, m.status, m.direction, m.hops
        FROM conversations c JOIN contacts k ON k.id = c.contact_id
        JOIN messages m ON m.rowid = (SELECT rowid FROM messages
            WHERE contact_id = c.contact_id ORDER BY sent_at DESC, rowid DESC LIMIT 1)
        ORDER BY c.last_at DESC, c.contact_id"""
    const val UNDELIVERED = """SELECT * FROM messages WHERE direction = 'OUT' AND status IN ('QUEUED', 'RELAYED')
        ORDER BY sent_at, rowid"""
    const val UPDATE_STATUS = """UPDATE messages SET status = :status, hops = :hops
        WHERE contact_id = :contactId AND message_id = :messageId AND direction = 'OUT'"""
    const val RECORD_RECEIPT = """INSERT OR IGNORE INTO receipts (contact_id, message_id, direction, hops, at)
        VALUES (:contactId, :messageId, :direction, :hops, :at)"""
    const val HAS_RECEIPT = """SELECT COUNT(*) FROM receipts
        WHERE contact_id = :contactId AND message_id = :messageId AND direction = :direction"""
    const val APPEND_EVENT = "INSERT INTO security_events (at, type, contact_id) VALUES (:at, :type, :contactId)"
    const val EVENTS = "SELECT * FROM security_events ORDER BY id"
}
