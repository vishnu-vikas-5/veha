package com.vishnu.veha.data

import android.content.Context
import androidx.room.Room
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import veha.core.toHex

/** Both databases are SQLCipher files with random 256-bit keys. */
object Databases {
    const val RELAY = "relay.db"
    const val PRIVATE = "private.db"

    init { System.loadLibrary("sqlcipher") }

    fun openRelay(context: Context, key: ByteArray): RelayDatabase =
        Room.databaseBuilder(context, RelayDatabase::class.java, RELAY).openHelperFactory(factory(key)).build()

    fun openPrivate(context: Context, key: ByteArray): PrivateDatabase =
        Room.databaseBuilder(context, PrivateDatabase::class.java, PRIVATE).openHelperFactory(factory(key))
            .addCallback(PrivateDatabase.appendOnlyLog).build()

    /** The key is already random, so SQLCipher's raw-key form skips its password stretching. */
    private fun factory(key: ByteArray): SupportOpenHelperFactory {
        require(key.size == 32)
        return SupportOpenHelperFactory("x'${key.toHex()}'".toByteArray())
    }
}
