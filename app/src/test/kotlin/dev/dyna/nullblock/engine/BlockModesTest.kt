package dev.dyna.nullblock.engine

import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.flux.Axis
import java.lang.management.ManagementFactory
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** ZEN and BLITZ. The shared rules stay covered by CoreTest, which runs every mode. */
class BlockModesTest {
    private val dot = TrayPiece(PieceCatalog["DOT_1x1"])
    private val square = TrayPiece(PieceCatalog["SQUARE_3x3"])

    private fun line(packedBit: Int): ULong {
        var bits = 0uL
        for (n in 0..7) bits = bits or (1uL shl if (packedBit < 8) packedBit * 8 + n else n * 8 + packedBit - 8)
        return bits
    }

    /** A legal anchor for a random slot, or the first one. */
    private fun move(game: GameEngine, random: Random): Boolean {
        val options = (0..2).filter { s -> game.piece(s)?.let { game.board.findAllValidPlacements(it.def) != 0uL } == true }
        val slot = options.ifEmpty { return false }.random(random)
        val anchors = game.board.findAllValidPlacements(game.piece(slot)!!.def)
        val at = (0..63).filter { (anchors shr it) and 1uL != 0uL }.random(random)
        return game.place(slot, at / 8, at % 8)
    }

    private fun crafted(mode: GameMode, bits: ULong, tray: List<TrayPiece?>, change: (GameSnapshot) -> GameSnapshot = { it }): GameEngine {
        val state = GameEngine(RunInfo(mode, 12)).snapshot()
        for (i in 0..63) if ((bits shr i) and 1uL != 0uL) state.board.setCell(i, 0, SpecialTileType.NONE, 0)
        return GameEngine.restore(change(state.copy(tray = tray)))
    }

    @Test fun everyModeHasItsOwnStreamOfPlainFairPieces() {
        assertEquals(GameMode.entries.size, GameMode.entries.map { it.salt }.toSet().size)
        val deals = GameMode.entries.map { mode -> FairTrayGenerator(99, mode).let { g -> List(58) { g.next() } } }
        assertEquals(deals.size, deals.map { deal -> deal.map { it.def.id } }.toSet().size)
        for (mode in listOf(GameMode.ZEN, GameMode.BLITZ)) {
            assertTrue(deals[mode.ordinal].all { it.special == SpecialTileType.NONE })
            val game = GameEngine(RunInfo(mode, 7))
            assertFalse(game.rotate(0) || game.reroll() || game.purge(Axis.ROW, 0))
        }
    }

    @Test fun zenRelievesEveryBlockWithoutTouchingTheDeal() {
        var reliefs = 0
        for (seed in 0L until 50) {
            val random = Random(seed)
            val game = GameEngine(RunInfo(GameMode.ZEN, seed))
            val expected = FairTrayGenerator(seed, GameMode.ZEN)
            var dealt = List(3) { expected.next() }
            repeat(300) {
                val before = game.zenReliefs
                val score = game.score
                val hand = (0..2).map { game.piece(it) }
                assertTrue(move(game, random))
                assertNull(game.death)
                assertTrue(game.board.canAnyPieceFit(Array(3) { game.piece(it) }))
                assertEquals(score + game.lastMove.points, game.score)
                if (hand.count { it != null } == 1) dealt = List(3) { expected.next() }
                for (slot in 0..2) game.piece(slot)?.let { assertSame(dealt[slot], it) }
                val move = game.lastMove
                if (game.zenReliefs == before) {
                    assertEquals(0uL, move.reliefCells)
                    assertEquals(0, move.reliefLines.count)
                    return@repeat
                }
                reliefs++
                assertEquals(before + 1, game.zenReliefs)
                assertEquals(0, game.comboStreak)
                assertEquals(0, game.streakMovesRemaining)
                checkRelief(game, move.reliefLines, move.reliefCells)
            }
            assertEquals(DeathReason.FORFEIT, game.forfeit().reason)
            assertEquals(game.zenReliefs, game.snapshot().totals.zenReliefs)
        }
        println("ZEN reliefs in 15000 random placements: $reliefs")
        assertTrue(reliefs > 500)
    }

    /** Independent reading of the rule, from the blocked board and the lines that went. */
    private fun checkRelief(game: GameEngine, lines: Lines, cells: ULong) {
        var board = game.board.mask.bits or cells
        assertEquals(0uL, game.board.mask.bits and cells)
        fun ranked(range: IntRange) = range.sortedByDescending { (line(it) and board).countOneBits() }.take(2)
        val expected = (ranked(0..7) + ranked(8..15)).toMutableList()
        fun fits() = (0..2).any { s -> game.piece(s)?.let { BoardBitmask(board).findAllValidPlacements(it.def) != 0uL } == true }
        assertFalse("relief without a block", fits())
        for (i in expected) board = board and line(i).inv()
        while (!fits()) {
            val next = (0..15).maxBy { (line(it) and board).countOneBits() }
            expected += next
            board = board and line(next).inv()
        }
        assertEquals(expected.fold(0) { bits, i -> bits or (1 shl i) }, lines.packed)
        assertEquals(board, game.board.mask.bits)
    }

