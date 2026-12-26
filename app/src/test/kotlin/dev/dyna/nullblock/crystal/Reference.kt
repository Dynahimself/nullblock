package dev.dyna.nullblock.crystal

import kotlin.random.Random
import org.junit.Assert.*

/** A deliberately plain second reading of the rules on ordinary arrays. Shares no engine code. */
internal class Reference(board: CrystalBoardView) {
    val hue = IntArray(64) { board.color(it) }
    val kind = Array(64) { board.special(it) }
    private val open = BooleanArray(64) { hue[it] < 0 }

    fun matches(board: CrystalBoardView) = (0..63).all { hue[it] == board.color(it) && kind[it] == board.special(it) }

    private fun same(a: Int, b: Int) = hue[a] >= 0 && hue[a] == hue[b] &&
        kind[a] != CrystalSpecial.PRISM && kind[b] != CrystalSpecial.PRISM

    /** Every maximal straight run of three or more, as cell lists. */
    fun runs(): List<List<Int>> {
        val lines = List(8) { r -> List(8) { r * 8 + it } } + List(8) { c -> List(8) { it * 8 + c } }
        return lines.flatMap { line ->
            val found = mutableListOf<MutableList<Int>>()
            for (cell in line) {
                if (found.isNotEmpty() && same(found.last().last(), cell)) found.last() += cell else found += mutableListOf(cell)
            }
            found.filter { it.size >= 3 && kind[it[0]] != CrystalSpecial.PRISM && hue[it[0]] >= 0 }
        }
    }

    fun trade(a: Int, b: Int) {
        hue[a] = hue[b].also { hue[b] = hue[a] }
        kind[a] = kind[b].also { kind[b] = kind[a] }
    }

    /** -1 illegal, 0 plain, 1 beam or nova, 2 prism or combo. */
    fun tier(a: Int, b: Int): Int {
        if (a / 8 != b / 8 && a % 8 != b % 8 || maxOf(a, b) - minOf(a, b) !in listOf(1, 8)) return -1
        val specials = listOf(kind[a], kind[b]).filter { it != CrystalSpecial.NONE }
        if (specials.size == 2) return 2
        if (CrystalSpecial.PRISM in specials) return 0
        trade(a, b)
        val runs = runs()
        trade(a, b)
        return when {
            runs.isEmpty() -> -1
            runs.any { it.size >= 5 } -> 2
            runs.any { it.size == 4 } || runs.any { x -> runs.any { y -> x !== y && x.any { it in y } } } -> 1
            else -> 0
        }
    }

    fun swaps() = (0..63).flatMap { i -> listOfNotNull(if (i % 8 < 7) i to i + 1 else null, if (i < 56) i to i + 8 else null) }
        .filter { (a, b) -> tier(a, b) >= 0 }

    // Playback of an event list, the way a renderer would apply it.

    private val immune = mutableSetOf<Int>()
    private var depth = 1
    private var wave = 0

    private fun destroy(cells: ULong) {
        for (i in cells.cells()) {
            assertFalse("cell $i destroyed twice or never there", open[i])
            assertFalse("a fresh special at $i was destroyed by its own step", i in immune)
            open[i] = true
            hue[i] = -1
            kind[i] = CrystalSpecial.NONE
        }
    }

    fun play(event: CrystalFxEvent) {
        assertTrue("events run backwards", event.depth > depth || event.depth == depth && event.wave >= wave)
        if (event.depth > depth) immune.clear()
        depth = event.depth
        wave = event.wave
        if (event !is CrystalFxEvent.MatchPop) assertEquals(0uL, event.cleared and event.cells.inv())
        when (event) {
            is CrystalFxEvent.Swap -> trade(event.from, event.to)
            is CrystalFxEvent.AbilityUsed -> destroy(event.cleared)
            is CrystalFxEvent.MatchPop -> {
                for (i in event.cells.cells()) {
                    assertEquals(event.color.ordinal, hue[i])
                    assertNotEquals(CrystalSpecial.PRISM, kind[i])
                }
                destroy(event.cells)
            }
            is CrystalFxEvent.SpecialSpawn -> {
                // Forged from a match on an empty cell, or by Transmute on a plain crystal.
                assertTrue(open[event.cell] || kind[event.cell] == CrystalSpecial.NONE && hue[event.cell] == event.color.ordinal)
                open[event.cell] = false
                hue[event.cell] = event.color.ordinal
                kind[event.cell] = event.special
                immune += event.cell
            }
            is CrystalFxEvent.MegaCombo -> {
                for (i in event.transformed.cells()) {
                    assertEquals(event.color!!.ordinal, hue[i])
                    kind[i] = when {
                        event.kind == MegaComboKind.PRISM_NOVA -> CrystalSpecial.NOVA
                        (event.vertical shr i) and 1uL != 0uL -> CrystalSpecial.BEAM_V
                        else -> CrystalSpecial.BEAM_H
                    }
                }
                destroy(event.cleared)
            }
            is CrystalFxEvent.BeamFire, is CrystalFxEvent.NovaDetonate, is CrystalFxEvent.PrismZap -> destroy(event.cleared)
            is CrystalFxEvent.GravityDrop -> drop(event)
            is CrystalFxEvent.BoardShuffle -> {
                val cells = List(64) { hue[event.fromCell(it)] to kind[event.fromCell(it)] }
                assertEquals((0..63).toList(), List(64) { event.fromCell(it) }.sorted())
                for (i in 0..63) assertEquals(event.fromCell(i) != i, (event.cells shr i) and 1uL != 0uL)
                for (i in 0..63) {
                    hue[i] = cells[i].first
                    kind[i] = cells[i].second
                    assertEquals(hue[i], event.color(i).ordinal)
                    assertEquals(kind[i], event.special(i))
                }
            }
        }
    }

