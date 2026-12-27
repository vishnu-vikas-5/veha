package veha.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** What two connected phones say to each other. Every frame fits one Nearby BYTES payload. */
sealed interface Frame {
    class Offer(val digest: Id16, val id: Id16, val tag: Id16, val spare: Boolean, val hops: Int)

    /** "I hold these." [Offer.spare] is false when only the recipient may take it. */
    class Summary(val offers: List<Offer>) : Frame
    class Want(val digest: Id16, val forMe: Boolean)
    class Request(val wants: List<Want>) : Frame
    class Item(val copies: Int, val envelope: Envelope)
    class Transfer(val items: List<Item>) : Frame
    class Ack(val digests: List<Id16>) : Frame
}

object Wire {
    const val MAX_FRAME = 32_000
    private const val OFFER = 50
    private const val WANT = 17

    fun summaries(offers: List<Frame.Offer>) = offers.chunked((MAX_FRAME - 1) / OFFER).map { part ->
        ByteBuffer.allocate(1 + part.size * OFFER).put(1).apply {
            part.forEach { put(it.digest.bytes).put(it.id.bytes).put(it.tag.bytes).put(if (it.spare) 1 else 0).put(it.hops.toByte()) }
        }.array()
    }

    fun requests(wants: List<Frame.Want>) = wants.chunked((MAX_FRAME - 1) / WANT).map { part ->
        ByteBuffer.allocate(1 + part.size * WANT).put(2).apply {
            part.forEach { put(it.digest.bytes).put(if (it.forMe) 1 else 0) }
        }.array()
    }

    fun transfers(items: List<Frame.Item>): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        var out = ByteArrayOutputStream().apply { write(3) }
        for (item in items) {
            val bytes = item.envelope.encode()
            if (out.size() > 1 && out.size() + 6 + bytes.size > MAX_FRAME) {
                frames += out.toByteArray()
                out = ByteArrayOutputStream().apply { write(3) }
            }
            out.write(ByteBuffer.allocate(6).putShort(item.copies.toShort()).putInt(bytes.size).array())
            out.write(bytes)
        }
        if (out.size() > 1) frames += out.toByteArray()
        return frames
    }

    fun acks(digests: List<Id16>) = digests.chunked((MAX_FRAME - 1) / 16).map { part ->
        ByteBuffer.allocate(1 + part.size * 16).put(4).apply { part.forEach { put(it.bytes) } }.array()
    }

    fun decode(bytes: ByteArray): Frame? = parseOrNull {
        if (bytes.isEmpty() || bytes.size > MAX_FRAME) throw MalformedException("frame size")
        val b = ByteBuffer.wrap(bytes)
        when (b.get().toInt()) {
            1 -> Frame.Summary(b.list { Frame.Offer(Id16(take(16)), Id16(take(16)), Id16(take(16)), flag(), hops()) })
            2 -> Frame.Request(b.list { Frame.Want(Id16(take(16)), flag()) })
            3 -> Frame.Transfer(b.list {
                val copies = getShort().toInt()
                if (copies !in 1..MAX_COPIES) throw MalformedException("copies")
                Frame.Item(copies, Envelope.decode(take(getInt())) ?: throw MalformedException("envelope"))
            })
            4 -> Frame.Ack(b.list { Id16(take(16)) })
            else -> throw MalformedException("frame type")
        }
    }

    const val MAX_COPIES = 1024

    private inline fun <T> ByteBuffer.list(read: ByteBuffer.() -> T): List<T> {
        val out = mutableListOf<T>()
        while (hasRemaining()) out += read()
        return out
    }

    private fun ByteBuffer.hops() = get().toInt().also {
        if (it !in 0..Envelope.HOP_CEILING) throw MalformedException("hops")
    }

    private fun ByteBuffer.flag() = when (get().toInt()) {
        0 -> false
        1 -> true
        else -> throw MalformedException("flag")
    }
}
