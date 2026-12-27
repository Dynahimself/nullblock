package dev.dyna.nullblock.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import com.sun.management.ThreadMXBean

class BenchmarkTest {
    @Test fun placementWithAnalysis() {
        var seed = 0L
        fun fresh() = GameEngine(RunInfo(GameMode.PURE, seed++, runId = "bench"))
        var game = fresh()
        repeat(5000) {
            if (game.death != null) game = fresh()
            check(play(game))
        }
        val samples = LongArray(5000)
        for (i in samples.indices) {
            if (game.death != null) game = fresh()
            val start = System.nanoTime()
            check(play(game))
            samples[i] = System.nanoTime() - start
        }
        samples.sort()
        val mean = samples.average() / 1e6
        val p99 = samples[4949] / 1e6
        println("5000 placements incl. analyzer (ms) mean=$mean p99=$p99")
        assertTrue(mean < .5 && p99 < 2.0)
    }

    @Test fun allocatedBytesInSteadyState() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        check(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        fun measure(mode: GameMode): Long {
            // Construct games outside the probe. These first three moves include a refill.
            val games = Array(500) { GameEngine(RunInfo(mode, it.toLong(), runId = "probe")) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) {
                repeat(3) { check(play(game)) }
                check(game.death == null)
            }
            return bean.currentThreadAllocatedBytes - start
        }
        for (mode in listOf(GameMode.PURE, GameMode.FLUX)) {
            repeat(8) { measure(mode) }
            // A deoptimization can cost one round a few bytes. A real allocation shows in every round.
            val bytes = (1..3).minOf { measure(mode) }
            println("$mode allocated $bytes bytes in 1500 nonterminal placements")
            org.junit.Assert.assertEquals(0L, bytes)
        }
    }

    @Test fun allocatedBytesEnteringRotationRescue() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val dot = TrayPiece(PieceCatalog["DOT_1x1"])
        val corner = TrayPiece(PieceCatalog["CORNER_2x2_BL"])
        val state = GameEngine(RunInfo(GameMode.FLUX, 0)).snapshot()
            .copy(tray = listOf(dot, null, corner), charge = 35)
        // Leave the top-left cell empty so only a clockwise turn will fit.
        for (i in 1..63) {
            if ((i / 8 + i % 8) % 2 == 0) state.board.setCell(i, 0, SpecialTileType.NONE, 0)
        }
        fun measure(): Long {
            val games = Array(500) { GameEngine.restore(state) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) {
                check(game.place(0, 7, 6))
                check(game.isSurgeRescueRequired)
            }
            return bean.currentThreadAllocatedBytes - start
        }
        repeat(4) { measure() }
        val bytes = measure()
        println("FLUX allocated $bytes bytes in 500 placements entering rotation rescue")
        org.junit.Assert.assertEquals(0L, bytes)
    }
}
