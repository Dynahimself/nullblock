package dev.dyna.nullblock.engine

import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.flux.FluxResolver
import java.lang.management.ManagementFactory
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

/** The weighted deal, and proof that the original one has not moved. */
class DealingTest {
    private val golden = checkNotNull(javaClass.getResource("/block-ruleset-1.txt")).readText().lines().filter { it.isNotEmpty() }
    private val live = listOf(GameMode.PURE, GameMode.FLUX, GameMode.ZEN, GameMode.BLITZ)

    private fun weighted(mode: GameMode, seed: Long) = GameEngine(RunInfo(mode, seed, dealing = BlockDealing.WEIGHTED))
    private fun GameEngine.tray() = Array(3) { piece(it) }
    private fun held(tray: Array<TrayPiece?>) = tray.indices.sumOf { if (tray[it] == null) 0 else 1 shl it }
    private fun places(bits: ULong, piece: TrayPiece) =
        BoardBitmask(bits).findAllValidPlacements(piece.def).let { open -> (0..63).filter { (open shr it) and 1uL != 0uL } }

    private fun move(game: GameEngine, random: Random): Boolean {
        val slot = (0..2).filter { s -> game.piece(s)?.let { places(game.board.mask.bits, it).isNotEmpty() } == true }
            .ifEmpty { return false }.random(random)
        val at = places(game.board.mask.bits, game.piece(slot)!!).random(random)
        return game.place(slot, at / 8, at % 8)
    }

    /** Every order and every place, on real boards with the real resolver. */
    private fun oracle(board: BoardState, tray: List<TrayPiece>): Boolean {
        if (tray.isEmpty()) return true
        for (piece in tray) for (at in places(board.mask.bits, piece)) {
            val next = board.copy()
            check(next.place(piece.def, at / 8, at % 8, piece.special, piece.specialCell))
            val lines = next.detectCompletedLines()
            if (lines.count > 0) FluxResolver().resolve(next, lines, 1)
            if (oracle(next, tray - piece)) return true
        }
        return false
    }

    // Ruleset 1, against output recorded from v4.0.1

    @Test fun theOriginalDealIsUntouched() {
        val deals = golden.filter { it.startsWith("DEAL ") }.map { it.split(' ') }
        assertEquals(20, deals.size)
        for ((_, mode, seed, expected) in deals) {
            val gen = FairTrayGenerator(seed.toLong(), GameMode.valueOf(mode))
            var hash = 1125899906842597L
            repeat(1000) {
                val p = gen.next()
                hash = hash * 31 + PieceCatalog.dealt.indexOf(p.def)
                hash = hash * 31 + p.special.ordinal
                hash = hash * 31 + p.specialCell
            }
            assertEquals("$mode $seed", expected.toLong(), hash)
        }
    }

    @Test fun runsSavedByOlderVersionsFinishAsTheyWouldHave() {
        val saves = golden.filter { it.startsWith("SAVE ") }.map { it.drop(5) }
        val later = golden.filter { it.startsWith("LATER ") }.map { it.drop(6) }
        assertEquals(GameMode.entries.size, saves.size)
        for ((save, end) in saves zip later) {
            val game = GameEngine.restore(SnapshotCodec.decode(save))
            assertEquals(BlockDealing.RANDOM, game.info.dealing)
            assertEquals("same bytes", save, SnapshotCodec.encode(game.snapshot()))
            repeat(40) { if (game.death == null) play(game) }
            assertEquals(end, SnapshotCodec.encode(game.snapshot()))
        }
    }

    // Codes and saves