    /** Hues that entered, in the order the rules draw them. */
    val dropped = mutableListOf<Int>()

    private fun drop(event: CrystalFxEvent.GravityDrop) {
        for (c in 0..7) {
            val kept = (0..7).filter { !open[it * 8 + c] }
            val gaps = 8 - kept.size
            val old = kept.map { hue[it * 8 + c] to kind[it * 8 + c] }
            for (r in 0..7) {
                val i = r * 8 + c
                if (r >= gaps) {
                    assertEquals(kept[r - gaps], event.fromRow(i))
                    hue[i] = old[r - gaps].first
                    kind[i] = old[r - gaps].second
                } else {
                    assertEquals(r - gaps, event.fromRow(i))
                    hue[i] = event.color(i).ordinal
                    kind[i] = CrystalSpecial.NONE
                }
                open[i] = false
                assertEquals(hue[i], event.color(i).ordinal)
                assertEquals(kind[i], event.special(i))
                assertEquals(event.fromRow(i) != r, (event.cells shr i) and 1uL != 0uL)
            }
            for (r in gaps - 1 downTo 0) dropped += hue[r * 8 + c]
        }
    }
}

internal fun ULong.cells() = (0..63).filter { (this shr it) and 1uL != 0uL }
internal fun cellsOf(vararg cells: Int) = cells.fold(0uL) { bits, i -> bits or (1uL shl i) }
internal fun cellsWhere(test: (row: Int, col: Int) -> Boolean) = cellsOf(*(0..63).filter { test(it / 8, it % 8) }.toIntArray())

/** Two disjoint hue triples on alternating rows: no run, and none of hue 5 next to anything. */
internal fun quietBoard(vararg placed: Pair<Int, Int>, specials: Map<Int, CrystalSpecial> = emptyMap(), hues: Int = 5): CrystalBoard {
    val board = CrystalBoard()
    for (i in 0..63) {
        val r = i / 8
        val c = i % 8
        board.set(i, if (hues == 5) (c + 2 * r) % 5 else listOf(0, 1, 2, 3)[(c + 2 * r + r / 2) % 4])
    }
    for ((cell, hue) in placed) board.set(cell, hue, board.special(cell))
    for ((cell, special) in specials) board.set(cell, board.color(cell), special)
    return board
}

/** Plays any legal swap, preferring nothing. ARCANE players also spend what they earn. */
internal fun randomMove(game: CrystalEngine, random: Random): Boolean {
    if (game.info.mode == CrystalMode.ARCANE) {
        if (game.charge >= 65 && random.nextBoolean()) game.transmute(random.nextInt(64), listOf(null, CrystalSpecial.BEAM_H,
            CrystalSpecial.BEAM_V, CrystalSpecial.NOVA).random(random))
        else if (game.charge >= 40 && random.nextInt(3) == 0) game.shatter(random.nextInt(64))
    }
    val swaps = buildList { game.board.findAllValidSwaps().forEach { a, b -> add(if (random.nextBoolean()) a to b else b to a) } }
    val (from, to) = swaps.random(random)
    return game.swap(from, to)
}

internal fun crystalInfo(mode: CrystalMode, seed: Long) = if (mode == CrystalMode.DAILY)
    CrystalRunInfo.daily(java.time.LocalDate.of(2026, 1, 1).plusDays(seed)) else CrystalRunInfo(mode, seed)
