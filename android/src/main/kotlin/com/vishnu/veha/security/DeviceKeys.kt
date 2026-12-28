package com.vishnu.veha.security

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import veha.core.Blob
import veha.core.DeviceSecret
import veha.core.Uptime
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class FileBlob(private val file: File) : Blob {
    private val atomic = AtomicFile(file)
    override fun read(): ByteArray? = try { atomic.readFully() } catch (_: FileNotFoundException) { null }
    override fun write(bytes: ByteArray) {
        val out = atomic.startWrite()
        try {
            out.write(bytes)
            atomic.finishWrite(out) // Syncs to storage before returning.
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }
    override fun delete() = atomic.delete()
}

/** Keys that live in the Android Keystore and cannot be copied off the phone. */
class DeviceKeys(private val context: Context) {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Ties PIN checks to this phone. */
    val pinSecret = DeviceSecret { input ->
        Mac.getInstance("HmacSHA256").run { init(key(PIN) { hmac(it) }); doFinal(input) }
    }

    fun uptime() = Uptime(
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
        SystemClock.elapsedRealtime(), System.currentTimeMillis(),
    )

    /** The relay database key. No unlock is needed, because a locked phone must still relay. */
    fun relayDatabaseKey(blob: Blob, random: () -> ByteArray): ByteArray {
        val key = key(RELAY) { aes(it) {} }
        blob.read()?.let { return decryptCipher(key, it).doFinal(it, IV, it.size - IV) }
        return random().also { fresh ->
            val cipher = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key) }
            blob.write(cipher.iv + cipher.doFinal(fresh))
        }
    }

    // Fingerprint unlock: the key works only for one operation right after a strong biometric check,
    // and is destroyed by Android when a new fingerprint is enrolled.

    fun biometricEncryptCipher(): Cipher {
        store.deleteEntry(BIOMETRIC)
        val key = key(BIOMETRIC) {
            aes(it) {
                setUserAuthenticationRequired(true)
                setInvalidatedByBiometricEnrollment(true)
                if (android.os.Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
        }
        return Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    /** Null when fingerprints changed, so the PIN is needed again. */
    fun biometricDecryptCipher(sealed: ByteArray): Cipher? = try {
        (store.getKey(BIOMETRIC, null) as SecretKey?)?.let { decryptCipher(it, sealed) }
    } catch (_: KeyPermanentlyInvalidatedException) {
        null
    }

    fun sealWith(cipher: Cipher, key: ByteArray): ByteArray = cipher.iv + cipher.doFinal(key)
    fun openWith(cipher: Cipher, sealed: ByteArray): ByteArray = cipher.doFinal(sealed, IV, sealed.size - IV)

    fun destroy() = listOf(PIN, RELAY, BIOMETRIC).forEach(store::deleteEntry)

    private fun decryptCipher(key: SecretKey, sealed: ByteArray) =
        Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV)) }

    private fun key(alias: String, create: (String) -> SecretKey): SecretKey = store.getKey(alias, null) as SecretKey? ?: create(alias)

    private fun hmac(alias: String): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
        generateKey()
    }

    private fun aes(alias: String, extra: KeyGenParameterSpec.Builder.() -> Unit): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).apply(extra).build(),
            )
            generateKey()
        }

    private companion object {
        const val AES = "AES/GCM/NoPadding"
        const val IV = 12
        const val PIN = "veha-pin"
        const val RELAY = "veha-relay"
        const val BIOMETRIC = "veha-biometric"
    }
}
