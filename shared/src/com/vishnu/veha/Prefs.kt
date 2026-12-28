package com.vishnu.veha.data

import veha.core.PowerMode

data class Prefs(
    val name: String = "",
    val power: PowerMode = PowerMode.BALANCED,
    val storageCapMb: Int = 50,
    val expiryHours: Int = 48,
    val autoLockSeconds: Int = 60,
    val fingerprint: Boolean = false,
    /** Zero means off. */
    val wipeAfter: Int = 0,
)
