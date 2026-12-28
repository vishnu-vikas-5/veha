package veha.core

/** An envelope this phone holds, whether mine, for me, or carried for someone else. */
class Carried(
    val digest: Id16,
    val envelope: Envelope,
    val receivedAt: Long,
    /** I created it. */
    val mine: Boolean,
    /** Its tag matched one of my contacts and it has not been opened yet. */
    val forMe: Boolean,
    /** Spray-and-wait copies this phone may still give away, including its own. */
    val copies: Int,
    /** Acknowledged handoffs to other phones. */
    val handoffs: Int,
    val size: Int,
    /** It was for me and has been read. I still pass it on, so that stopping does not give me away. */
    val opened: Boolean = false,
) {
    val protected: Boolean get() = mine || forMe
}

/** Recognises envelopes from one contact. Usable while locked; it cannot decrypt anything. */
class TagKey(val contactId: String, val key: ByteArray, val sender: PublicIdentity)

data class Encounter(val peerAlias: String, val startedAt: Long, val endedAt: Long?)

/** Available while the app is locked. Holds no readable message content. */
interface RelayStore {
    fun insert(item: Carried)
    fun get(digest: Id16): Carried?
    /** Unexpired envelopes that may still travel, oldest arrival first. */
    fun offerable(now: Long): List<Carried>
    /** Envelopes addressed to me that wait for an unlock. */
    fun waitingForMe(): List<Carried>
    fun markOpened(digest: Id16)
    /** The same envelope with a new hop count. */
    fun replaceEnvelope(digest: Id16, envelope: Envelope)
    fun recordHandoff(digest: Id16, copiesGiven: Int)
    fun handoffs(messageId: Id16): Int
    fun deleteMine(messageId: Id16)
    fun delete(digest: Id16)
    fun totalBytes(): Long
    /** Unexpired envelopes that are neither from me nor addressed to me. */
    fun carriedForOthers(now: Long): Int
    /** The oldest unprotected envelope of the sender key that uses the most space. */
    fun evictionCandidate(): Id16?

    fun markSeen(digest: Id16, expiresAt: Long)
    fun hasSeen(digest: Id16): Boolean
    fun purgeExpired(now: Long): Int

    fun replaceTagKeys(keys: List<TagKey>)
    fun tagKeys(): List<TagKey>

    fun encounterStarted(peerAlias: String, at: Long)
    fun encounterEnded(peerAlias: String, at: Long)
    fun encounters(since: Long): List<Encounter>
    fun purgeEncounters(before: Long): Int
}

enum class ContactState { UNVERIFIED, VERIFIED, KEY_CHANGED }

data class Contact(val id: String, val name: String, val identity: PublicIdentity, val state: ContactState, val addedAt: Long)

enum class Direction { IN, OUT }

/** EXPIRED means the envelope ran out of time and no receipt arrived. */
enum class DeliveryStatus { QUEUED, RELAYED, DELIVERED, EXPIRED }

data class StoredMessage(
    val id: Id16,
    val contactId: String,
    val direction: Direction,
    val text: String,
    val sentAt: Long,
    val expiresAt: Long,
    val status: DeliveryStatus,
    val hops: Int,
) {
    override fun toString() = "StoredMessage($id, $direction, $status)"
}

data class Conversation(val contactId: String, val name: String, val lastText: String, val lastAt: Long,
    val lastStatus: DeliveryStatus, val lastDirection: Direction, val lastHops: Int) {
    override fun toString() = "Conversation(redacted)"
}

enum class SecurityEventType { UNLOCK_FAILED, KEY_CHANGED, CONTACT_ADDED, CONTACT_VERIFIED, DATA_EXPORTED, DATA_IMPORTED }

data class SecurityEvent(val at: Long, val type: SecurityEventType, val contactId: String?)

/** Available only after authentication. */
interface PrivateStore {
    /** All or nothing. May be nested. */
    fun <T> transaction(block: () -> T): T

    fun saveIdentity(secret: ByteArray, createdAt: Long)
    fun loadIdentity(): ByteArray?

    fun upsertContact(contact: Contact)
    fun contact(id: String): Contact?
    fun contacts(): List<Contact>

    /** False when this contact already sent a message with this ID. */
    fun insertMessage(message: StoredMessage): Boolean
    fun message(contactId: String, id: Id16): StoredMessage?
    fun messages(contactId: String): List<StoredMessage>
    fun conversations(): List<Conversation>
    /** Outgoing messages with no receipt yet. */
    fun undelivered(): List<StoredMessage>
    fun updateStatus(contactId: String, id: Id16, status: DeliveryStatus, hops: Int)

    fun recordReceipt(contactId: String, messageId: Id16, direction: Direction, hops: Int, at: Long): Boolean
    fun hasReceipt(contactId: String, messageId: Id16, direction: Direction): Boolean

    fun appendSecurityEvent(event: SecurityEvent)
    fun securityEvents(): List<SecurityEvent>
}
