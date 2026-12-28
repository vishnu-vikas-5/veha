package com.vishnu.veha.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/** Readable while locked, because the relay needs the limits. The display name is the only personal item here. */
class Settings(context: Context) {
    private val file = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        Prefs(
            file.getString("name", "")!!, PowerMode.valueOf(file.getString("power", PowerMode.BALANCED.name)!!),
            file.getInt("cap", 50), file.getInt("expiry", 48), file.getInt("autolock", 60),
            file.getBoolean("fingerprint", false), file.getInt("wipe", 0),
        ),
    )
    val prefs: StateFlow<Prefs> = state

    fun update(change: (Prefs) -> Prefs) {
        val p = change(state.value)
        state.value = p
        file.edit {
            putString("name", p.name); putString("power", p.power.name); putInt("cap", p.storageCapMb); putInt("expiry", p.expiryHours)
            putInt("autolock", p.autoLockSeconds); putBoolean("fingerprint", p.fingerprint); putInt("wipe", p.wipeAfter)
        }
    }
}
