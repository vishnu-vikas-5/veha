package com.vishnu.veha.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import veha.core.Carried
import veha.core.Encounter
import veha.core.Envelope
import veha.core.Id16
import veha.core.PublicIdentity
import veha.core.RelaySql
import veha.core.RelayStore
import veha.core.TagKey

@Entity(tableName = "relay_store", indices = [Index("expires_at"), Index("message_id"), Index("relay_pk")])
class RelayRow(
    @PrimaryKey val digest: ByteArray,
    @ColumnInfo("message_id") val messageId: ByteArray,
    @ColumnInfo("relay_pk") val relayPk: ByteArray,
    val envelope: ByteArray,
    val size: Int,
    @ColumnInfo("received_at") val receivedAt: Long,
    @ColumnInfo("expires_at") val expiresAt: Long,
    val mine: Boolean,
    @ColumnInfo("for_me") val forMe: Int,
    val copies: Int,
    val handoffs: Int,
)

@Entity(tableName = "seen_ids", indices = [Index("expires_at")])
class SeenRow(@PrimaryKey val digest: ByteArray, @ColumnInfo("expires_at") val expiresAt: Long)

@Entity(tableName = "tag_keys")
class TagKeyRow(
    @PrimaryKey @ColumnInfo("contact_id") val contactId: String,
    @ColumnInfo("tag_key") val tagKey: ByteArray,
    @ColumnInfo("sign_pk") val signPk: ByteArray,
    @ColumnInfo("box_pk") val boxPk: ByteArray,
)

@Entity(tableName = "encounters", indices = [Index("started_at")])
class EncounterRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    @ColumnInfo("peer_alias") val peerAlias: String,
    @ColumnInfo("started_at") val startedAt: Long,
    @ColumnInfo("ended_at") val endedAt: Long?,
)

@Dao
interface RelayDao {
    @Query(RelaySql.INSERT) fun insert(digest: ByteArray, messageId: ByteArray, relayPk: ByteArray, envelope: ByteArray, size: Int,
        receivedAt: Long, expiresAt: Long, mine: Boolean, forMe: Int, copies: Int, handoffs: Int)
    @Query(RelaySql.GET) fun get(digest: ByteArray): RelayRow?
    @Query(RelaySql.OFFERABLE) fun offerable(now: Long): List<RelayRow>
    @Query(RelaySql.WAITING) fun waiting(): List<RelayRow>
    @Query(RelaySql.MARK_OPENED) fun markOpened(digest: ByteArray)
    @Query(RelaySql.REPLACE_ENVELOPE) fun replaceEnvelope(digest: ByteArray, envelope: ByteArray)
    @Query(RelaySql.HANDOFF) fun handoff(digest: ByteArray, given: Int)
    @Query(RelaySql.HANDOFFS) fun handoffs(messageId: ByteArray): Int
    @Query(RelaySql.DELETE_MINE) fun deleteMine(messageId: ByteArray)
    @Query(RelaySql.DELETE) fun delete(digest: ByteArray)
    @Query(RelaySql.TOTAL_BYTES) fun totalBytes(): Long
    @Query(RelaySql.CARRIED) fun carried(now: Long): Int
    @Query(RelaySql.EVICTION_CANDIDATE) fun evictionCandidate(): ByteArray?
    @Query(RelaySql.MARK_SEEN) fun markSeen(digest: ByteArray, expiresAt: Long)
    @Query(RelaySql.HAS_SEEN) fun hasSeen(digest: ByteArray): Int
    @Query(RelaySql.PURGE_STORE) fun purgeStore(now: Long): Int
    @Query(RelaySql.PURGE_SEEN) fun purgeSeen(now: Long): Int
    @Query(RelaySql.CLEAR_TAG_KEYS) fun clearTagKeys()
    @Query(RelaySql.INSERT_TAG_KEY) fun insertTagKey(contactId: String, tagKey: ByteArray, signPk: ByteArray, boxPk: ByteArray)
    @Query(RelaySql.TAG_KEYS) fun tagKeys(): List<TagKeyRow>
    @Query(RelaySql.ENCOUNTER_START) fun encounterStart(alias: String, at: Long)
    @Query(RelaySql.ENCOUNTER_END) fun encounterEnd(alias: String, at: Long)
    @Query(RelaySql.ENCOUNTERS) fun encounters(since: Long): List<EncounterRow>
    @Query(RelaySql.PURGE_ENCOUNTERS) fun purgeEncounters(before: Long): Int
}