    @Test fun aCodeNamesItsDeal() {
        for (seed in listOf(Long.MIN_VALUE, -1L, 0L, 77L)) for (dealing in BlockDealing.entries) {
            val info = RunInfo(GameMode.PURE, seed, dealing = dealing)
            assertEquals(if (dealing == BlockDealing.WEIGHTED) "NW-" else "NB-", info.seedCode.take(3))
            assertEquals(seed, SeedCode.decode(info.seedCode))
            assertEquals(dealing, SeedCode.dealing(info.seedCode.lowercase()))
        }
        for (bad in listOf("NX-0000-0000-0000-0000", "NW-0000", "")) assertThrows(IllegalArgumentException::class.java) { SeedCode.dealing(bad) }
        assertEquals(BlockDealing.RANDOM, RunInfo.daily(LocalDate.of(2026, 12, 27)).dealing)
        assertThrows(IllegalArgumentException::class.java) {
            RunInfo.daily(LocalDate.of(2026, 12, 27)).copy(dealing = BlockDealing.WEIGHTED)
        }
    }

    @Test fun rulesetTwoReferenceSequences() {
        fun sequence(mode: GameMode, seed: Long): String {
            val game = weighted(mode, seed)
            val seen = mutableListOf<String>()
            repeat(4) {
                for (slot in 0..2) seen += game.piece(slot)!!.let { it.def.id + if (it.special == SpecialTileType.NONE) "" else "+${it.special}${it.specialCell}" }
                repeat(3) { play(game) }
            }
            return seen.joinToString(" ")
        }
        assertEquals("LINE_1x5 L_3x2_B LINE_5x1 S_3x2 CORNER_2x2_BR SQUARE_3x3 J_3x2_B LINE_1x4 TROMINO_1x3 " +
            "DOT_1x1 L_3x2_B T_3x2_DOWN", sequence(GameMode.PURE, 0))
        assertEquals("TROMINO_3x1 CORNER_2x2_BL RECT_2x3 L_3x2_A+ARMOR0 SQUARE_2x2 RECT_3x2 J_3x2_A " +
            "CORNER_2x2_BL+ARMOR0 CORNER_2x2_TL CORNER_2x2_TL RECT_3x2 TROMINO_3x1+AMP1", sequence(GameMode.FLUX, 77))
    }

    @Test fun weightedRunsReplayFromAnyMove() {
        for (mode in live) for (seed in 0L until 6) {
            val random = Random(seed)
            var game = weighted(mode, seed)
            val twin = weighted(mode, seed)
            repeat(120) {
                if (game.death != null) return@repeat
                val saved = SnapshotCodec.encode(game.snapshot())
                game = GameEngine.restore(SnapshotCodec.decode(saved))
                assertEquals(BlockDealing.WEIGHTED, game.info.dealing)
                if (mode == GameMode.FLUX && it % 9 == 8) assertEquals(twin.reroll(), game.reroll())
                val turn = random.nextLong()
                assertEquals(move(twin, Random(turn)), move(game, Random(turn)))
                assertEquals((0..2).map { s -> twin.piece(s) }, (0..2).map { s -> game.piece(s) })
                assertEquals(twin.board.mask, game.board.mask)
                assertEquals(twin.snapshot().drawCounts, game.snapshot().drawCounts)
            }
        }
        val saved = SnapshotCodec.encode(weighted(GameMode.PURE, 5).snapshot())
        assertThrows("a code and its ruleset must agree", IllegalArgumentException::class.java) {
            SnapshotCodec.decode(saved.replace("NW-", "NB-"))
        }
    }

    // The promises

    @Test fun everyWeightedTrayCanBeFinished() {
        var trays = 0
        var tight = 0
        var twins = 0
        var rerolls = 0
        for (mode in live) for (seed in 0L until 60) {
            val random = Random(seed)
            val game = weighted(mode, seed)
            fun check() {
                val tray = game.tray().filterNotNull()
                trays++
                if (tray.any { places(game.board.mask.bits, it).size <= 2 }) tight++
                if (tray.map { it.def }.toSet().size < tray.size) twins++
                assertTrue("$mode $seed move ${game.moves}", oracle(game.board.copy(), tray))
            }
            check()
            while (game.death == null && game.moves < 150) {
                if (game.reroll()) {
                    rerolls++
                    check()
                }
                if (game.death != null || !move(game, random)) break
                if ((0..2).all { game.piece(it) != null }) check()
            }
        }
        println("$trays weighted trays checked against the oracle, $tight with a tight shape, $twins with a repeat, $rerolls rerolls")
        assertTrue(trays > 3000 && tight > 300 && rerolls > 20 && twins < trays / 100)
    }

