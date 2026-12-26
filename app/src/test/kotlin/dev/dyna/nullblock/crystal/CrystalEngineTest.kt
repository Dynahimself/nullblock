package dev.dyna.nullblock.crystal

import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.crystal.CrystalSpecial.*
import dev.dyna.nullblock.engine.SplitMix64
import java.lang.management.ManagementFactory
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class CrystalEngineTest {
    private val rng get() = CrystalRng(77, CrystalMode.CLASSIC)

    private fun resolve(board: CrystalBoard, from: Int, to: Int, mode: CrystalMode = CrystalMode.CLASSIC): CrystalResolver {
        val start = Reference(board)
        assertFalse("fixture already matches", board.hasMatch)
        assertTrue("fixture swap is illegal", board.isValidSwap(from, to))
        val result = CrystalResolver(mode)
        result.swap(board, CrystalRng(77, mode), from, to)
        replay(start, result, board)
        return result
    }

    private fun replay(start: Reference, result: CrystalResolver, after: CrystalBoardView): Reference {
        for (event in result.events) start.play(event)
        assertTrue("playback differs from the board", start.matches(after))
        assertEquals(result.points, result.events.sumOf { it.points })
        assertEquals(result.cleared, result.events.sumOf { it.cleared.countOneBits() })
        assertEquals(result.clearedMask, result.events.fold(0uL) { all, e -> all or e.cleared })
        assertEquals(result.cleared, CrystalColor.entries.sumOf { result.clearedOf(it) })
        assertEquals(result.depth, result.events.maxOf { it.depth })
        assertFalse(after.hasMatch)
        return start
    }

    // Fairness

    @Test fun openingsAreStableSolvableAndReproducible() {
        val salts = CrystalMode.entries.map { it.salt }
        assertEquals(salts.size, salts.toSet().size)
        for (mode in CrystalMode.entries) {
            val seen = IntArray(6)
            for (seed in 0L until 50) {
                val info = crystalInfo(mode, seed)
                val board = CrystalEngine(info).board
                val reference = Reference(board)
                assertTrue(reference.runs().isEmpty())
                assertTrue(reference.swaps().isNotEmpty())
                assertTrue((0..63).all { reference.kind[it] == NONE })
                assertTrue(reference.matches(CrystalEngine(info.copy(runId = "again")).board))
                for (hue in reference.hue) seen[hue]++
                if (mode != CrystalMode.DAILY) for (other in CrystalMode.entries - mode - CrystalMode.DAILY) {
                    assertFalse(reference.matches(CrystalEngine(CrystalRunInfo(other, seed)).board))
                }
            }
            // 3,200 cells per mode. Six sigma around a uniform share.
            for (hue in 0 until mode.hues) assertEquals(3200.0 / mode.hues, seen[hue].toDouble(), 140.0)
            assertTrue((mode.hues until 6).all { seen[it] == 0 })
        }
        assertEquals(CrystalRunInfo.daily(LocalDate.of(2026, 12, 25)).seedCode, "NB-E087-185C-3FAA-FBB3")
        assertThrows(IllegalArgumentException::class.java) { CrystalRunInfo(CrystalMode.DAILY, 5) }
    }

    @Test fun ruleset1ReferenceBoards() {
        fun opening(info: CrystalRunInfo) = CrystalEngine(info).board.let { b -> (0..23).joinToString("") { "${b.color(it)}" } }
        // Frozen. A change here breaks every shared seed, daily board and saved replay.
        val boards = listOf(CrystalRunInfo(CrystalMode.CLASSIC, 0), CrystalRunInfo.daily(LocalDate.of(2026, 12, 25)),
            CrystalRunInfo(CrystalMode.ZEN, -1), CrystalRunInfo(CrystalMode.BLITZ, 42), CrystalRunInfo(CrystalMode.ARCANE, 42)).map(::opening)
        println("CRYSTAL openings $boards")
        assertEquals(REFERENCE, boards)
        // The published recipe, followed by hand.
        for (mode in CrystalMode.entries) for (seed in 0L until 20) {
            val info = crystalInfo(mode, seed)
            val random = SplitMix64(info.seed xor mode.salt)
            val board = CrystalBoard()
            do {
                for (i in 0..63) {
                    val free = (0 until mode.hues).filterNot { hue ->
                        i % 8 >= 2 && board.color(i - 1) == hue && board.color(i - 2) == hue ||
                            i >= 16 && board.color(i - 8) == hue && board.color(i - 16) == hue
                    }
                    board.set(i, free[random.bounded(free.size)])
                }
            } while (Reference(board).swaps().isEmpty())
            assertTrue(Reference(board).matches(CrystalEngine(info).board))
        }
    }

    /** The heart of the fairness claim: nothing the player does can change what falls next. */
    @Test fun dropsAreAFunctionOfSeedModeAndIndexOnly() {
        for (mode in CrystalMode.entries) {
            val streams = List(4) { player ->
                val game = CrystalEngine(crystalInfo(mode, 9))
                val random = Random(player)
                val drops = mutableListOf<Int>()
                while (!game.isOver && game.moves < 30) {
                    val start = Reference(game.board)
                    assertTrue(randomMove(game, random))
                    // Abilities inside randomMove draw too, so only follow ability-free modes here.
                    if (mode == CrystalMode.ARCANE) continue
                    for (e in game.events) start.play(e)
                    drops += start.dropped
                }
                assertTrue(mode == CrystalMode.ARCANE || drops.size.toLong() == game.snapshot().rng.dropped)
                drops
            }
            val shared = streams.minOf { it.size }
            for (s in streams) assertEquals(streams[0].take(shared), s.take(shared))
        }
        // The published recipe, redone from scratch: skip the opening draws, then read hues.
        val rng = CrystalRng(31, CrystalMode.ZEN)
        rng.open(CrystalBoard())
        val stream = SplitMix64(rng.save().drops)
        repeat(500) { assertEquals(stream.bounded(6), rng.next()) }
    }

    // Swaps

    @Test fun swapFinderAndCraftTierAgreeWithTheReference() {
        val random = Random(12)
        val swaps = CrystalSwaps()
        var tiers = 0
        repeat(400) { round ->
            val board = CrystalBoard()
            CrystalRng(random.nextLong(), CrystalMode.entries[round % 5]).open(board)
            repeat(round % 7) { board.set(random.nextInt(64), random.nextInt(5), CrystalSpecial.entries[1 + random.nextInt(4)]) }
            if (board.hasMatch) return@repeat
            val reference = Reference(board)
            val expected = reference.swaps()
            val found = mutableListOf<Pair<Int, Int>>()
            board.findAllValidSwaps(swaps).forEach { a, b -> found += a to b }
            assertEquals(expected.toSet(), found.toSet())
            assertEquals(expected.size, swaps.count)
            for (a in 0..63) for (b in 0..63) {
                val tier = reference.tier(a, b)
                assertEquals(tier >= 0, board.isValidSwap(a, b))
                assertEquals("$a to $b", tier, CrystalMoveAnalyzer.craftTier(board, a, b))
                if (tier > 0) tiers++
            }
            assertEquals(expected.maxOfOrNull { (a, b) -> reference.tier(a, b) } ?: 0, CrystalMoveAnalyzer.bestCraft(board, swaps))
        }
        assertTrue(tiers > 200)
    }

    @Test fun illegalActionsChangeNothing() {
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ARCANE, 3))
        val before = CrystalSnapshotCodec.encode(game.snapshot())
        val legal = Reference(game.board).swaps()
        for (a in -1..64) for (b in listOf(a - 9, a - 8, a - 1, a, a + 1, a + 2, a + 7, a + 8, a + 16)) {
            if (a to b !in legal && b to a !in legal) assertFalse("$a to $b", game.swap(a, b))
        }
        assertFalse(game.shatter(5) || game.transmute(5) || game.shatter(-1))
        assertEquals(before, CrystalSnapshotCodec.encode(game.snapshot()))
        assertTrue(game.events.isEmpty())
    }

    @Test fun ordinaryBoardsShuffleFarBelowTheRecolourLimit() {
        val random = Random(8)
        for (mode in listOf(CrystalMode.CLASSIC, CrystalMode.ARCANE)) {
            var legal = 0
            val samples = 40_000
            val board = CrystalBoard()
            repeat(samples) { n ->
                if (n % 100 == 0) CrystalRng(n.toLong(), mode).open(board)
                val hues = List(64, board::color).shuffled(random)
                val trial = CrystalBoard()
                for (i in 0..63) trial.set(i, hues[i])
                if (!trial.hasMatch && trial.hasSwap) legal++
            }
            println("AUDIT crystal shuffle $mode: ${legal * 100.0 / samples}% of permutations are legal")
            assertTrue("$legal", legal * 100 > samples)
        }
    }

    // Crafting. The mover always arrives on cell 35, from below unless the shape needs that cell.

    private fun craft(vararg cells: Int, expected: ULong, special: CrystalSpecial, from: Int = 43) {
        val board = quietBoard(from to 5, *cells.map { it to 5 }.toTypedArray())
        val result = resolve(board, from, 35)
        val pop = result.events.filterIsInstance<CrystalFxEvent.MatchPop>().first { it.depth == 1 }
        assertEquals(CrystalColor.QUARTZ, pop.color)
        assertEquals(expected, pop.cells)
        assertEquals(20L * expected.countOneBits(), pop.points)
        assertEquals(CrystalColor.QUARTZ.ordinal, result.leadColor)
        val spawn = result.events.filterIsInstance<CrystalFxEvent.SpecialSpawn>().filter { it.depth == 1 }
        if (special == NONE) return assertTrue(spawn.isEmpty())
        assertEquals(35, spawn.single().cell)
        assertEquals(special, spawn.single().special)
        assertEquals(CrystalFairnessSpec.craftBonus(special).toLong(), spawn.single().points)
        assertTrue(result.crafted(special) >= 1)
        assertTrue(result.createdMask and (1 shl (special.ordinal - 1)) != 0)
    }

    @Test fun everyMatchShapeCraftsItsSpecialOnTheSwappedCell() {
        val row = cellsOf(33, 34, 35, 36)
        craft(33, 34, expected = cellsOf(33, 34, 35), special = NONE)
        craft(19, 27, expected = cellsOf(19, 27, 35), special = NONE)
        craft(33, 34, 36, expected = row, special = BEAM_H)
        craft(34, 36, 37, expected = cellsOf(34, 35, 36, 37), special = BEAM_H)
        craft(19, 27, 43, expected = cellsOf(19, 27, 35, 43), special = BEAM_V, from = 36)
        craft(27, 43, 51, expected = cellsOf(27, 35, 43, 51), special = BEAM_V, from = 34)
        craft(33, 34, 36, 37, expected = row or cellsOf(37), special = PRISM)
        craft(19, 27, 43, 51, expected = cellsOf(19, 27, 35, 43, 51), special = PRISM, from = 36)
        // Corner, tee and the longer arms.
        craft(33, 34, 19, 27, expected = cellsOf(33, 34, 35, 19, 27), special = NOVA)
        craft(34, 36, 19, 27, expected = cellsOf(34, 35, 36, 19, 27), special = NOVA)
        craft(33, 34, 36, 19, 27, expected = row or cellsOf(19, 27), special = NOVA)
        // A five beats the crossing it is part of, in either direction.
        craft(33, 34, 36, 37, 19, 27, expected = row or cellsOf(37, 19, 27), special = PRISM)
        craft(19, 27, 43, 51, 33, 34, expected = cellsOf(19, 27, 35, 43, 51, 33, 34), special = PRISM, from = 36)
    }

    @Test fun bothSwappedCrystalsCanMatchAtOnce() {
        // 35 leaves for a row of hue 4 on row 5 while hue 5 completes a four on row 4.
        val board = quietBoard(43 to 5, 33 to 5, 34 to 5, 36 to 5, 35 to 4, 41 to 4, 42 to 4, 44 to 4)
        val result = resolve(board, 43, 35)
        val pops = result.events.filterIsInstance<CrystalFxEvent.MatchPop>().filter { it.depth == 1 }
        assertEquals(setOf(cellsOf(33, 34, 35, 36), cellsOf(41, 42, 43, 44)), pops.map { it.cells }.toSet())
        assertEquals(setOf(35, 43), result.events.filterIsInstance<CrystalFxEvent.SpecialSpawn>().filter { it.depth == 1 }
            .map { it.cell }.toSet())
    }

    @Test fun oneSwapCanForgeAPrismAndANovaTogether() {
        // Hue 5 completes a five on row 4 while hue 4 lands on the corner of an L right below it.
        val board = quietBoard(43 to 5, 33 to 5, 34 to 5, 36 to 5, 37 to 5, 35 to 4, 41 to 4, 42 to 4, 51 to 4,
            59 to 4, 44 to 5)
        val step = resolve(board, 43, 35).events.filter { it.depth == 1 }
        assertEquals(setOf(cellsOf(33, 34, 35, 36, 37), cellsOf(41, 42, 43, 51, 59)),
            step.filterIsInstance<CrystalFxEvent.MatchPop>().map { it.cells }.toSet())
        assertEquals(setOf(Triple(35, PRISM, CrystalColor.QUARTZ), Triple(43, NOVA, CrystalColor.AMETHYST)),
            step.filterIsInstance<CrystalFxEvent.SpecialSpawn>().map { Triple(it.cell, it.special, it.color) }.toSet())
        // Both outlive the step that made them and fall with their columns.
        val drop = step.filterIsInstance<CrystalFxEvent.GravityDrop>().single()
        assertEquals(mapOf(PRISM to 51, NOVA to 59), (0..63).filter { drop.special(it) != NONE }.associateBy(drop::special))
    }

    @Test fun cascadesCraftOnTheRunCentreOrCrossing() {
        fun settle(shattered: Int, placed: List<Int>): CrystalResolver {
            val board = quietBoard(*placed.map { it to 5 }.toTypedArray())
            val start = Reference(board)
            val result = CrystalResolver(CrystalMode.CLASSIC)
            result.shatter(board, CrystalRng(5, CrystalMode.CLASSIC), shattered)
            replay(start, result, board)
            return result
        }
        fun fall(vararg placed: Int, shattered: Int = 35): CrystalFxEvent.SpecialSpawn {
            // Destroying cell 35 drops column 3 by one onto a waiting shape.
            val spawn = settle(shattered, placed.toList()).events.filterIsInstance<CrystalFxEvent.SpecialSpawn>().first()
            assertEquals(2, spawn.depth)
            assertEquals(CrystalFairnessSpec.craftBonus(spawn.special) * 3L / 2, spawn.points)
            return spawn
        }
        fall(33, 34, 36, 27).let { assertEquals(BEAM_H to 34, it.special to it.cell) }
        fall(33, 34, 36, 37, 27).let { assertEquals(PRISM to 35, it.special to it.cell) }
        // A full plus can only form by falling: a swap always arrives from one of its arms.
        fall(34, 36, 43, 27, 19).let { assertEquals(NOVA to 35, it.special to it.cell) }
        fall(27, 19, 43, 51).let { assertEquals(BEAM_V to 35, it.special to it.cell) }
        // Longer than any swap can build: the earlier middle of an even run.
        fall(1, 2, 3, 4, 5, 6, shattered = 63).let { assertEquals(PRISM to 3, it.special to it.cell) }
        // Two stacked threes touch but never cross, so they are one group and craft nothing.
        val block = settle(63, listOf(1, 2, 3, 9, 10, 11)).events.filter { it.depth == 2 }
        assertEquals(cellsOf(1, 2, 3, 9, 10, 11), (block.first() as CrystalFxEvent.MatchPop).cells)
        assertTrue(block.none { it is CrystalFxEvent.SpecialSpawn && it.color == CrystalColor.QUARTZ })
    }

    @Test fun aSpecialOnTheForgingCellFiresFirstAndTheNewOneSurvives() {
        val board = quietBoard(43 to 5, 33 to 5, 34 to 5, 36 to 5, specials = mapOf(43 to BEAM_V, 34 to BEAM_H))
        val result = resolve(board, 43, 35)
        val step = result.events.filter { it.depth == 1 }
        val beams = step.filterIsInstance<CrystalFxEvent.BeamFire>()
        assertEquals(setOf(35 to false, 34 to true), beams.map { it.origin to it.horizontal }.toSet())
        assertEquals(cellsWhere { r, c -> c == 3 || r == 4 }, beams.fold(0uL) { all, e -> all or e.cells })
        val drop = step.filterIsInstance<CrystalFxEvent.GravityDrop>().single()
        assertEquals("the forged beam stayed and fell with its column", 1,
            (0..63).count { drop.special(it) == BEAM_H && drop.fromRow(it) == 4 && it % 8 == 3 })
    }

    // Blasts and combos

    private fun combo(from: Int, to: Int, first: CrystalSpecial, second: CrystalSpecial, kind: MegaComboKind, cells: ULong) {
        val board = quietBoard(specials = mapOf(from to first, to to second))
        val result = resolve(board, from, to)
        val event = result.events[1] as CrystalFxEvent.MegaCombo
        assertEquals(kind, event.kind)
        assertEquals(kind, result.combo)
        assertEquals(from to to, event.from to event.to)
        assertEquals("$kind at $to", cells, event.cells)
        assertEquals(cells, event.cleared)
        assertEquals(CrystalFairnessSpec.comboBonus(kind) + 20L * cells.countOneBits(), event.points)
        assertEquals(2, result.events.count { it.depth == 1 && it !is CrystalFxEvent.GravityDrop })
        assertTrue(result.triggeredCount >= 2)
    }

    @Test fun singleBlastsClipAtEveryEdge() {
        for (cell in 0..63) for (special in listOf(BEAM_H, BEAM_V, NOVA)) {
            val board = quietBoard(specials = mapOf(cell to special))
            val start = Reference(board)
            val result = CrystalResolver(CrystalMode.CLASSIC)
            result.shatter(board, CrystalRng(cell.toLong(), CrystalMode.CLASSIC), cell)
            replay(start, result, board)
            val blast = result.events[1]
            val expected = cellsWhere { r, c ->
                when (special) {
                    BEAM_H -> r == cell / 8
                    BEAM_V -> c == cell % 8
                    else -> r in cell / 8 - 1..cell / 8 + 1 && c in cell % 8 - 1..cell % 8 + 1
                }
            }
            assertEquals("$special on $cell", expected, blast.cells)
            assertEquals(expected and (1uL shl cell).inv(), blast.cleared)
            assertEquals(CrystalFairnessSpec.triggerBonus(special) + 20L * (expected.countOneBits() - 1), blast.points)
        }
    }

    @Test fun beamAndNovaCombosHaveExactFootprints() {
        for ((from, to) in listOf(34 to 35, 43 to 35, 1 to 0, 8 to 0, 62 to 63, 55 to 63, 15 to 7, 48 to 56, 24 to 32)) {
            val r = to / 8
            val c = to % 8
            val cross = cellsWhere { y, x -> y == r || x == c }
            val wide = cellsWhere { y, x -> y in r - 1..r + 1 || x in c - 1..c + 1 }
            val five = cellsWhere { y, x -> y in r - 2..r + 2 && x in c - 2..c + 2 }
            for (a in listOf(BEAM_H, BEAM_V)) {
                for (b in listOf(BEAM_H, BEAM_V)) combo(from, to, a, b, MegaComboKind.CROSS_CLEAVE, cross)
                combo(from, to, a, NOVA, MegaComboKind.HYPER_CROSS, wide)
                combo(from, to, NOVA, a, MegaComboKind.HYPER_CROSS, wide)
            }
            combo(from, to, NOVA, NOVA, MegaComboKind.SUPERNOVA, five)
        }
    }

    @Test fun totalAnnihilationIsOneSweepEvenThroughOtherSpecials() {
        val others = mapOf(2 to NOVA, 20 to BEAM_H, 41 to PRISM, 63 to BEAM_V)
        val board = quietBoard(specials = mapOf(34 to PRISM, 35 to PRISM) + others)
        val result = resolve(board, 34, 35)
        val step = result.events.filter { it.depth == 1 }
        assertEquals(listOf(CrystalFxEvent.Swap::class, CrystalFxEvent.MegaCombo::class, CrystalFxEvent.GravityDrop::class),
            step.map { it::class })
        val sweep = step[1] as CrystalFxEvent.MegaCombo
        assertEquals(ULong.MAX_VALUE, sweep.cleared)
        assertNull(sweep.color)
        assertEquals(1000L + 64 * 20 + 60 + 40 + 100 + 40, sweep.points)
        assertTrue(result.triggeredCount >= 6)
        assertEquals(15, result.triggeredMask)
        assertTrue((0..63).all { (step[2] as CrystalFxEvent.GravityDrop).fromRow(it) < 0 })
    }

    /** Every turned crystal goes off once, by its fuse or because a neighbour reached it first. */
    private fun storm(prism: Int, partner: Int, special: CrystalSpecial, hue: Int, extra: Map<Int, CrystalSpecial> = emptyMap()): CrystalResolver {
        for (dragPrism in listOf(true, false)) {
            val board = quietBoard(partner to hue, specials = mapOf(prism to PRISM, partner to special) + extra)
            val from = if (dragPrism) prism else partner
            val to = if (dragPrism) partner else prism
            // The pair trades places before it blows, so the partner ends up where the prism was.
            val expected = (cellsOf(*(0..63).filter { it != prism && it != partner && board.color(it) == hue &&
                board.special(it) != PRISM }.toIntArray())) or (1uL shl prism)
            val result = resolve(board, from, to)
            val event = result.events[1] as CrystalFxEvent.MegaCombo
            assertEquals(if (special == NOVA) MegaComboKind.PRISM_NOVA else MegaComboKind.PRISM_STORM, event.kind)
            assertEquals(expected, event.transformed)
            assertEquals(hue, event.color!!.ordinal)
            assertEquals(1uL shl partner, event.cleared)
            val fired = result.events.filter { it.depth == 1 && (it is CrystalFxEvent.BeamFire || it is CrystalFxEvent.NovaDetonate) }
            val origins = fired.map { if (it is CrystalFxEvent.BeamFire) it.origin else (it as CrystalFxEvent.NovaDetonate).origin }
            assertEquals("each fires exactly once", origins.size, origins.toSet().size)
            assertTrue(origins.containsAll(expected.cells()))
            if (special.isBeam) {
                val turned = expected.cells()
                val directions = turned.map { (event.vertical shr it) and 1uL != 0uL }
                assertTrue("alternating", directions.zipWithNext().all { it.first != it.second })
                assertEquals("the partner keeps its direction", special == BEAM_V, directions[turned.indexOf(prism)])
                for (e in fired.filterIsInstance<CrystalFxEvent.BeamFire>()) if (e.origin in turned) {
                    assertEquals(directions[turned.indexOf(e.origin)], !e.horizontal)
                }
            }
            for (e in fired) {
                val origin = if (e is CrystalFxEvent.BeamFire) e.origin else (e as CrystalFxEvent.NovaDetonate).origin
                val ring = maxOf(kotlin.math.abs(origin / 8 - to / 8), kotlin.math.abs(origin % 8 - to % 8), 1)
                if ((expected shr origin) and 1uL == 0uL) continue
                val striker = result.events.firstOrNull { it !== e && it.depth == 1 && (it.cleared shr origin) and 1uL != 0uL }
                if (striker == null) assertEquals("$origin burns with its ring", ring, e.wave) else {
                    assertEquals("$origin goes off right after the blast that hit it", striker.wave + 1, e.wave)
                    assertTrue("a fuse waited past its ring", striker.wave <= ring)
                }
            }
            if (!dragPrism) return result
        }
        error("unreachable")
    }

    @Test fun prismCombosTurnAndFireEveryCrystalOfTheHue() {
        for (hue in 0..4) for ((prism, partner) in listOf(35 to 36, 0 to 8, 63 to 62)) {
            storm(prism, partner, BEAM_H, hue)
            storm(prism, partner, BEAM_V, hue)
            storm(prism, partner, NOVA, hue)
        }
        // Existing specials of the hue turn as well. Prisms have no hue and only chain.
        storm(35, 36, BEAM_V, 2, mapOf(2 to NOVA, 60 to PRISM))
    }

    @Test fun prismCombosWithNoOtherCrystalOfTheHue() {
        // The quiet board uses hues 0 to 4, so hue 5 exists on the partner alone.
        for (special in listOf(BEAM_H, BEAM_V)) {
            val step = storm(35, 36, special, 5).events.filter { it.depth == 1 }
            assertEquals(1, (step[1] as CrystalFxEvent.MegaCombo).transformed.countOneBits())
            val beam = step.filterIsInstance<CrystalFxEvent.BeamFire>().single()
            assertEquals(special == BEAM_H, beam.horizontal)
            assertEquals(8, beam.cells.countOneBits())
        }
        val nova = storm(0, 1, NOVA, 5).events.filterIsInstance<CrystalFxEvent.NovaDetonate>().first()
        assertEquals("clipped in the corner", cellsOf(0, 1, 8, 9), nova.cells)
    }

    @Test fun prismOnAPlainCrystalZapsItsHueAndChains() {
        val board = quietBoard(specials = mapOf(35 to PRISM, 9 to BEAM_H))
        val hue = board.color(36)
        val nova = (0..63).last { board.color(it) == hue && it != 36 && board.special(it) == NONE }
        board.set(nova, hue, NOVA)
        val all = (0..63).filter { board.color(it) == hue && it != 36 && board.special(it) != PRISM }
        val result = resolve(board, 35, 36)
        val zap = result.events[1] as CrystalFxEvent.PrismZap
        assertEquals(36, zap.origin)
        assertEquals(hue, zap.color.ordinal)
        assertEquals(cellsOf(35, 36, *all.toIntArray()), zap.cells)
        assertEquals(zap.cells, zap.cleared)
        val blast = result.events.filterIsInstance<CrystalFxEvent.NovaDetonate>().first { it.depth == 1 }
        assertEquals(nova, blast.origin)
        assertEquals(1, blast.wave)
        assertEquals(cellsWhere { r, c -> r in nova / 8 - 1..nova / 8 + 1 && c in nova % 8 - 1..nova % 8 + 1 }, blast.cells)
        assertEquals(hue, result.leadColor)
        assertEquals(MegaComboKind.NONE, result.combo)
    }

    @Test fun chainedPrismZapsTheHueThatForgedIt() {
        // The beam on 33 joins the match, sweeps row 4 and reaches the prism on 39.
        val board = quietBoard(43 to 5, 33 to 5, 34 to 5, 39 to 2, specials = mapOf(33 to BEAM_H, 39 to PRISM))
        val result = resolve(board, 43, 35)
        val beam = result.events.filterIsInstance<CrystalFxEvent.BeamFire>().first()
        val zap = result.events.filterIsInstance<CrystalFxEvent.PrismZap>().first()
        assertEquals(cellsWhere { r, _ -> r == 4 }, beam.cells)
        assertEquals(1 to 2, beam.wave to zap.wave)
        assertEquals(CrystalColor.EMERALD, zap.color)
        assertEquals(39, zap.origin)
        assertTrue(zap.cleared.countOneBits() >= 8)
    }

    @Test fun cyclicChainsTerminate() {
        // Nothing but specials. Every blast reaches others that reach back.
        for (kinds in listOf(listOf(BEAM_H, BEAM_V), listOf(NOVA, PRISM), CrystalSpecial.entries.drop(1))) {
            val board = quietBoard(specials = (0..63).associateWith { kinds[(it / 8 + it) % kinds.size] })
            val result = resolve(board, 27, 28)
            val step = result.events.filter { it.depth == 1 }
            assertEquals(64, step.sumOf { it.cleared.countOneBits() })
            assertTrue(step.maxOf { it.wave } <= 64)
        }
    }

    // Whole runs

    @Test fun fiftySeedsInEveryModeReplayExactlyFromTheirEvents() {
        val random = Random(2)
        var deepest = 0
        var shuffles = 0
        val combos = mutableSetOf<MegaComboKind>()
        val metrics = CrystalMetrics()
        for (mode in CrystalMode.entries) for (seed in 0L until 50) {
            val game = CrystalEngine(crystalInfo(mode, seed))
            val limit = if (mode == CrystalMode.ZEN) 90 else 40
            while (!game.isOver && game.moves < limit) {
                if (mode == CrystalMode.ARCANE) spend(game, random)
                val before = Reference(game.board)
                val score = game.score
                val swaps = before.swaps()
                val (from, to) = swaps.random(random).let { if (random.nextBoolean()) it else it.second to it.first }
                val tier = before.tier(from, to)
                val best = swaps.maxOf { (a, b) -> before.tier(a, b) }
                assertTrue(game.swap(from, to))
                val move = game.lastMove
                val pre = before.kind[from] to before.kind[to]
                for (e in game.events) before.play(e)
                assertTrue(before.matches(game.board))
                assertTrue(before.runs().isEmpty())
                val after = before.swaps().size
                assertTrue(after > 0)
                assertEquals(score + move.points, game.score)
                assertEquals(move.points, game.events.sumOf { it.points })
                val seen = game.events
                metrics.cascadeDepth = seen.maxOf { it.depth }
                metrics.crystalsCleared = seen.sumOf { it.cleared.countOneBits() }
                val made = seen.filterIsInstance<CrystalFxEvent.SpecialSpawn>().map { it.special }
                metrics.specialsCreatedMask = made.fold(0) { bits, s -> bits or (1 shl (s.ordinal - 1)) }
                metrics.specialsCreatedCount = made.size
                metrics.megaComboKind = seen.filterIsInstance<CrystalFxEvent.MegaCombo>().singleOrNull()?.kind ?: MegaComboKind.NONE
                metrics.validSwapsAfter = after
                metrics.bestAvailableCraftBefore = best
                metrics.missedSpecialCraft = best > tier
                val triggered = triggered(seen, pre)
                metrics.specialsTriggeredCount = triggered.size
                metrics.specialsTriggeredMask = triggered.fold(0) { bits, s -> bits or (1 shl (s.ordinal - 1)) }
                assertEquals(metrics, move.metrics)
                deepest = maxOf(deepest, metrics.cascadeDepth)
                if (move.shuffled) shuffles++
                combos += metrics.megaComboKind
            }
            val total = game.snapshot()
            assertEquals(total.totals.crystals, total.colorCounts.sum())
            assertTrue((0..63).all { game.board.color(it) < mode.hues })
        }
        println("CRYSTAL random play: deepest cascade $deepest, $shuffles deadlock shuffles, combos ${combos.sorted()}")
        // Two neighbouring prisms are too rare for random play and have their own test.
        assertEquals(MegaComboKind.entries - MegaComboKind.TOTAL_ANNIHILATION, combos.sorted())
        assertTrue(deepest >= 6 && shuffles > 0)
    }

    private fun spend(game: CrystalEngine, random: Random) {
        val before = Reference(game.board)
        val points = game.score
        val charge = game.charge
        val cell = random.nextInt(64)
        if (charge >= 65 && random.nextBoolean()) {
            val plain = before.kind[cell] == NONE
            assertEquals(plain, game.transmute(cell))
            if (!plain) return
            assertEquals(charge - 65 + CrystalFairnessSpec.transmuteMomentum, game.charge)
            assertEquals(CrystalFairnessSpec.transmuteDefault(cell), game.board.special(cell))
        } else if (charge >= 40 && random.nextBoolean()) {
            assertTrue(game.shatter(cell))
            assertEquals("a shatter never recharges the meter", charge - 40, game.charge)
        } else return
        for (e in game.events) before.play(e)
        assertTrue(before.matches(game.board))
        assertEquals(points + game.events.sumOf { it.points }, game.score)
    }

    /** Read from the events alone: each blast is one special, a combo also spends the [pair] or its prism. */
    private fun triggered(events: List<CrystalFxEvent>, pair: Pair<CrystalSpecial, CrystalSpecial>) = events.flatMap { e ->
        when (e) {
            is CrystalFxEvent.BeamFire -> listOf(if (e.horizontal) BEAM_H else BEAM_V)
            is CrystalFxEvent.NovaDetonate -> listOf(NOVA)
            is CrystalFxEvent.PrismZap -> listOf(PRISM)
            is CrystalFxEvent.MegaCombo -> if (e.transformed != 0uL) listOf(PRISM) else pair.toList()
            else -> emptyList()
        }
    }

    @Test fun deadlockShuffleKeepsEveryCrystalAndIsDeterministic() {
        // Diagonal stripes of five hues never have a legal swap.
        fun locked() = quietBoard(specials = mapOf(0 to BEAM_H, 37 to NOVA))
        assertTrue(Reference(locked()).swaps().isEmpty())
        val source = IntArray(64)
        for (seed in 0L until 200) {
            val board = locked()
            val start = Reference(board)
            val rng = CrystalRng(seed, CrystalMode.CLASSIC)
            val drops = rng.save().drops
            rng.shuffle(board, source)
            val after = Reference(board)
            assertTrue(after.runs().isEmpty())
            assertTrue(after.swaps().isNotEmpty())
            for (i in 0..63) assertEquals(start.hue[source[i]] to start.kind[source[i]], after.hue[i] to after.kind[i])
            assertEquals("later drops are unaffected", drops, rng.save().drops)
            val again = locked()
            CrystalRng(seed, CrystalMode.CLASSIC).shuffle(again, IntArray(64))
            assertTrue(after.matches(again))
        }
        // One hue on every cell has no legal order at all. The shuffle still has to come back.
        val flat = CrystalBoard()
        for (i in 0..63) flat.set(i, 3)
        rng.shuffle(flat, source)
        assertTrue(Reference(flat).runs().isEmpty() && Reference(flat).swaps().isNotEmpty())
    }

    @Test fun budgetsClocksAndEndings() {
        for (mode in listOf(CrystalMode.CLASSIC, CrystalMode.DAILY, CrystalMode.ARCANE)) {
            val budget = if (mode == CrystalMode.ARCANE) 35 else 30
            val game = CrystalEngine(crystalInfo(mode, 4))
            assertEquals(budget, game.movesRemaining)
            assertEquals(budget, game.snapshot().movesRemaining)
            val random = Random(1)
            repeat(budget) {
                assertNull(game.endReason)
                assertTrue(randomMove(game, random))
                assertEquals(budget - 1 - it, game.movesRemaining)
            }
            assertEquals(CrystalEndReason.MOVES_SPENT, game.endReason)
            assertFalse(game.swap(0, 1) || game.shatter(3))
            assertEquals(CrystalEndReason.MOVES_SPENT, game.forfeit())
            assertEquals(CrystalEndReason.MOVES_SPENT, CrystalEngine.restore(game.snapshot()).endReason)
        }
        val zen = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 8))
        val random = Random(8)
        repeat(300) { assertTrue(randomMove(zen, random)) }
        zen.advanceActiveTime(10_000_000)
        assertNull(zen.movesRemaining)
        assertNull(zen.endReason)
        assertEquals(CrystalEndReason.FORFEIT, zen.forfeit())
        assertEquals(CrystalEndReason.FORFEIT, CrystalEngine.restore(zen.snapshot()).endReason)

        val blitz = CrystalEngine(CrystalRunInfo(CrystalMode.BLITZ, 8))
        assertEquals(75_000L, blitz.blitzRemainingMs)
        var extended = 0
        repeat(60) {
            blitz.advanceActiveTime(900)
            val left = blitz.blitzRemainingMs
            assertTrue(randomMove(blitz, random))
            val gain = minOf(1500L * (blitz.lastMove.metrics.cascadeDepth - 1), 75_000 - left)
            assertEquals(left + gain, blitz.blitzRemainingMs)
            assertEquals(gain, blitz.lastMove.timeBonusMs)
            if (gain > 0) extended++
            for (e in blitz.events.filterIsInstance<CrystalFxEvent.MatchPop>()) {
                assertEquals(20L * e.cells.countOneBits() * (e.depth + 1) * 3 / 4, e.points)
            }
        }
        assertTrue(extended > 5)
        val played = blitz.activePlayMs
        val left = blitz.blitzRemainingMs
        blitz.advanceActiveTime(80_000)
        assertEquals(CrystalEndReason.TIME_UP, blitz.endReason)
        assertEquals(played + left, blitz.activePlayMs)
        assertEquals(CrystalEndReason.TIME_UP, CrystalEngine.restore(blitz.snapshot()).endReason)
    }

    @Test fun arcaneAbilitiesSpendSurgeAndTriggerSpecials() {
        fun arcane(charge: Int, change: CrystalBoard.() -> Unit = {}): CrystalEngine {
            val state = CrystalEngine(CrystalRunInfo(CrystalMode.ARCANE, 21)).snapshot()
            return CrystalEngine.restore(state.copy(board = state.board.copy().apply(change), charge = charge))
        }
        assertFalse(arcane(39).shatter(0))
        assertFalse(arcane(64).transmute(0))
        val game = arcane(100)
        assertFalse(game.transmute(9, PRISM) || game.transmute(9, NONE) || game.transmute(64))
        assertEquals(100, game.charge)
        val hue = game.board.color(9)
        assertTrue(game.transmute(9, BEAM_V))
        assertEquals(BEAM_V to hue, game.board.special(9) to game.board.color(9))
        assertEquals(100 - 65 + 10, game.charge)
        assertEquals("only plain crystals", false, arcane(100) { set(9, color(9), NOVA) }.transmute(9))
        assertEquals(listOf(CrystalFxEvent.AbilityUsed::class, CrystalFxEvent.SpecialSpawn::class), game.events.map { it::class })
        assertTrue(game.shatter(9))
        assertEquals(5, game.charge)
        val beam = game.events.filterIsInstance<CrystalFxEvent.BeamFire>().first()
        assertEquals(cellsWhere { _, c -> c == 1 }, beam.cells)
        assertEquals(0, game.moves)
        assertEquals(35, game.movesRemaining)
        assertTrue(randomMove(game, Random(3)))
        assertEquals(listOf(CrystalAbility.TRANSMUTE, CrystalAbility.SHATTER), game.lastMove.abilities)
        assertTrue(game.snapshot().pendingAbilities.isEmpty())
        assertEquals(2, game.snapshot().totals.abilities)
        val prism = arcane(40) { set(20, 3, PRISM) }
        assertTrue(prism.shatter(20))
        assertEquals(CrystalColor.SAPPHIRE, prism.events.filterIsInstance<CrystalFxEvent.PrismZap>().first().color)
        for ((cell, special) in listOf(0 to BEAM_H, 7 to BEAM_H, 24 to BEAM_H, 3 to BEAM_V, 60 to BEAM_V, 27 to NOVA)) {
            val plain = arcane(65)
            assertTrue(plain.transmute(cell))
            assertEquals(special, plain.board.special(cell))
        }
        val capped = arcane(98)
        while (capped.charge < 100) assertTrue(randomSwap(capped))
        assertTrue(randomSwap(capped))
        assertEquals(100, capped.charge)
    }

    private fun randomSwap(game: CrystalEngine): Boolean {
        val (a, b) = Reference(game.board).swaps().first()
        return game.swap(a, b)
    }

    @Test fun snapshotsResumeBitForBit() {
        for (mode in CrystalMode.entries) for (seed in listOf(0L, 1L, 2L)) {
            val game = CrystalEngine(crystalInfo(mode, seed))
            val random = Random(seed)
            while (!game.isOver && game.moves < 60) {
                game.advanceActiveTime(333)
                val json = CrystalSnapshotCodec.encode(game.snapshot())
                val restored = CrystalEngine.restore(CrystalSnapshotCodec.decode(json))
                assertEquals(json, CrystalSnapshotCodec.encode(restored.snapshot()))
                val choice = random.nextLong()
                assertTrue(randomMove(game, Random(choice)))
                assertTrue(randomMove(restored, Random(choice)))
                assertEquals(CrystalSnapshotCodec.encode(game.snapshot()), CrystalSnapshotCodec.encode(restored.snapshot()))
                assertEquals(game.lastMove.metrics, restored.lastMove.metrics)
                assertEquals(game.endReason, restored.endReason)
            }
        }
    }

    @Test fun damagedSnapshotsAreRejected() {
        val state = CrystalEngine(CrystalRunInfo(CrystalMode.ARCANE, 5)).snapshot()
        fun rejects(why: String, change: (CrystalSnapshot) -> CrystalSnapshot) {
            assertThrows(why, IllegalArgumentException::class.java) { CrystalEngine.restore(change(state.copy(board = state.board.copy()))) }
        }
        rejects("hole") { it.apply { board.clear(4) } }
        rejects("standing run") { it.apply { for (i in 0..2) board.set(i, 1) } }
        rejects("sixth hue in ARCANE") { it.apply { board.set(4, 5) } }
        rejects("charge") { it.copy(charge = 101) }
        rejects("clock outside BLITZ") { it.copy(blitzRemainingMs = 5) }
        rejects("counts") { it.copy(colorCounts = List(6) { 1 }) }
        rejects("budget") { it.copy(totals = CrystalTotals(moves = 36)) }
        val classic = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, 5)).snapshot()
        assertThrows(IllegalArgumentException::class.java) { CrystalEngine.restore(classic.copy(charge = 1)) }
        assertThrows(IllegalArgumentException::class.java) { CrystalEngine.restore(classic.copy(board = quietBoard())) }
        val json = CrystalSnapshotCodec.encode(state)
        assertThrows(IllegalArgumentException::class.java) { CrystalSnapshotCodec.decode(json.replace("\"v\":1", "\"v\":2")) }
    }

    // Cost

    @Test fun twoThousandSwapsWithAnalysis() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val swaps = CrystalSwaps()
        fun next(game: CrystalEngine, n: Int): Int {
            game.board.findAllValidSwaps(swaps)
            var skip = n % swaps.count
            var chosen = -1
            swaps.forEach { a, b -> if (skip-- == 0) chosen = a * 64 + b }
            return chosen
        }
        for (mode in listOf(CrystalMode.ZEN, CrystalMode.ARCANE)) {
            var seed = 0L
            fun fresh() = CrystalEngine(CrystalRunInfo(mode, seed++, runId = "bench"))
            var game = fresh()
            fun step(n: Int): Long {
                if (game.isOver) game = fresh()
                val at = next(game, n * 7)
                val start = System.nanoTime()
                check(game.swap(at / 64, at % 64))
                return System.nanoTime() - start
            }
            repeat(4000) { step(it) }
            val samples = LongArray(2000) { step(it) }
            samples.sort()
            val mean = samples.average() / 1e6
            println("CRYSTAL $mode 2000 swaps incl. analyzer (ms) mean=$mean p99=${samples[1979] / 1e6}")
            assertTrue(mean < 1.0)
        }
        val before = CrystalBoard().also { CrystalRng(1, CrystalMode.ZEN).open(it) }
        val after = before.copy()
        val result = CrystalResolver(CrystalMode.ZEN)
        before.findAllValidSwaps(swaps).forEach { a, b ->
            if (result.events.isEmpty()) result.swap(after, CrystalRng(1, CrystalMode.ZEN), a, b)
        }
        val swap = result.events.first() as CrystalFxEvent.Swap
        val out = CrystalMetrics()
        fun analyze() = repeat(2000) { CrystalMoveAnalyzer.analyze(before, swap.from, swap.to, result, after, swaps, out) }
        repeat(16) { analyze() }
        val bytes = bean.currentThreadAllocatedBytes
        val start = System.nanoTime()
        analyze()
        val each = (System.nanoTime() - start) / 2000 / 1e6
        assertEquals("the analyzer never allocates", 0L, bean.currentThreadAllocatedBytes - bytes)
        println("CRYSTAL analyzer alone $each ms")
        assertTrue(each < .5)
    }

    @Test fun ordinarySwapsDoNotAllocate() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val swaps = CrystalSwaps()
        fun measure(): Long {
            val games = Array(300) { CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, it.toLong(), runId = "probe")) }
            val start = bean.currentThreadAllocatedBytes
            for (game in games) repeat(5) {
                game.board.findAllValidSwaps(swaps)
                val across = swaps.horizontal != 0uL
                val i = (if (across) swaps.horizontal else swaps.vertical).countTrailingZeroBits()
                check(game.swap(i, i + if (across) 1 else 8))
            }
            return bean.currentThreadAllocatedBytes - start
        }
        repeat(18) { measure() }
        var bytes = 0L
        repeat(3) {
            val sample = measure()
            bytes += sample
            assertEquals("steady-state swap pass $it allocated $sample bytes", 0L, sample)
        }
        println("CRYSTAL allocated $bytes bytes across 3x1500 swaps with full cascades")
    }

    private companion object {
        val REFERENCE = listOf("313110524410502554002413", "135344202153110533054131", "044145442253120431425121",
            "102033512043212542331141", "230013313203002213301121")
    }
}