/** Works while the app is locked. Holds sealed envelopes and metadata, never readable messages. */
@Database(entities = [RelayRow::class, SeenRow::class, TagKeyRow::class, EncounterRow::class], version = 1)
abstract class RelayDatabase : RoomDatabase() {
    abstract fun dao(): RelayDao
}

class RoomRelayStore(private val db: RelayDatabase) : RelayStore {
    private val dao = db.dao()

    override fun insert(item: Carried) = item.envelope.let { e ->
        dao.insert(item.digest.bytes, e.id.bytes, e.relayPk, e.encode(), item.size, item.receivedAt, e.expiresAt,
            item.mine, if (item.opened) 2 else if (item.forMe) 1 else 0, item.copies, item.handoffs)
    }
    override fun get(digest: Id16) = dao.get(digest.bytes)?.carried()
    override fun offerable(now: Long) = dao.offerable(now).map { it.carried() }
    override fun waitingForMe() = dao.waiting().map { it.carried() }
    override fun markOpened(digest: Id16) = dao.markOpened(digest.bytes)
    override fun replaceEnvelope(digest: Id16, envelope: Envelope) = dao.replaceEnvelope(digest.bytes, envelope.encode())
    override fun recordHandoff(digest: Id16, copiesGiven: Int) = dao.handoff(digest.bytes, copiesGiven)
    override fun handoffs(messageId: Id16) = dao.handoffs(messageId.bytes)
    override fun deleteMine(messageId: Id16) = dao.deleteMine(messageId.bytes)
    override fun delete(digest: Id16) = dao.delete(digest.bytes)
    override fun totalBytes() = dao.totalBytes()
    override fun carriedForOthers(now: Long) = dao.carried(now)
    override fun evictionCandidate() = dao.evictionCandidate()?.let(::Id16)
    override fun markSeen(digest: Id16, expiresAt: Long) = dao.markSeen(digest.bytes, expiresAt)
    override fun hasSeen(digest: Id16) = dao.hasSeen(digest.bytes) > 0
    override fun purgeExpired(now: Long): Int = inTransaction { dao.purgeSeen(now); dao.purgeStore(now) }
    override fun replaceTagKeys(keys: List<TagKey>) = inTransaction {
        dao.clearTagKeys()
        keys.forEach { dao.insertTagKey(it.contactId, it.key, it.sender.signPk, it.sender.boxPk) }
    }
    override fun tagKeys() = dao.tagKeys().map { TagKey(it.contactId, it.tagKey, PublicIdentity(it.signPk, it.boxPk)) }
    override fun encounterStarted(peerAlias: String, at: Long) = dao.encounterStart(peerAlias, at)
    override fun encounterEnded(peerAlias: String, at: Long) = dao.encounterEnd(peerAlias, at)
    override fun encounters(since: Long) = dao.encounters(since).map { Encounter(it.peerAlias, it.startedAt, it.endedAt) }
    override fun purgeEncounters(before: Long) = dao.purgeEncounters(before)

    private fun <T> inTransaction(block: () -> T): T = db.runInTransaction(java.util.concurrent.Callable { block() })
    private fun RelayRow.carried() = Carried(Id16(digest), checkNotNull(Envelope.decode(envelope)) { "stored envelope is damaged" },
        receivedAt, mine, forMe == 1, copies, handoffs, size, forMe == 2)
}