    @Test fun zenKeepsClearingWhenFourLinesAreNotEnough() {
        // Every line holds seven blocks. Two rows and two columns leave bands only two cells wide.
        // Rows 6 and 7 are the fullest left, and the gap at the foot of row 5 completes the square.
        var bits = ULong.MAX_VALUE
        for (i in 0..7) bits = bits and (1uL shl (i * 8 + 7 - i)).inv()
        val game = crafted(GameMode.ZEN, bits, listOf(square, null, square)) { it.copy(comboStreak = 4, streakMovesRemaining = 2) }
        assertNull(game.death)
        assertEquals(1, game.zenReliefs)
        assertEquals(0b11000011, game.lastMove.reliefLines.rows)
        assertEquals(0b11, game.lastMove.reliefLines.cols)
        checkRelief(game, game.lastMove.reliefLines, game.lastMove.reliefCells)
        assertEquals(0, game.comboStreak)
        assertEquals(0L, game.score)
        assertTrue(play(game))
        assertEquals("cleared by the next placement", 0uL, game.lastMove.reliefCells)
        // The same position ends a PURE run.
        assertEquals(DeathReason.NO_SPACE, crafted(GameMode.PURE, bits, listOf(square, null, square)).deathReason)
    }

    @Test fun reliefCountSurvivesTheCodecAndBelongsToZen() {
        val random = Random(4)
        val game = GameEngine(RunInfo(GameMode.ZEN, 4))
        while (game.zenReliefs < 3) assertTrue(move(game, random))
        val restored = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(game.snapshot())))
        assertEquals(3, restored.zenReliefs)
        repeat(100) {
            assertTrue(play(game))
            assertTrue(play(restored))
        }
        assertEquals(SnapshotCodec.encode(game.snapshot()), SnapshotCodec.encode(restored.snapshot()))
        val pure = GameEngine(RunInfo(GameMode.PURE, 4)).snapshot()
        pure.totals.zenReliefs = 1
        assertThrows(IllegalArgumentException::class.java) { GameEngine.restore(pure) }
    }

    @Test fun blitzClockEndsTheRunExactlyOnce() {
        val game = GameEngine(RunInfo(GameMode.BLITZ, 5))
        assertEquals(90_000L, game.blitzRemainingMs)
        game.advanceActiveTime(89_999)
        assertEquals(1L, game.blitzRemainingMs)
        assertNull(game.death)
        val live = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(game.snapshot())))
        assertEquals(1L, live.blitzRemainingMs)
        assertTrue(play(live))
        game.advanceActiveTime(60_000)
        assertEquals(0L, game.blitzRemainingMs)
        assertEquals("time after the buzzer was not played", 90_000L, game.activePlayMs)
        assertEquals(DeathReason.TIME_UP, game.deathReason)
        val death = game.death
        assertFalse(play(game))
        game.advanceActiveTime(1000)
        assertEquals(90_000L, game.activePlayMs)
        assertSame(death, game.forfeit())
        val finished = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(game.snapshot())))
        assertEquals(death, finished.death)
        for (mode in listOf(GameMode.PURE, GameMode.FLUX, GameMode.ZEN)) {
            val other = GameEngine(RunInfo(mode, 5))
            other.advanceActiveTime(1_000_000)
            assertNull(other.death)
            assertEquals(0L, other.blitzRemainingMs)
            assertThrows(IllegalArgumentException::class.java) { GameEngine.restore(other.snapshot().copy(blitzRemainingMs = 1)) }
        }
        val fresh = GameEngine(RunInfo(GameMode.BLITZ, 5)).snapshot()
        assertThrows(IllegalArgumentException::class.java) { GameEngine.restore(fresh.copy(blitzRemainingMs = 90_001)) }
        assertThrows(IllegalArgumentException::class.java) { game.advanceActiveTime(-1) }
    }

    @Test fun blitzPaysTimeAndHalfAgainForClears() {
        assertEquals(listOf(0L, 2000L, 5000L, 9000L, 14000L, 14000L), (0..5).map { FairnessSpec.blitzBonusMs(it, 1) })
        assertEquals(listOf(0L, 3000L, 6000L, 10000L, 15000L), (0..4).map { FairnessSpec.blitzBonusMs(it, 2) })
        for (lines in 1..3) for (streak in 0..2) {
            var bits = 0uL
            for (r in 0 until lines) bits = bits or (line(r) and (1uL shl (r * 8)).inv())
            bits = bits or (1uL shl 63)
            val piece = TrayPiece(PieceCatalog[listOf("DOT_1x1", "DOMINO_1x2", "TROMINO_1x3")[lines - 1]])
            fun run(mode: GameMode, left: Long) = crafted(mode, bits, listOf(piece, dot, null)) {
                it.copy(comboStreak = streak, streakMovesRemaining = minOf(streak, 1), blitzRemainingMs = left)
            }.also { assertTrue(it.place(0, 0, 0)) }
            val pure = run(GameMode.PURE, 0)
            val blitz = run(GameMode.BLITZ, 40_000)
            val award = FairnessSpec.clearScore(lines, streak + 1)
            assertEquals(lines + award, pure.score)
            assertEquals(lines + award * 3 / 2, blitz.score)
            val bonus = FairnessSpec.blitzBonusMs(lines, streak + 1)
            assertEquals(40_000 + bonus, blitz.blitzRemainingMs)
            assertEquals(bonus, blitz.lastMove.timeBonusMs)
            val full = run(GameMode.BLITZ, 89_000)
            assertEquals(90_000L, full.blitzRemainingMs)
            assertEquals(1000L, full.lastMove.timeBonusMs)
            assertTrue(full.place(1, 7, 0))
            assertEquals(0L, full.lastMove.timeBonusMs)
        }
        // A perfect clear and the placed block pay the ordinary amount.
        val perfect = crafted(GameMode.BLITZ, line(0) and 1uL.inv(), listOf(dot, dot, null))
        assertTrue(perfect.place(0, 0, 0))
        assertEquals(1 + 15 + 300L, perfect.score)
    }

    @Test fun everyEndingKeepsItsReasonThroughASnapshot() {
        val seen = mutableSetOf<Pair<GameMode, DeathReason>>()
        for (mode in GameMode.entries) for (seed in 0L until 12) {
            val info = if (mode == GameMode.PURE_DAILY) RunInfo.daily(LocalDate.of(2026, 5, 1 + seed.toInt())) else RunInfo(mode, seed)
            val game = GameEngine(info)
            while (game.death == null) {
                if (seed % 3 == 0L && game.moves == 6 || game.moves == 300 || game.isSurgeRescueRequired) game.forfeit()
                else {
                    game.advanceActiveTime(if (seed % 3 == 1L) 6_000 else 10)
                    if (game.death == null) assertTrue(play(game))
                }
            }
            val again = GameEngine.restore(SnapshotCodec.decode(SnapshotCodec.encode(game.snapshot())))
            assertEquals(game.death, again.death)
            seen += mode to game.deathReason!!
        }
        for (mode in GameMode.entries) assertTrue(mode to DeathReason.FORFEIT in seen)
        assertEquals(setOf(GameMode.PURE, GameMode.PURE_DAILY, GameMode.BLITZ),
            seen.filter { it.second == DeathReason.NO_SPACE }.map { it.first }.toSet() - GameMode.FLUX)
        assertEquals(listOf(GameMode.BLITZ), seen.filter { it.second == DeathReason.TIME_UP }.map { it.first })
    }

    @Test fun newModesAllocateNothingPerPlacement() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        fun measure(mode: GameMode): Long {
            val games = Array(500) { GameEngine(RunInfo(mode, it.toLong(), runId = "probe")) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) {
                repeat(3) {
                    game.advanceActiveTime(5)
                    check(play(game))
                }
            }
            return bean.currentThreadAllocatedBytes - start
        }
        for (mode in listOf(GameMode.ZEN, GameMode.BLITZ)) {
            repeat(6) { measure(mode) }
            val bytes = measure(mode)
            println("$mode allocated $bytes bytes in 1500 nonterminal placements")
            assertEquals(0L, bytes)
        }
        var bits = ULong.MAX_VALUE
        for (i in 0..7) bits = bits and (1uL shl (i * 8 + 7 - i)).inv()
        // One dot leaves the top-left corner, then only relief makes room for the squares.
        val state = crafted(GameMode.ZEN, bits and 1uL.inv(), listOf(dot, square, square)).snapshot()
        fun relief(): Long {
            val games = Array(300) { GameEngine.restore(state) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) {
                check(game.place(0, 3, 4))
                check(game.zenReliefs == 1)
            }
            return bean.currentThreadAllocatedBytes - start
        }
        repeat(8) { relief() }
        val bytes = relief()
        println("ZEN allocated $bytes bytes in 300 placements that trigger relief")
        assertEquals(0L, bytes)
    }
}