    @Test fun theLookaheadAgreesWithTheRealBoard() {
        val random = Random(42)
        val ahead = TrayLookahead()
        var clears = 0
        var yes = 0
        var no = 0
        repeat(2500) { n ->
            val flux = n % 2 == 0
            // Rows and columns with one or two gaps, so that clears and chains are common.
            val board = BoardState()
            for (i in 0..63) if (random.nextInt(100) < 40 + n % 45) {
                val special = if (flux && random.nextInt(5) == 0) SpecialTileType.entries[random.nextInt(1, 5)] else SpecialTileType.NONE
                board.setCell(i, 0, special, if (special == SpecialTileType.ARMOR) random.nextInt(1, 3).toByte() else 0)
            }
            board.clear(board.detectCompletedLines().cells)
            val tray = Array<TrayPiece?>(3) {
                val def = PieceCatalog.dealt.random(random)
                if (flux && random.nextInt(3) == 0) TrayPiece(def, SpecialTileType.entries[random.nextInt(1, 5)], random.nextInt(def.cellCount))
                else TrayPiece(def)
            }
            if (n % 5 == 0) tray[random.nextInt(3)] = null
            ahead.load(board)
            val expected = oracle(board, tray.filterNotNull())
            assertEquals("board ${board.mask.bits}", expected, ahead.canFinish(tray, held(tray)))
            if (expected) yes++ else no++
            var level = 0
            val real = board.copy()
            ahead.load(board)
            for (piece in tray.filterNotNull()) {
                val at = places(real.mask.bits, piece).randomOrNull(random) ?: continue
                if (level == TrayLookahead.LAST) break
                assertTrue(real.place(piece.def, at / 8, at % 8, piece.special, piece.specialCell))
                val lines = real.detectCompletedLines()
                if (lines.count > 0) {
                    clears++
                    FluxResolver().resolve(real, lines, 1)
                }
                assertEquals(lines.count > 0, ahead.place(level++, piece, at))
                assertEquals(real.mask.bits, ahead.mask(level))
            }
        }
        println("lookahead: $yes trays with a way, $no without, $clears clears replayed")
        assertTrue(yes > 400 && no > 400 && clears > 300)
    }

    @Test fun anAlmostFullBoardStillGetsATrayWithAWayOut() {
        // One gap in every line: only the dot fits, and it opens a row and a column.
        var bits = ULong.MAX_VALUE
        for (i in 0..7) bits = bits and (1uL shl (i * 8 + 7 - i)).inv()
        val board = BoardState()
        for (i in 0..63) if ((bits shr i) and 1uL != 0uL) board.setCell(i, 0, SpecialTileType.NONE, 0)
        val seen = mutableSetOf<String>()
        for (seed in 0L until 200) for (which in listOf(0b111, 0b101, 0b010)) {
            val slots = arrayOfNulls<TrayPiece>(3)
            val dealer = WeightedTrayGenerator(seed, GameMode.PURE)
            dealer.deal(slots, which, board)
            assertEquals(which, held(slots))
            assertEquals(which.countOneBits().toLong(), dealer.save().draws)
            assertTrue(oracle(board, slots.filterNotNull()))
            slots.filterNotNull().forEach { seen += it.def.id }
        }
        assertTrue("variety survives even here: ${seen.size}", seen.size >= 20)
    }

