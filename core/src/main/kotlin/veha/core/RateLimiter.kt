package veha.core

/** A token bucket per key, with a bounded number of keys. */
class RateLimiter<K>(private val burst: Int, private val perHour: Int, private val maxKeys: Int = 10_000) {
    private class Bucket(var tokens: Double, var at: Long)

    private val buckets = object : LinkedHashMap<K, Bucket>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Bucket>) = size > maxKeys
    }

    fun tryTake(key: K, now: Long): Boolean {
        val b = buckets.getOrPut(key) { Bucket(burst.toDouble(), now) }
        val elapsed = maxOf(0, now - b.at)
        b.tokens = minOf(burst.toDouble(), b.tokens + elapsed * perHour / 3_600_000.0)
        b.at = now
        if (b.tokens < 1) return false
        b.tokens -= 1
        return true
    }
}
