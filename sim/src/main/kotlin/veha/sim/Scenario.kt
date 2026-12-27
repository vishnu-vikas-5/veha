package veha.sim

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

const val SECOND = 1_000L
const val MINUTE = 60_000L

class Point(val t: Long, val x: Double, val y: Double)

/** A phone that follows [path] and is switched on during [on] (always, when null). */
class PhoneSpec(val name: String, val path: List<Point>, val on: List<LongRange>? = null) {
    fun isOn(t: Long) = on == null || on.any { t in it }
    fun at(t: Long): Pair<Double, Double> {
        val next = path.indexOfFirst { it.t >= t }
        if (next == 0) return path[0].x to path[0].y
        if (next < 0) return path.last().x to path.last().y
        val a = path[next - 1]; val b = path[next]
        val f = (t - a.t).toDouble() / (b.t - a.t)
        return (a.x + (b.x - a.x) * f) to (a.y + (b.y - a.y) * f)
    }
}

class MessageSpec(val at: Long, val from: Int, val to: Int)

class Scenario(
    val name: String,
    val title: String,
    val about: String,
    val durationMs: Long,
    val range: Double,
    val phones: List<PhoneSpec>,
    val messages: List<MessageSpec>,
    val loss: Double = 0.0,
    val maxLinks: Int = Int.MAX_VALUE,
) {
    fun inRange(a: Int, b: Int, t: Long): Boolean {
        if (!phones[a].isOn(t) || !phones[b].isOn(t)) return false
        val (ax, ay) = phones[a].at(t); val (bx, by) = phones[b].at(t)
        return hypot(ax - bx, ay - by) <= range
    }
}

/** Every scenario is a pure function of the seed. */
object Scenarios {
    val all: Map<String, (Long) -> Scenario> = linkedMapOf(
        "line" to ::line, "bridge" to ::bridge, "dense" to { s -> dense(s, Int.MAX_VALUE) },
        "dense-capped" to { s -> dense(s, 4) }, "lossy" to ::lossy, "churn" to ::churn,
    )

    private fun still(name: String, x: Double, y: Double) = PhoneSpec(name, listOf(Point(0, x, y)))

    private fun line(seed: Long): Scenario {
        val r = Random(seed)
        return Scenario(
            "line", "A line of 6 phones", "Each phone reaches only its direct neighbours. Messages go end to end.",
            20 * MINUTE, 100.0, (0 until 6).map { still("P${it + 1}", 80.0 * it, 0.0) },
            (0 until 10).map { MessageSpec(MINUTE + it * MINUTE + r.nextLong(20 * SECOND), if (it % 2 == 0) 0 else 5, if (it % 2 == 0) 5 else 0) },
        )
    }

    private fun bridge(seed: Long): Scenario {
        val r = Random(seed)
        fun group(prefix: String, cx: Double) = (0 until 5).map {
            still("$prefix${it + 1}", cx + 45 * cos(it * 2 * PI / 5), 45 * sin(it * 2 * PI / 5))
        }
        val leg = 10 * MINUTE; val stay = 2 * MINUTE
        val walk = buildList {
            var t = 0L; var left = true
            while (t < 120 * MINUTE) {
                val x = if (left) 60.0 else 540.0
                add(Point(t, x, 0.0)); add(Point(t + stay, x, 0.0))
                t += stay + leg; left = !left
            }
        }
        return Scenario(
            "bridge", "Two groups, one walker", "The groups never touch. One phone walks between them every 10 minutes.",
            120 * MINUTE, 110.0, group("A", 0.0) + group("B", 600.0) + PhoneSpec("Walker", walk),
            (0 until 20).map {
                val a = r.nextInt(5); val b = 5 + r.nextInt(5)
                val at = MINUTE + r.nextLong(50 * MINUTE)
                if (r.nextBoolean()) MessageSpec(at, a, b) else MessageSpec(at, b, a)
            }.sortedBy { it.at },
        )
    }

    private fun dense(seed: Long, maxLinks: Int): Scenario {
        val r = Random(seed)
        val capped = maxLinks < 50
        val phones = (0 until 50).map {
            // A sunflower layout keeps 50 phones evenly spread within range of each other.
            val radius = 70 * kotlin.math.sqrt((it + 0.5) / 50); val angle = it * 2.399963
            still("P${it + 1}", radius * cos(angle), radius * sin(angle))
        }
        return Scenario(
            if (capped) "dense-capped" else "dense",
            if (capped) "50 phones, 4 links each" else "50 phones, all linked",
            if (capped) "Same crowd, but each phone keeps at most 4 connections, which is closer to real radios."
            else "The worst case for a broadcast storm: everyone hears everyone.",
            15 * MINUTE, 150.0, phones, pairs(r, 50, 50, MINUTE, 9 * MINUTE), maxLinks = maxLinks,
        )
    }

    private fun lossy(seed: Long) = Scenario(
        "lossy", "16 phones, 30% frame loss", "A grid where three in ten frames vanish, including acknowledgements.",
        30 * MINUTE, 90.0, (0 until 16).map { still("P${it + 1}", 80.0 * (it % 4), 80.0 * (it / 4)) },
        pairs(Random(seed), 16, 30, MINUTE, 15 * MINUTE), loss = 0.30,
    )

    private fun churn(seed: Long): Scenario {
        val r = Random(seed)
        val end = 120 * MINUTE
        val phones = (0 until 20).map { i ->
            val path = buildList {
                var t = 0L; var x = r.nextDouble(600.0); var y = r.nextDouble(400.0)
                add(Point(0, x, y))
                while (t < end) {
                    val nx = r.nextDouble(600.0); val ny = r.nextDouble(400.0)
                    t += (hypot(nx - x, ny - y) * SECOND).toLong().coerceAtLeast(SECOND)
                    add(Point(t, nx, ny)); x = nx; y = ny
                    t += r.nextLong(MINUTE, 4 * MINUTE); add(Point(t, x, y))
                }
            }
            val on = buildList {
                var t = if (i % 3 == 0) r.nextLong(10 * MINUTE) else 0L
                while (t < end) {
                    val off = t + r.nextLong(8 * MINUTE, 25 * MINUTE)
                    add(t..off); t = off + r.nextLong(2 * MINUTE, 8 * MINUTE)
                }
            }
            PhoneSpec("P${i + 1}", path, on)
        }
        return Scenario(
            "churn", "20 phones moving, joining and leaving", "Phones wander, switch off for minutes at a time and come back.",
            end, 110.0, phones, pairs(r, 20, 30, 5 * MINUTE, 50 * MINUTE),
        )
    }

    private fun pairs(r: Random, phones: Int, count: Int, from: Long, span: Long) = (0 until count).map {
        val a = r.nextInt(phones); val b = (a + 1 + r.nextInt(phones - 1)) % phones
        MessageSpec(from + r.nextLong(span), a, b)
    }.sortedBy { it.at }
}
