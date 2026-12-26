package dev.dyna.nullblock.crystal

import dev.dyna.nullblock.crystal.CrystalEventBuffer.Kind
import dev.dyna.nullblock.engine.BoardBitmask

/**
 * Turns one action into a settled board. A crystal is destroyed exactly once, and only a
 * destroyed or lit special queues a blast, so each step queues at most 64 and always ends.
 * All counters describe the whole chain of the latest action.
 */
class CrystalResolver internal constructor(private val mode: CrystalMode) {
    private val buffer = CrystalEventBuffer()
    private val emitters = IntArray(64)
    private val spawns = IntArray(16)
    private val source = IntArray(64)
    private val clearedByColor = IntArray(CrystalColor.entries.size)
    private val craftedByKind = IntArray(CrystalSpecial.entries.size)
    private lateinit var board: CrystalBoard
    private var head = 0
    private var tail = 0
    private var wave = 0
    private var spawned = 0
    private var largest = 0

    val events: List<CrystalFxEvent> get() = buffer.events()
    val points: Long get() = buffer.points
    var depth = 0
        private set
    var cleared = 0
        private set
    /** Cells that lost a crystal at least once. */
    var clearedMask = 0uL
        private set
    /** Bit n stands for special n + 1, so BEAM_H is 1, BEAM_V 2, NOVA 4 and PRISM 8. */
    var createdMask = 0
        private set
    var createdCount = 0
        private set
    var triggeredMask = 0
        private set
    var triggeredCount = 0
        private set
    var combo = MegaComboKind.NONE
        private set
    /** Hue of the largest opening match, or the hue a prism or combo worked with. */
    var leadColor = 0
        private set
    var shuffled = false
        private set

    fun clearedOf(color: CrystalColor) = clearedByColor[color.ordinal]
    fun crafted(special: CrystalSpecial) = craftedByKind[special.ordinal]

    private fun begin(target: CrystalBoard) {
        board = target
        buffer.clear()
        clearedByColor.fill(0)
        craftedByKind.fill(0)
        depth = 1
        cleared = 0
        clearedMask = 0uL
        createdMask = 0
        createdCount = 0
        triggeredMask = 0
        triggeredCount = 0
        combo = MegaComboKind.NONE
        largest = 0
        shuffled = false
        beginStep()
    }

    private fun beginStep() {
        head = 0
        tail = 0
        wave = 0
        spawned = 0
    }

    /** The caller has checked legality. */
    internal fun swap(target: CrystalBoard, rng: CrystalRng, from: Int, to: Int) {
        begin(target)
        buffer.add(Kind.SWAP, 1, 0, from, to)
        board.exchange(from, to)
        val moved = board.special(to)
        val other = board.special(from)
        leadColor = board.color(if (moved == CrystalSpecial.PRISM) from else to)
        if (moved != CrystalSpecial.NONE && other != CrystalSpecial.NONE) combine(from, to)
        else if (moved == CrystalSpecial.PRISM) light(to, leadColor)
        else if (other == CrystalSpecial.PRISM) light(from, leadColor)
        else popMatches(from, to)
        finishStep()
        settle(rng)
    }

    internal fun shatter(target: CrystalBoard, rng: CrystalRng, cell: Int) {
        begin(target)
        leadColor = board.color(cell)
        val hit = strike(1uL shl cell)
        buffer.add(Kind.ABILITY, 1, 0, cell, CrystalAbility.SHATTER.ordinal, cleared = hit, points = worth(0, hit))
        finishStep()
        settle(rng)
    }

    /** Hue and board stay put, so nothing can fall or match. */
    internal fun transmute(target: CrystalBoard, cell: Int, special: CrystalSpecial) {
        begin(target)
        leadColor = board.color(cell)
        buffer.add(Kind.ABILITY, 1, 0, cell, CrystalAbility.TRANSMUTE.ordinal)
        craft(cell, special, leadColor)
        finishStep()
    }

    private fun settle(rng: CrystalRng) {
        while (true) {
            drop(rng)
            if (!board.hasMatch) break
            beginStep()
            depth++
            popMatches(-1, -1)
            finishStep()
        }
        if (board.hasSwap) return
        rng.shuffle(board, source)
        shuffled = true
        buffer.rearrange(Kind.SHUFFLE, depth, ++wave, board, source)
    }

    /** Runs out the chain, then lets the specials this step crafted onto the board. */
    private fun finishStep() {
        chain(0uL, 0)
        for (n in 0 until spawned) {
            val packed = spawns[n]
            board.set(packed and 63, packed shr 9, CrystalSpecial.entries[(packed shr 6) and 7])
        }
    }

    private fun worth(base: Int, hit: ULong) =
        CrystalFairnessSpec.points(base + CrystalFairnessSpec.crystalPoints * hit.countOneBits(), depth, mode)

