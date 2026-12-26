package dev.dyna.nullblock.crystal

import java.util.Collections

/**
 * One frame of choreography. [depth] is the cascade step, 1 for the player's own action.
 * [wave] orders events within a step, and events sharing a wave happen together.
 * [cells] is the footprint, [cleared] the crystals this event itself destroyed. Applying
 * [cleared], [SpecialSpawn], [GravityDrop] and [BoardShuffle] in order to the board before
 * the action gives exactly the board after it. An event never needs a rule to draw it.
 */
sealed class CrystalFxEvent(val depth: Int, val wave: Int, val cells: ULong, val cleared: ULong, val points: Long) {
    class Swap(val from: Int, val to: Int) : CrystalFxEvent(1, 0, (1uL shl from) or (1uL shl to), 0uL, 0)

    class AbilityUsed(val ability: CrystalAbility, val cell: Int, cleared: ULong, points: Long) :
        CrystalFxEvent(1, 0, 1uL shl cell, cleared, points)

    class MatchPop(depth: Int, val color: CrystalColor, cells: ULong, points: Long) :
        CrystalFxEvent(depth, 0, cells, cells, points)

    /** The new special is immune to its own step: no later event of the step clears [cell]. */
    class SpecialSpawn(depth: Int, val cell: Int, val special: CrystalSpecial, val color: CrystalColor, points: Long) :
        CrystalFxEvent(depth, 0, 1uL shl cell, 0uL, points)

    class BeamFire(depth: Int, wave: Int, val origin: Int, val horizontal: Boolean, cells: ULong, cleared: ULong,
        points: Long) : CrystalFxEvent(depth, wave, cells, cleared, points)

    class NovaDetonate(depth: Int, wave: Int, val origin: Int, cells: ULong, cleared: ULong, points: Long) :
        CrystalFxEvent(depth, wave, cells, cleared, points)

    class PrismZap(depth: Int, wave: Int, val origin: Int, val color: CrystalColor, cells: ULong, cleared: ULong,
        points: Long) : CrystalFxEvent(depth, wave, cells, cleared, points)

    /**
     * [color] is the hue a prism combo turns, otherwise null. [transformed] crystals become a NOVA
     * in PRISM_NOVA, and in PRISM_STORM a BEAM_V where [vertical] is set or a BEAM_H elsewhere.
     */
    class MegaCombo(val kind: MegaComboKind, val from: Int, val to: Int, val color: CrystalColor?, cells: ULong,
        cleared: ULong, val transformed: ULong, val vertical: ULong, points: Long) :
        CrystalFxEvent(1, 0, cells, cleared, points)

    /** A full board after the event. [cells] are the ones whose crystal moved or is new. */
    sealed class Rearrange(depth: Int, wave: Int, cells: ULong, private val frame: ByteArray) :
        CrystalFxEvent(depth, wave, cells, 0uL, 0) {
        protected fun source(cell: Int) = frame[cell].toInt()
        fun color(cell: Int) = CrystalColor.entries[frame[64 + cell].toInt()]
        fun special(cell: Int) = CrystalSpecial.entries[frame[128 + cell].toInt()]
    }

    class GravityDrop(depth: Int, wave: Int, cells: ULong, frame: ByteArray) : Rearrange(depth, wave, cells, frame) {
        /** Crystals fall straight down. New ones start above the board, at row -1 and up. */
        fun fromRow(cell: Int) = source(cell)
    }

    class BoardShuffle(depth: Int, wave: Int, cells: ULong, frame: ByteArray) : Rearrange(depth, wave, cells, frame) {
        fun fromCell(cell: Int) = source(cell)
    }
}

/**
 * Resolution writes primitives only and headless play never allocates choreography objects.
 * The UI can retain a returned list across subsequent actions. Cascades have no fixed limit,
 * so the arrays grow, but the initial capacity covers ordinary chains.
 */
internal class CrystalEventBuffer {
    enum class Kind { SWAP, ABILITY, MATCH, SPAWN, BEAM_H, BEAM_V, NOVA, PRISM, COMBO, DROP, SHUFFLE }
    private var ints = IntArray(INTS * 128)
    private var longs = LongArray(LONGS * 128)
    private var frames = ByteArray(FRAME * 12)
    private var size = 0
    private var frameCount = 0
    private var rendered: List<CrystalFxEvent>? = null
    var points = 0L
        private set

