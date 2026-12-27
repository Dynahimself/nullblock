package dev.dyna.nullblock.flux

import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.EventBuffer.Kind

private const val CRACK_POINTS = 25L
private const val SHATTER_POINTS = 50L

enum class Ability(val cost: Int) { ROTATE(35), PURGE(65), REROLL(50) }
enum class Axis { ROW, COLUMN }

/** Cells are row-major bits. Blast and beam cells include empty squares in the footprint. */
sealed class FxEvent(val wave: Int, val cells: ULong, val points: Long = 0) {
    class LineClearWave(val lines: Lines, points: Long) : FxEvent(0, lines.cells, points)
    class NovaBlast(val center: Int, wave: Int, cells: ULong) : FxEvent(wave, cells)
    class PrismBeam(val center: Int, wave: Int, cells: ULong) : FxEvent(wave, cells)
    class ArmorCrack(val cell: Int, wave: Int) : FxEvent(wave, 1uL shl cell, CRACK_POINTS)
    class ArmorShatter(val cell: Int, wave: Int) : FxEvent(wave, 1uL shl cell, SHATTER_POINTS)
    class AmpTrigger(val cell: Int, wave: Int, points: Long) : FxEvent(wave, 1uL shl cell, points)
    class PerfectClear(wave: Int, cells: ULong, points: Long) : FxEvent(wave, cells, points)
    class SurgeCharged(wave: Int, val gain: Int, val total: Int) : FxEvent(wave, 0uL)
    class AbilityUsed(val ability: Ability, val slot: Int = -1, cells: ULong = 0uL) : FxEvent(0, cells)
}

internal fun novaCells(i: Int): ULong {
    val col = i % 8
    val row = i / 8
    var footprint = 0uL
    for (r in maxOf(0, row - 1)..minOf(7, row + 1)) {
        for (c in maxOf(0, col - 1)..minOf(7, col + 1)) {
            footprint = footprint or (1uL shl (r * 8 + c))
        }
    }
    return footprint
}

internal fun prismCells(i: Int): ULong = BoardBitmask.row(i / 8) or BoardBitmask.col(i % 8)

/**
 * One wave is one union of simultaneous impacts. Removed emitters can fire only once.
 * The queue has at most 64 entries across the entire chain. Emission and impact
 * order within a wave are both row-major. No recursion and no stale cell metadata.
 */
class FluxResolver {
    private val emitters = IntArray(64)
    private val buffer = EventBuffer()
    val events: List<FxEvent> get() = buffer.events()
    val points: Long get() = buffer.points
    var charge = 0
        private set
    var triggeredMask = 0
        private set
    var triggerCount = 0
        private set
    var perfect = false
        private set

    internal fun reset(meter: Int) {
        charge = meter
        triggeredMask = 0
        triggerCount = 0
        perfect = false
        buffer.clear()
    }

    internal fun use(ability: Ability, slot: Int = -1, cells: ULong = 0uL) {
        buffer.add(Kind.ABILITY, 0, ability.ordinal, slot, cells)
        charge -= ability.cost
    }

    /** A purge triggers tiles and perfect clears, but never earns ordinary line points or streak. */
    internal fun resolve(board: BoardState, lines: Lines, streak: Int, purge: ULong = 0uL) {
        val linePoints = FairnessSpec.clearScore(lines.count, streak)
        val original = board.mask.bits
        var hits = lines.cells or purge
        if (lines.count > 0) buffer.add(Kind.LINE, 0, lines.packed, delta = linePoints)
        var earned = FairnessSpec.surgeGain(lines.count, streak)
        var ampFactor = 1
        var wave = 0
        var head = 0
        var tail = 0
        while (true) {
            hits = hits and board.mask.bits
            var removed = hits
            while (hits != 0uL) {
                val i = hits.countTrailingZeroBits()
                hits = hits and (hits - 1uL)
                val type = board.special(i)
                if (type == SpecialTileType.NONE) continue
                triggeredMask = triggeredMask or (1 shl (type.ordinal - 1))
                triggerCount++
                when (type) {
                    SpecialTileType.NOVA -> emitters[tail++] = i
                    SpecialTileType.PRISM -> emitters[tail++] = i + 64
                    SpecialTileType.AMP -> {
                        val bonus = if (ampFactor < FairnessSpec.ampCap) linePoints * ampFactor else 0L
                        ampFactor = minOf(FairnessSpec.ampCap, ampFactor * 2)
                        earned += FairnessSpec.ampCharge
                        buffer.add(Kind.AMP, wave, i, delta = bonus)
                    }
                    SpecialTileType.ARMOR -> {
                        if (board.armorHp(i).toInt() == 2) {
                            removed = removed and (1uL shl i).inv()
                            board.setCell(i, board.colorId(i), type, 1)
                            buffer.add(Kind.CRACK, wave, i, delta = CRACK_POINTS)
                        } else {
                            buffer.add(Kind.SHATTER, wave, i, delta = SHATTER_POINTS)
                        }
                    }
                    SpecialTileType.NONE -> Unit
                }
            }
            board.clear(removed)
            if (head == tail) break
            wave++
            while (head < tail) {
                val queued = emitters[head++]
                val i = queued and 63
                val footprint = if (queued < 64) novaCells(i) else prismCells(i)
                buffer.add(if (queued < 64) Kind.NOVA else Kind.PRISM, wave, i, mask = footprint)
                hits = hits or footprint
            }
        }
        perfect = original != 0uL && board.mask.bits == 0uL
        if (perfect) buffer.add(Kind.PERFECT, wave, mask = original, delta = FairnessSpec.perfectBonus(streak))
        val gain = minOf(earned, 100 - charge)
        charge += gain
        if (gain > 0) buffer.add(Kind.CHARGE, wave, gain, charge)
    }
}