    // Matches

    private fun popMatches(from: Int, to: Int) {
        for (hue in clearedByColor.indices) {
            val plane = board.plane(hue)
            val rows = Grid.inRows(plane)
            val columns = Grid.inColumns(plane)
            var rest = rows or columns
            while (rest != 0uL) {
                val group = Grid.component(rest)
                rest = rest xor group
                pop(hue, group, group and rows, group and columns, from, to)
            }
        }
    }

    private fun pop(hue: Int, group: ULong, rows: ULong, columns: ULong, from: Int, to: Int) {
        buffer.add(Kind.MATCH, depth, 0, 0, hue, cells = group, cleared = group, points = worth(0, group))
        if (depth == 1 && group.countOneBits() > largest) {
            largest = group.countOneBits()
            leadColor = hue
        }
        strike(group)
        val row = longest(rows, true)
        val column = longest(columns, false)
        val across = row shr 6 >= column shr 6
        val run = if (across) row else column
        val length = run shr 6
        val crossing = rows and columns
        val special = when {
            length >= 5 -> CrystalSpecial.PRISM
            crossing != 0uL -> CrystalSpecial.NOVA
            length == 4 -> if (across) CrystalSpecial.BEAM_H else CrystalSpecial.BEAM_V
            else -> return
        }
        val cell = when {
            to >= 0 && (group shr to) and 1uL != 0uL -> to
            from >= 0 && (group shr from) and 1uL != 0uL -> from
            special == CrystalSpecial.NOVA -> crossing.countTrailingZeroBits()
            else -> (run and 63) + (length - 1) / 2 * if (across) 1 else 8
        }
        craft(cell, special, hue)
    }

    /** Longest run along one axis, packed as length * 64 + first cell. Ties take the lowest cell. */
    private fun longest(cells: ULong, across: Boolean): Int {
        if (cells == 0uL) return 0
        var starts = cells
        var length = 1
        while (true) {
            val longer = starts and if (across) Grid.right(starts) else Grid.below(starts)
            if (longer == 0uL) return length shl 6 or starts.countTrailingZeroBits()
            starts = longer
            length++
        }
    }

    private fun craft(cell: Int, special: CrystalSpecial, hue: Int) {
        spawns[spawned++] = cell or (special.ordinal shl 6) or (hue shl 9)
        createdMask = createdMask or (1 shl (special.ordinal - 1))
        createdCount++
        craftedByKind[special.ordinal]++
        buffer.add(Kind.SPAWN, depth, 0, cell, hue, special.ordinal,
            points = CrystalFairnessSpec.points(CrystalFairnessSpec.craftBonus(special), depth, mode))
    }

    // Blasts

    private fun remove(cell: Int) {
        val special = board.special(cell)
        if (special != CrystalSpecial.NONE) {
            triggeredMask = triggeredMask or (1 shl (special.ordinal - 1))
            triggeredCount++
        }
        clearedByColor[board.color(cell)]++
        cleared++
        clearedMask = clearedMask or (1uL shl cell)
        board.clear(cell)
    }

    /** Destroys what is left of [cells] and queues every special among it for the next wave. */
    private fun strike(cells: ULong): ULong {
        val hit = cells and board.filled
        var rest = hit
        while (rest != 0uL) {
            val i = rest.countTrailingZeroBits()
            rest = rest and (rest - 1uL)
            val special = board.special(i)
            if (special != CrystalSpecial.NONE) emitters[tail++] = i or (special.ordinal shl 6) or (board.color(i) shl 9)
            remove(i)
        }
        return hit
    }

    /** Uses up the special on [cell] and fires it in the current wave. A prism takes [hue]. */
    private fun light(cell: Int, hue: Int) {
        val special = board.special(cell)
        remove(cell)
        fire(cell, special, hue, 1uL shl cell)
    }

    private fun fire(cell: Int, special: CrystalSpecial, hue: Int, own: ULong) {
        val reach = when (special) {
            CrystalSpecial.BEAM_H -> BoardBitmask.row(cell / 8)
            CrystalSpecial.BEAM_V -> BoardBitmask.col(cell % 8)
            CrystalSpecial.NOVA -> Grid.box(cell, 1)
            CrystalSpecial.PRISM -> board.plane(hue) or (1uL shl cell)
            CrystalSpecial.NONE -> error("A plain crystal cannot fire")
        }
        val hit = strike(reach) or own
        val kind = when (special) {
            CrystalSpecial.BEAM_H -> Kind.BEAM_H
            CrystalSpecial.BEAM_V -> Kind.BEAM_V
            CrystalSpecial.NOVA -> Kind.NOVA
            else -> Kind.PRISM
        }
        buffer.add(kind, depth, wave, cell, hue, cells = reach, cleared = hit,
            points = worth(CrystalFairnessSpec.triggerBonus(special), hit))
    }

