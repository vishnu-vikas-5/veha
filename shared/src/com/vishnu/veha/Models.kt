package com.vishnu.veha

import veha.core.Contact
import veha.core.StoredMessage

data class MeshState(
    val running: Boolean = false,
    val searching: Boolean = false,
    /** Phones seen recently, connected or not. Aliases are random and change. */
    val nearby: List<String> = emptyList(),
    val connected: Set<String> = emptySet(),
    val carried: Int = 0,
    /** Why searching fails, in words for the user. Null when it works. */
    val problem: String? = null,
    /** Something the user should know although searching works. */
    val note: String? = null,
)

/** The message the Mesh screen follows. [handedTo] is only ever my own direct handoff. */
data class Followed(val name: String, val message: StoredMessage, val handedTo: String?)

data class Verification(val contact: Contact, val safetyNumber: String)
