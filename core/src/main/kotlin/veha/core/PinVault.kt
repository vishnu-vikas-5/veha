package veha.core

import java.nio.ByteBuffer

/** A secret that never leaves this device's Keystore. Without it a stolen copy of the files cannot be guessed offline. */
fun interface DeviceSecret { fun mac(input: ByteArray): ByteArray }

/** One small file. [write] must be atomic and durable before it returns. */
interface Blob {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
    fun delete()
}

/** [elapsed] counts since boot and cannot be set by the user. [boot] changes on every restart. */
class Uptime(val boot: Int, val elapsed: Long, val wall: Long)

sealed interface UnlockResult {
    /** [failedAt] lists the wrong attempts since the last unlock, for the security log. */
    class Opened(val key: ByteArray, val failedAt: List<Long>) : UnlockResult
    data class Wrong(val failures: Int, val waitMs: Long) : UnlockResult
    data class Wait(val waitMs: Long) : UnlockResult
    data object Wipe : UnlockResult
}

/**
 * Protects the database key with a PIN: Argon2id, then a Keystore-bound MAC, then authenticated
 * encryption. The PIN itself is never stored; a right PIN is one that decrypts the key.
 */
class PinVault(
    private val crypto: Crypto,
    private val device: DeviceSecret,
    private val vault: Blob,
    private val attempts: Blob,
    private val uptime: () -> Uptime,
    private val policy: () -> LockoutPolicy = { LockoutPolicy() },
    private val ops: Int = 3,
    private val memBytes: Int = 64 * 1024 * 1024,
    /** Says why a secret is too weak, or null. Laptops use a passphrase because they have no Keystore. */
    private val problem: (String) -> String? = PinRules::problem,
) {
    val exists: Boolean get() = vault.read() != null

    /** Creates a new random database key and returns it. */
    fun create(pin: String): ByteArray {
        check(!exists) { "vault already exists" }
        val key = crypto.randomBytes(32)
        seal(pin, key)
        save(Attempts())
        return key
    }

    fun unlock(pin: String): UnlockResult {
        val before = load()
        val wait = waitMs(before)
        if (wait > 0) return UnlockResult.Wait(wait)
        // Counted before checking, so killing the app mid-check does not give a free guess.
        val now = uptime()
        val counted = Attempts(before.failures + 1, now.boot, now.elapsed, (before.times + now.wall).takeLast(MAX_TIMES))
        save(counted)
        val key = open(pin)
        if (key != null) {
            save(Attempts())
            return UnlockResult.Opened(key, before.times)
        }
        if (policy().shouldWipe(counted.failures)) return UnlockResult.Wipe
        return UnlockResult.Wrong(counted.failures, policy().delayAfter(counted.failures))
    }

    /** After a fingerprint unlock. Returns the wrong PIN attempts for the security log. */
    fun clearFailures(): List<Long> = load().times.also { save(Attempts()) }

    fun changePin(key: ByteArray, newPin: String) = seal(newPin, key)

    fun waitMs(): Long = waitMs(load())

    fun destroy() { vault.delete(); attempts.delete() }

    private fun waitMs(a: Attempts): Long {
        val now = uptime()
        // After a restart the old uptime means nothing, so the delay starts again.
        if (a.failures > 0 && a.boot != now.boot) {
            save(Attempts(a.failures, now.boot, now.elapsed, a.times))
            return policy().delayAfter(a.failures)
        }
        return policy().remaining(a.failures, a.elapsed, now.elapsed)
    }

    private fun seal(pin: String, key: ByteArray) {
        problem(pin)?.let { throw IllegalArgumentException(it) }
        val salt = crypto.randomBytes(Crypto.PWHASH_SALT)
        val head = ByteBuffer.allocate(HEAD).put(1).putInt(ops).putInt(memBytes).put(salt).array()
        vault.write(head + crypto.encrypt(key, wrappingKey(pin, salt, ops, memBytes), head))
    }

    private fun open(pin: String): ByteArray? = parseOrNull {
        val b = ByteBuffer.wrap(vault.read() ?: throw MalformedException("no vault"))
        val head = b.take(HEAD)
        val h = ByteBuffer.wrap(head)
        if (h.get() != 1.toByte()) throw MalformedException("vault version")
        val ops = h.getInt(); val mem = h.getInt(); val salt = h.take(Crypto.PWHASH_SALT)
        crypto.decrypt(b.take(b.remaining()), wrappingKey(pin, salt, ops, mem), head)
    }

    private fun wrappingKey(pin: String, salt: ByteArray, ops: Int, mem: Int) =
        device.mac(crypto.stretch(pin.toByteArray(), salt, ops, mem)).also { check(it.size == 32) }

    private class Attempts(val failures: Int = 0, val boot: Int = 0, val elapsed: Long = 0, val times: List<Long> = emptyList())

    private fun save(a: Attempts) = attempts.write(
        ByteBuffer.allocate(16 + a.times.size * 8).putInt(a.failures).putInt(a.boot).putLong(a.elapsed)
            .apply { a.times.forEach(::putLong) }.array(),
    )

    private fun load(): Attempts = attempts.read()?.let { bytes ->
        parseOrNull {
            val b = ByteBuffer.wrap(bytes)
            Attempts(b.getInt(), b.getInt(), b.getLong(), buildList { while (b.hasRemaining()) add(b.getLong()) })
        }
        // A missing or damaged file is treated as recent failures, never as a clean slate.
    } ?: Attempts(failures = 5, boot = -1)

    private companion object {
        const val HEAD = 1 + 4 + 4 + Crypto.PWHASH_SALT
        const val MAX_TIMES = 50
    }
}

object PassphraseRules {
    const val MIN = 12
    fun problem(text: String): String? = when {
        text.length < MIN -> "Use at least $MIN characters. A few random words work well"
        text.toSet().size < 6 -> "Too easy to guess. Use more different characters"
        else -> null
    }
}

object PinRules {
    const val LENGTH = 6
    /** Null when the PIN is acceptable. */
    fun problem(pin: String): String? = when {
        pin.length != LENGTH || !pin.all { it in '0'..'9' } -> "Use 6 digits"
        pin.toSet().size == 1 -> "Too easy to guess. Avoid repeated digits"
        pin.zipWithNext().all { (a, b) -> b - a == 1 } || pin.zipWithNext().all { (a, b) -> a - b == 1 } ->
            "Too easy to guess. Avoid digits in a row"
        else -> null
    }
}