    /**
     * Breadth first. A blast reaches the next wave only through specials it destroyed. [fuses]
     * burn ring by ring around [center]. One struck by a blast first fires the wave after it.
     */
    private fun chain(fuses: ULong, center: Int) {
        var unlit = fuses
        while (true) {
            unlit = unlit and board.filled
            if (head == tail && unlit == 0uL) return
            wave++
            val end = tail
            while (head < end) {
                val queued = emitters[head++]
                fire(queued and 63, CrystalSpecial.entries[(queued shr 6) and 7], queued shr 9, 0uL)
            }
            var ring = unlit and Grid.box(center, wave)
            while (ring != 0uL) {
                val i = ring.countTrailingZeroBits()
                ring = ring and (ring - 1uL)
                if (board.color(i) >= 0) light(i, board.color(i))
            }
        }
    }

    // Combos

    private fun combine(from: Int, to: Int) {
        val moved = board.special(to)
        val other = board.special(from)
        val prisms = (if (moved == CrystalSpecial.PRISM) 1 else 0) + if (other == CrystalSpecial.PRISM) 1 else 0
        val novas = (if (moved == CrystalSpecial.NOVA) 1 else 0) + if (other == CrystalSpecial.NOVA) 1 else 0
        combo = when {
            prisms == 2 -> MegaComboKind.TOTAL_ANNIHILATION
            prisms == 1 -> if (novas == 1) MegaComboKind.PRISM_NOVA else MegaComboKind.PRISM_STORM
            novas == 2 -> MegaComboKind.SUPERNOVA
            novas == 1 -> MegaComboKind.HYPER_CROSS
            else -> MegaComboKind.CROSS_CLEAVE
        }
        if (prisms == 1) return convert(from, to)
        remove(from)
        remove(to)
        val pair = (1uL shl from) or (1uL shl to)
        val reach = when (combo) {
            MegaComboKind.CROSS_CLEAVE -> Grid.cross(to, 0)
            MegaComboKind.HYPER_CROSS -> Grid.cross(to, 1)
            MegaComboKind.SUPERNOVA -> Grid.box(to, 2)
            else -> Grid.ALL
        }
        val hit = strike(reach) or pair
        var bonus = CrystalFairnessSpec.comboBonus(combo)
        if (combo == MegaComboKind.TOTAL_ANNIHILATION) {
            // One sweep takes everything. Specials caught in it still pay, but have nothing left to hit.
            while (head < tail) {
                bonus += CrystalFairnessSpec.triggerBonus(CrystalSpecial.entries[(emitters[head++] shr 6) and 7])
            }
        }
        buffer.add(Kind.COMBO, 1, 0, from or (to shl 6), -1, combo.ordinal, reach, hit, worth(bonus, hit))
    }

    /** The prism turns every crystal of its partner's hue, then sets them all off. */
    private fun convert(from: Int, to: Int) {
        val prism = if (board.special(to) == CrystalSpecial.PRISM) to else from
        val partner = from + to - prism
        val special = board.special(partner)
        leadColor = board.color(partner)
        remove(prism)
        val turned = board.plane(leadColor)
        val before = (turned and ((1uL shl partner) - 1uL)).countOneBits()
        var vertical = 0uL
        var rest = turned
        var n = 0
        while (rest != 0uL) {
            val i = rest.countTrailingZeroBits()
            rest = rest and (rest - 1uL)
            val next = when {
                !special.isBeam -> CrystalSpecial.NOVA
                (n++ - before) and 1 == 0 -> special
                special == CrystalSpecial.BEAM_H -> CrystalSpecial.BEAM_V
                else -> CrystalSpecial.BEAM_H
            }
            board.set(i, leadColor, next)
            if (next == CrystalSpecial.BEAM_V) vertical = vertical or (1uL shl i)
        }
        val hit = 1uL shl prism
        buffer.add(Kind.COMBO, 1, 0, from or (to shl 6), leadColor, combo.ordinal, turned or hit, hit,
            worth(CrystalFairnessSpec.comboBonus(combo), hit), turned, vertical)
        chain(turned, to)
    }

    // Gravity

    private fun drop(rng: CrystalRng) {
        for (column in 0..7) {
            var floor = 7
            for (row in 7 downTo 0) {
                val cell = row * 8 + column
                if (board.color(cell) < 0) continue
                if (row != floor) board.move(cell, floor * 8 + column)
                source[floor * 8 + column] = row
                floor--
            }
            for (row in floor downTo 0) {
                board.set(row * 8 + column, rng.next())
                source[row * 8 + column] = row - floor - 1
            }
        }
        buffer.rearrange(Kind.DROP, depth, ++wave, board, source)
    }
}