    fun clear() {
        size = 0
        frameCount = 0
        points = 0
        rendered = null
    }

    fun add(kind: Kind, depth: Int, wave: Int, at: Int, arg: Int = 0, extra: Int = 0, cells: ULong = 0uL,
        cleared: ULong = 0uL, points: Long = 0, mask: ULong = 0uL, second: ULong = 0uL) {
        if (size * INTS == ints.size) {
            ints = ints.copyOf(ints.size * 2)
            longs = longs.copyOf(longs.size * 2)
        }
        val i = size * INTS
        ints[i] = kind.ordinal
        ints[i + 1] = depth
        ints[i + 2] = wave
        ints[i + 3] = at
        ints[i + 4] = arg
        ints[i + 5] = extra
        val l = size * LONGS
        longs[l] = cells.toLong()
        longs[l + 1] = cleared.toLong()
        longs[l + 2] = mask.toLong()
        longs[l + 3] = second.toLong()
        longs[l + 4] = points
        this.points += points
        size++
        rendered = null
    }

    /** Records the settled [board] and where every crystal came from. */
    fun rearrange(kind: Kind, depth: Int, wave: Int, board: CrystalBoard, source: IntArray) {
        val at = frameCount * FRAME
        if (at == frames.size) frames = frames.copyOf(frames.size * 2)
        var moved = 0uL
        for (i in 0..63) {
            frames[at + i] = source[i].toByte()
            frames[at + 64 + i] = board.color(i).toByte()
            frames[at + 128 + i] = board.special(i).ordinal.toByte()
            if (source[i] != if (kind == Kind.DROP) i / 8 else i) moved = moved or (1uL shl i)
        }
        add(kind, depth, wave, frameCount++, cells = moved)
    }

    fun events(): List<CrystalFxEvent> {
        if (size == 0) return emptyList()
        return rendered ?: Collections.unmodifiableList(List(size, ::render)).also { rendered = it }
    }

    private fun render(index: Int): CrystalFxEvent {
        val i = index * INTS
        val l = index * LONGS
        val depth = ints[i + 1]
        val wave = ints[i + 2]
        val at = ints[i + 3]
        val arg = ints[i + 4]
        val extra = ints[i + 5]
        val cells = longs[l].toULong()
        val cleared = longs[l + 1].toULong()
        val points = longs[l + 4]
        val kind = Kind.entries[ints[i]]
        fun frame() = frames.copyOfRange(at * FRAME, (at + 1) * FRAME)
        return when (kind) {
            Kind.SWAP -> CrystalFxEvent.Swap(at, arg)
            Kind.ABILITY -> CrystalFxEvent.AbilityUsed(CrystalAbility.entries[arg], at, cleared, points)
            Kind.MATCH -> CrystalFxEvent.MatchPop(depth, CrystalColor.entries[arg], cells, points)
            Kind.SPAWN -> CrystalFxEvent.SpecialSpawn(depth, at, CrystalSpecial.entries[extra], CrystalColor.entries[arg], points)
            Kind.BEAM_H, Kind.BEAM_V -> CrystalFxEvent.BeamFire(depth, wave, at, kind == Kind.BEAM_H, cells, cleared, points)
            Kind.NOVA -> CrystalFxEvent.NovaDetonate(depth, wave, at, cells, cleared, points)
            Kind.PRISM -> CrystalFxEvent.PrismZap(depth, wave, at, CrystalColor.entries[arg], cells, cleared, points)
            Kind.COMBO -> CrystalFxEvent.MegaCombo(MegaComboKind.entries[extra], at and 63, at shr 6,
                CrystalColor.entries.getOrNull(arg), cells, cleared, longs[l + 2].toULong(), longs[l + 3].toULong(), points)
            Kind.DROP -> CrystalFxEvent.GravityDrop(depth, wave, cells, frame())
            Kind.SHUFFLE -> CrystalFxEvent.BoardShuffle(depth, wave, cells, frame())
        }
    }

    private companion object {
        const val INTS = 6
        const val LONGS = 5
        const val FRAME = 192
    }
}
