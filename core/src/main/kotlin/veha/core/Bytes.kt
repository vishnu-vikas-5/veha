package veha.core

import java.nio.ByteBuffer

/** A 16-byte value with content equality, usable as a map key. */
class Id16(bytes: ByteArray) {
    private val value = bytes.copyOf()

    init { require(value.size == SIZE) { "expected $SIZE bytes" } }

    val bytes: ByteArray get() = value.copyOf()
    val hex: String get() = value.toHex()

    override fun equals(other: Any?) = other is Id16 && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()
    override fun toString() = "Id16(${hex.take(8)})"

    companion object {
        const val SIZE = 16
        fun fromHex(hex: String) = Id16(hex.hexToBytes())
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

internal fun ByteBuffer.take(count: Int): ByteArray {
    if (count < 0 || count > remaining()) throw MalformedException("truncated")
    return ByteArray(count).also { get(it) }
}

/** Input from another phone did not follow the format. The message never includes content. */
class MalformedException(reason: String) : Exception(reason)

/** Runs a parser on untrusted bytes and turns every kind of bad input into null. */
internal inline fun <T> parseOrNull(block: () -> T): T? = try {
    block()
} catch (_: MalformedException) {
    null
} catch (_: java.nio.BufferUnderflowException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
