package dev.dyna.nullblock.engine

import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.telemetry.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class CoreTest {
    private val dot = PieceCatalog["DOT_1x1"]

    @Test fun allAnchorsAndRotations() {
        assertEquals(27, PieceCatalog.dealt.size)
        for (p in PieceCatalog.all) {
            var r = p
            repeat(4) {
                var rotated = 0uL
                for (j in 0 until r.cellCount) {
                    val x = r.offset(j)
                    rotated = rotated or (1uL shl (x % 8 * 8 + r.height - 1 - x / 8))
                }
                r = r.rotate90Cw()
                assertEquals(rotated, r.maskAt(0))
            }
            assertSame(p, r)
            for (row in -1..8) {
                for (col in -1..8) {
                    val b = BoardState()
                    val valid = row in 0..8 - p.height && col in 0..8 - p.width
                    assertEquals(valid, b.place(p, row, col))
                    assertFalse(b.place(p, row, col))
                    assertEquals(if (valid) p.cellCount else 0, b.mask.bits.countOneBits())
                }
            }
        }
    }

    @Test fun rulesetOneReferenceSequences() {
        fun sequence(seed: Long, mode: GameMode): String {
            val generator = FairTrayGenerator(seed, mode)
            return List(9) { generator.next().def.id }.joinToString(" ")
        }
        val daily = DailySeed.forDate(2026, 12, 25)
        assertEquals("NB-E087-185C-3FAA-FBB3", SeedCode.encode(daily))
        assertEquals("T_3x2_UP T_3x2_UP TROMINO_3x1 TROMINO_1x3 T_3x2_DOWN DOT_1x1 TROMINO_1x3 TROMINO_3x1 J_3x2_A",
            sequence(0L, GameMode.PURE))
        assertEquals("DOMINO_2x1 DOMINO_1x2 LINE_1x4 TROMINO_1x3 L_3x2_B LINE_5x1 J_3x2_B DOMINO_1x2 J_3x2_B",
            sequence(daily, GameMode.PURE_DAILY))
        assertEquals("DOMINO_1x2 DOMINO_2x1 TROMINO_3x1 J_3x2_A LINE_1x5 SQUARE_3x3 L_3x2_A CORNER_2x2_BR SQUARE_2x2",
            sequence(0L, GameMode.FLUX))
    }

    @Test fun noFluxStateInEitherClassicMode() {
        for (info in listOf(RunInfo(GameMode.PURE, 9), RunInfo.daily(LocalDate.of(2026, 7, 1)))) {
            val game = GameEngine(info)
            val snapshot = game.snapshot()
            val original = SnapshotCodec.encode(snapshot)
            assertFalse(game.rotate(0))
            assertFalse(game.reroll())
            assertFalse(game.purge(dev.dyna.nullblock.flux.Axis.COLUMN, 0))
            assertEquals(original, SnapshotCodec.encode(game.snapshot()))
            assertThrows(IllegalArgumentException::class.java) { GameEngine.restore(snapshot.copy(charge = 1)) }
            snapshot.board.setCell(6, 1, SpecialTileType.PRISM, 0)
            assertThrows(IllegalArgumentException::class.java) { GameEngine.restore(snapshot) }
            assertEquals(0uL, game.board.mask.bits)
        }
    }

    @Test fun losslessSeedsAndBag() {
        for (seed in listOf(Long.MIN_VALUE, -1L, 0L, 123L, Long.MAX_VALUE)) {
            assertEquals(seed, SeedCode.decode(SeedCode.encode(seed)))
        }
        assertEquals(0xe220a8397b1dcdafuL.toLong(), SplitMix64(0).next())
        assertThrows(IllegalArgumentException::class.java) { SeedCode.decode("NB-1122") }
        assertEquals(RunInfo.daily(LocalDate.of(2024, 2, 29)).seed, DailySeed.forDate(2024, 2, 29))
        assertThrows(Exception::class.java) { DailySeed.forDate(2023, 2, 29) }
        for (mode in GameMode.entries) {
            val gen = FairTrayGenerator(44, mode)
            val other = FairTrayGenerator(44, mode)
            repeat(20) {
                val bag = List(58) {
                    val piece = gen.next()
                    assertEquals(other.next(), piece)
                    assertEquals(mode == GameMode.FLUX && gen.draws % 4 == 0L,
                        piece.special != SpecialTileType.NONE)
                    piece.def.id
                }
                assertEquals(FairnessSpec.weights, bag.groupingBy { it }.eachCount())
            }
            val saved = gen.save()
            val restored = FairTrayGenerator(0, mode).also { it.restore(saved) }
            repeat(400) { assertEquals(gen.next(), restored.next()) }
        }
    }

    private fun setup(bits: ULong, streak: Int = 0, window: Int = 0): GameEngine {
        val snapshot = GameEngine(RunInfo(GameMode.PURE, 0)).snapshot()
        for (i in 0..63) {
            if (bits and (1uL shl i) != 0uL) snapshot.board.place(dot, i / 8, i % 8)
        }
        return GameEngine.restore(snapshot.copy(tray = List(3) { TrayPiece(dot) },
            comboStreak = streak, streakMovesRemaining = window))
    }

    @Test fun simultaneousPerfectAndStreakWindow() {
        val cross = (BoardBitmask.row(7) or BoardBitmask.col(7)) xor (1uL shl 63)
        val game = setup(cross, 1, 1)
        assertFalse(game.place(0, 7, 6))
        assertTrue(game.place(0, 7, 7))
        assertEquals(646L, game.score)
        assertEquals(128, game.lastMove.lines.rows)
        assertEquals(128, game.lastMove.lines.cols)
        assertTrue(game.lastMove.perfect)
        assertEquals(3, game.streakMovesRemaining)
        assertTrue(game.place(1, 0, 0))
        assertTrue(game.place(2, 0, 1))
        assertEquals(2, game.comboStreak)
        assertTrue((0..2).all { game.piece(it) != null })
        assertTrue(game.place(2, 2, 2))
        assertEquals(0, game.comboStreak)
        assertFalse(game.reroll())
        assertFalse(game.rotate(0))
        assertTrue(game.events.isEmpty())
    }

    @Test fun blockedTrayAndMissedOpportunity() {
        val board = setup(0x55aa55aa55aa55aauL).snapshot()
        val large = TrayPiece(PieceCatalog["SQUARE_3x3"])
        val game = GameEngine.restore(board.copy(tray = listOf(large, TrayPiece(dot), large)))
        assertNull(game.death)
        assertTrue(game.place(1, 0, 0))
        assertEquals(listOf(large, large), game.death!!.blocked)
        assertEquals(large.def.id, game.death!!.pieceId)
        assertEquals(game.board.mask, game.death!!.board)
        assertFalse(game.place(1, 0, 2))
        val missed = setup(0x7fuL)
        assertTrue(missed.place(0, 7, 7))
        assertTrue(missed.lastMove.metrics.missedClear)
        assertEquals(1, missed.lastMove.metrics.maxPossibleLinesForPiece)
    }

    @Test fun snapshotReplayAllModes() {
        for (mode in GameMode.entries) {
            val info = if (mode == GameMode.PURE_DAILY) RunInfo.daily(LocalDate.of(2026, 12, 25))
                else RunInfo(mode, Long.MIN_VALUE)
            val g = GameEngine(info)
            g.advanceActiveTime(314)
            repeat(100) {
                if (g.death == null) {
                    val snapshot = SnapshotCodec.encode(g.snapshot())
                    val restored = GameEngine.restore(SnapshotCodec.decode(snapshot))
                    assertTrue(play(g))
                    assertTrue(play(restored))
                    assertEquals(SnapshotCodec.encode(g.snapshot()), SnapshotCodec.encode(restored.snapshot()))
                }
            }
        }
    }

    @Test fun randomPlacementOracle() {
        val random = Random(329)
        repeat(300) {
            val b = BoardBitmask(random.nextLong().toULong())
            var total = 0
            var maxSquare = 0
            for (p in PieceCatalog.dealt) {
                var expected = 0uL
                for (i in 0..63) {
                    if (b.canPlace(p, i / 8, i % 8)) expected = expected or (1uL shl i)
                }
                assertEquals(expected, b.findAllValidPlacements(p))
                total += expected.countOneBits()
            }
            for (k in 1..8) {
                for (r in 0..8 - k) {
                    for (c in 0..8 - k) {
                        val strip = ((1uL shl k) - 1uL) shl c
                        if ((r until r + k).all { b.bits and (strip shl (it * 8)) == 0uL }) maxSquare = k
                    }
                }
            }
            val m = MoveAnalyzer.analyze(b, b, dot, 0, BoardMetrics())
            assertEquals(maxSquare, m.maxEmptySquare)
            assertEquals(total, m.validCatalogPlacements)
        }
    }
}

internal fun play(game: GameEngine): Boolean {
    for (slot in 0..2) {
        val p = game.piece(slot) ?: continue
        val i = game.board.findAllValidPlacements(p.def).countTrailingZeroBits()
        if (i < 64) return game.place(slot, i / 8, i % 8)
    }
    return false
}
