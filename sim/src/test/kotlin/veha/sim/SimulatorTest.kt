package veha.sim

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import veha.core.Routing

class SimulatorTest {
    private fun run(name: String, method: String, seed: Long = 1) =
        Simulator(Scenarios.all.getValue(name)(seed), METHODS.getValue(method), method, seed).run()

    private fun fingerprint(r: RunResult) =
        listOf(r.frames, r.bytes, r.controlFrames) + r.messages.map { listOf(it.deliveredAt, it.confirmedAt, it.copiesSent, it.hops) }

    @Test fun `the same seed gives the same run, and another seed differs`() {
        assertEquals(fingerprint(run("lossy", "epidemic")), fingerprint(run("lossy", "epidemic")))
        assertNotEquals(fingerprint(run("lossy", "epidemic")), fingerprint(run("lossy", "epidemic", 2)))
    }

    @Test fun `no scenario or method ever shows a duplicate`() {
        for (name in Scenarios.all.keys) for (method in METHODS.keys) {
            val r = run(name, method)
            assertEquals(0, r.duplicates, "$name $method")
            assertTrue(r.mostArrivalsPerEnvelope <= 1, "$name $method accepted an envelope twice")
        }
    }

    @Test fun `epidemic crosses the line in five hops and the bridge through the walker`() {
        val line = run("line", "epidemic")
        assertEquals(1.0, line.ratio)
        assertTrue(line.messages.all { it.hops == 5 })
        val bridge = run("bridge", "epidemic")
        assertEquals(1.0, bridge.ratio)
        val walker = bridge.scenario.phones.indexOfFirst { it.name == "Walker" }
        for (m in bridge.messages) assertTrue(bridge.hops.any { it.message == m.index && !it.receipt && it.to == walker })
    }

    @Test fun `fifty linked phones cause no broadcast storm`() {
        for (name in listOf("dense", "dense-capped")) {
            val r = run(name, "epidemic")
            assertTrue(r.messages.all { it.copiesSent <= 49 }, "at most one copy per other phone")
        }
        assertTrue(run("dense", "spray-8").messages.all { it.copiesSent <= 9 })
    }

    @Test fun `phones that are switched off take no part`() {
        val r = run("churn", "epidemic")
        for (h in r.hops) {
            assertTrue(r.scenario.phones[h.from].isOn(h.start) && r.scenario.phones[h.to].isOn(h.end))
        }
    }
}
