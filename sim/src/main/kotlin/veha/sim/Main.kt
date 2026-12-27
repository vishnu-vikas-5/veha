package veha.sim

import veha.core.Routing
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

val METHODS = linkedMapOf(
    "epidemic" to Routing.Epidemic,
    "spray-8" to Routing.SprayAndWait(8),
    "spray-32" to Routing.SprayAndWait(32),
)

/** Usage: ./gradlew :sim:run --args="[seeds] [scenario]" */
fun main(args: Array<String>) {
    val seeds = args.getOrNull(0)?.toInt() ?: 10
    val only = args.getOrNull(1)
    val names = Scenarios.all.keys.filter { only == null || it == only }
    require(names.isNotEmpty()) { "unknown scenario; choose from ${Scenarios.all.keys}" }
    val pool = Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
    val runs = try {
        names.flatMap { n -> METHODS.flatMap { (m, routing) -> (1L..seeds).map { seed ->
            pool.submit(Callable { Simulator(Scenarios.all.getValue(n)(seed), routing, m, seed).run() })
        } } }.map { it.get() }
    } finally { pool.shutdownNow() }
    val dir = File("results").apply { mkdirs() }
    Output.csv(dir, runs)
    Output.report(dir, runs, seeds)
    Output.replay(File(dir, "replay.html"), runs.filter { it.seed == 1L })
    println(File(dir, "REPORT.md").readText())
}
