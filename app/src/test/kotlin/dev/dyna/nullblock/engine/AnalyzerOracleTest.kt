package dev.dyna.nullblock.engine

import dev.dyna.nullblock.telemetry.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class AnalyzerOracleTest {
    @Test fun componentAndEdgeReference() {
        val random = Random(775)
        val inputs = listOf(0uL, ULong.MAX_VALUE, 1uL, 3uL.inv(), (3uL shl 9).inv(),
            0x55aa55aa55aa55aauL) + List(600) { random.nextLong().toULong() }
        for (bits in inputs) {
            fun filled(i: Int) = (bits shr i) and 1uL != 0uL
            fun neighbors(i: Int) = listOf(i - 8, i + 8, i - 1, i + 1).filter {
                it in 0..63 && (it / 8 == i / 8 || it % 8 == i % 8)
            }
            val m = MoveAnalyzer.analyze(BoardBitmask(0uL), BoardBitmask(bits),
                PieceCatalog["DOT_1x1"], 0, BoardMetrics())
            val seen = mutableSetOf<Int>()
            var holes = 0
            var edges = 0
            for (i in 0..63) {
                if (filled(i)) {
                    edges += neighbors(i).count { !filled(it) }
                } else if (seen.add(i)) {
                    val queue = mutableListOf(i)
                    var head = 0
                    while (head < queue.size) {
                        for (next in neighbors(queue[head++])) {
                            if (!filled(next) && seen.add(next)) queue += next
                        }
                    }
                    if (queue.size == 1 || queue.size == 2 && queue.all { neighbors(it).size == 4 }) {
                        holes += queue.size
                    }
                }
            }
            assertEquals(holes, m.isolatedHoles)
            assertEquals(edges, m.surfaceRoughness)
            assertEquals(64 - seen.size, m.occupancyCount)
            assertEquals(1.0 - seen.size / 64.0, m.occupancyRatio, .0)
        }
    }

    @Test fun maxLinesUsesOnlyLegalPreMovePositions() {
        val random = Random(825)
        repeat(120) {
            val before = BoardBitmask(random.nextLong().toULong())
            for (piece in PieceCatalog.all) {
                var best = 0
                for (i in 0..63) {
                    if (!before.canPlace(piece, i / 8, i % 8)) continue
                    val filled = BooleanArray(64) { (before.bits shr it) and 1uL == 1uL }
                    for (j in 0 until piece.cellCount) filled[i + piece.offset(j)] = true
                    val rows = (0..7).count { r -> (0..7).all { c -> filled[r * 8 + c] } }
                    val cols = (0..7).count { c -> (0..7).all { r -> filled[r * 8 + c] } }
                    best = maxOf(best, rows + cols)
                }
                val m = MoveAnalyzer.analyze(before, BoardBitmask(0uL), piece, 1, BoardMetrics())
                assertEquals(best, m.maxPossibleLinesForPiece)
                assertEquals(best > 1, m.missedClear)
            }
        }
    }
}