    @Test fun shapesComeUpByWeightAndRoom() {
        val total = PieceCatalog.dealt.sumOf { it.weight }
        assertTrue(PieceCatalog.dealt.all { it.weight in 2..6 })
        assertTrue(PieceCatalog.all.filter { it !in PieceCatalog.dealt }.all { it.weight == 0 })
        fun firsts(board: BoardState): Map<PieceDef, Int> {
            val dealer = WeightedTrayGenerator(9, GameMode.PURE)
            val slots = arrayOfNulls<TrayPiece>(3)
            return List(60_000) {
                dealer.deal(slots, 0b111, board)
                slots[0]!!.def
            }.groupingBy { it }.eachCount()
        }
        val open = firsts(BoardState())
        for (def in PieceCatalog.dealt) assertEquals(def.id, def.weight.toDouble() / total, open.getValue(def) / 60_000.0, .005)
        // One free 4x4 corner and a gap in every other line. A big square has 4 of 36 places, under the
        // quarter that keeps full weight.
        val crowded = BoardState()
        for (i in 0..63) if (!(i / 8 < 4 && i % 8 < 4 || i / 8 == i % 8)) crowded.setCell(i, 0, SpecialTileType.NONE, 0)
        val square = PieceCatalog["SQUARE_3x3"]
        assertEquals(4, crowded.findAllValidPlacements(square).countOneBits())
        assertEquals(0, crowded.detectCompletedLines().count)
        val now = firsts(crowded)
        // Measured against the dot, which has all the room it wants on both boards.
        val dot = PieceCatalog["DOT_1x1"]
        fun Map<PieceDef, Int>.share() = getOrDefault(square, 0).toDouble() / getValue(dot)
        assertTrue("rarer when it barely fits: ${now.share()} from ${open.share()}", now.share() in .05..open.share() * .6)
        for ((def, _) in now) assertNotEquals("${def.id} has room", 0uL, crowded.findAllValidPlacements(def))
    }

    @Test fun theDealSeesNothingButTheBoard() {
        for (seed in 0L until 40) {
            val game = weighted(GameMode.BLITZ, seed)
            repeat(6) { check(play(game)) }
            val state = game.snapshot()
            // Another score, streak, history and clock over the same board and stream.
            val other = state.copy(totals = state.totals.copy(score = 90_000, lines = 400, maxStreak = 30, activePlayMs = 9_000_000),
                comboStreak = 12, streakMovesRemaining = 3, blitzRemainingMs = 700)
            val (a, b) = listOf(state, other).map { GameEngine.restore(it).also { g -> repeat(3) { check(play(g)) } } }
            assertEquals((0..2).map(a::piece), (0..2).map(b::piece))
        }
    }

    // Cost

    @Test fun weightedDealsAllocateNothingAndStayQuick() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        fun measure(mode: GameMode): Long {
            val games = Array(500) { weighted(mode, it.toLong()) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) {
                repeat(6) { check(play(game)) }
                check(game.death == null)
            }
            return bean.currentThreadAllocatedBytes - start
        }
        for (mode in live) {
            repeat(8) { measure(mode) }
            val bytes = (1..3).minOf { measure(mode) }
            println("$mode allocated $bytes bytes in 3000 weighted placements")
            assertEquals(0L, bytes)
        }
        // Real crowded boards, where the search has the most to do.
        val random = Random(1)
        val boards = mutableListOf<BoardState>()
        var seed = 0L
        while (boards.size < 4000) {
            val game = weighted(if (seed % 2 == 0L) GameMode.PURE else GameMode.FLUX, seed++)
            while (game.death == null && move(game, random)) if (game.board.mask.bits.countOneBits() >= 28) boards += game.board.copy()
        }
        val dealer = WeightedTrayGenerator(3, GameMode.FLUX)
        val slots = arrayOfNulls<TrayPiece>(3)
        val start = bean.currentThreadAllocatedBytes
        val times = LongArray(4000) { i ->
            val from = System.nanoTime()
            dealer.deal(slots, 0b111, boards[i])
            System.nanoTime() - from
        }
        println("4000 crowded weighted deals allocated ${bean.currentThreadAllocatedBytes - start - 4000 * 8 - 16} bytes")
        times.sort()
        println("crowded weighted deals (ms) mean=${times.average() / 1e6} p99=${times[3959] / 1e6} max=${times.last() / 1e6}")
        assertTrue(times.average() / 1e6 < .5 && times[3959] / 1e6 < 2.0)
    }
}
