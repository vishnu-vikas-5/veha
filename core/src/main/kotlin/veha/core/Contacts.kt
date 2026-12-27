package veha.core

sealed interface ScanResult {
    data class Added(val contact: Contact) : ScanResult
    data class AlreadyKnown(val contact: Contact) : ScanResult
    /** Nothing was saved. Show a warning, and call [ContactBook.acceptNewKey] only if the user insists. */
    data class KeyChanged(val existing: Contact, val card: ContactCard) : ScanResult
    data object IsMe : ScanResult
    data object Invalid : ScanResult
}

class ContactBook(private val crypto: Crypto, private val vault: Vault, private val clock: () -> Long) {

    /**
     * [expected] is the contact the user meant to rescan. Without it, a card whose name matches
     * an existing contact but whose key differs is still reported as a possible key change.
     */
    fun scan(text: String, expected: String? = null): ScanResult {
        val card = ContactCard.decode(crypto, text) ?: return ScanResult.Invalid
        if (card.identity == vault.identity.public) return ScanResult.IsMe
        val all = vault.store.contacts()
        val target = expected?.let { id -> all.firstOrNull { it.id == id } }
        if (target != null && target.identity != card.identity) return ScanResult.KeyChanged(target, card)
        all.firstOrNull { it.identity == card.identity }?.let { return ScanResult.AlreadyKnown(it) }
        all.firstOrNull { it.name.equals(card.name, ignoreCase = true) }?.let { return ScanResult.KeyChanged(it, card) }
        return ScanResult.Added(add(card))
    }

    /** The user says this is a different person who shares a name. */
    fun addAsNewPerson(card: ContactCard): Contact = add(card)

    fun acceptNewKey(contactId: String, card: ContactCard): Contact {
        val old = requireNotNull(vault.store.contact(contactId))
        val updated = old.copy(identity = card.identity, state = ContactState.KEY_CHANGED)
        vault.store.upsertContact(updated)
        log(SecurityEventType.KEY_CHANGED, contactId)
        return updated
    }

    fun safetyNumber(contactId: String): String =
        safetyNumber(crypto, vault.identity.public, requireNotNull(vault.store.contact(contactId)).identity)

    /** The user compared the safety number in person and it matched. */
    fun markVerified(contactId: String) {
        val c = requireNotNull(vault.store.contact(contactId))
        vault.store.upsertContact(c.copy(state = ContactState.VERIFIED))
        log(SecurityEventType.CONTACT_VERIFIED, contactId)
    }

    private fun add(card: ContactCard): Contact {
        val c = Contact(Id16(crypto.randomBytes(16)).hex, card.name, card.identity, ContactState.UNVERIFIED, clock())
        vault.store.upsertContact(c)
        log(SecurityEventType.CONTACT_ADDED, c.id)
        return c
    }

    private fun log(type: SecurityEventType, contactId: String) =
        vault.store.appendSecurityEvent(SecurityEvent(clock(), type, contactId))
}
