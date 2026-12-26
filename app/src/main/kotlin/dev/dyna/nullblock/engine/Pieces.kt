package dev.dyna.nullblock.engine

import java.util.Collections

enum class Tier(val copies: Int) { SMALL(3), MEDIUM(2), LARGE(1) }

enum class Accent(val argb: Long) {
    TEAL(0xFF94E2D5), LAVENDER(0xFFB4BEFE), PEACH(0xFFFAB387), PINK(0xFFF5C2E7),
    GREEN(0xFFA6E3A1), BLUE(0xFF89B4FA), YELLOW(0xFFF9E2AF), MAUVE(0xFFCBA6F7)
}

enum class SpecialTileType { NONE, NOVA, PRISM, AMP, ARMOR }

/** Offsets use an eight-cell stride. An out-of-bounds anchor has mask zero. */
class PieceDef internal constructor(val id: String, val tier: Tier, val accent: Accent, shape: String) {
    private val rows = shape.split('/')
    val width = rows.first().length
    val height = rows.size
    val colorId = accent.ordinal.toByte()
    private val offsets = rows.flatMapIndexed { row, s ->
        s.indices.filter { s[it] == '#' }.map { row * 8 + it }
    }.toIntArray()
    val cellCount = offsets.size
    private val masks = LongArray(64)
    internal var anchors = 0uL
        private set
    internal lateinit var clockwise: PieceDef

    init {
        require(cellCount > 0 && rows.all { it.length == width })
        val origin = offsets.fold(0L) { value, i -> value or (1L shl i) }
        for (r in 0..8 - height) {
            for (c in 0..8 - width) {
                val i = r * 8 + c
                masks[i] = origin shl i
                anchors = anchors or (1uL shl i)
            }
        }
    }

    fun offset(cell: Int): Int = offsets[cell]
    fun maskAt(anchor: Int): ULong = masks[anchor].toULong()
    fun placementMask(row: Int, col: Int): ULong =
        if (row in 0..7 && col in 0..7) maskAt(row * 8 + col) else 0uL

    fun rotate90Cw(): PieceDef = clockwise
    internal fun rotatedShape() = (0 until width).joinToString("/") { x ->
        rows.asReversed().map { it[x] }.joinToString("")
    }

    internal fun rotatedCell(cell: Int): Int {
        val i = offsets[cell]
        return clockwise.offsets.indexOf((i % 8) * 8 + height - 1 - i / 8)
    }
}

data class TrayPiece(
    val def: PieceDef,
    val special: SpecialTileType = SpecialTileType.NONE,
    val specialCell: Int = 0
) {
    init { require(specialCell in 0 until def.cellCount) }
    fun rotate90Cw() = TrayPiece(def.rotate90Cw(), special,
        if (special == SpecialTileType.NONE) 0 else def.rotatedCell(specialCell))
}

/** Dimensions in IDs are width × height. Only [dealt] participates in shuffling or breathing room. */
object PieceCatalog {
    private val shapes = linkedMapOf<String, PieceDef>()
    private fun add(id: String, tier: Tier, shape: String): PieceDef {
        val piece = PieceDef(id, tier, Accent.entries[shapes.size % Accent.entries.size], shape)
        check(shapes.put(shape, piece) == null)
        return piece
    }

    val dealt: List<PieceDef> = Collections.unmodifiableList(listOf(
        add("DOT_1x1", Tier.SMALL, "#"),
        add("DOMINO_1x2", Tier.SMALL, "#/#"),
        add("DOMINO_2x1", Tier.SMALL, "##"),
        add("TROMINO_1x3", Tier.SMALL, "#/#/#"),
        add("TROMINO_3x1", Tier.SMALL, "###"),
        add("CORNER_2x2_TL", Tier.SMALL, "##/#."),
        add("CORNER_2x2_TR", Tier.SMALL, "##/.#"),
        add("CORNER_2x2_BL", Tier.SMALL, "#./##"),
        add("CORNER_2x2_BR", Tier.SMALL, ".#/##"),
        add("SQUARE_2x2", Tier.MEDIUM, "##/##"),
        add("LINE_1x4", Tier.MEDIUM, "#/#/#/#"),
        add("LINE_4x1", Tier.MEDIUM, "####"),
        add("L_3x2_A", Tier.MEDIUM, "#../###"),
        add("L_3x2_B", Tier.MEDIUM, "###/..#"),
        add("J_3x2_A", Tier.MEDIUM, "..#/###"),
        add("J_3x2_B", Tier.MEDIUM, "###/#.."),
        add("T_3x2_UP", Tier.MEDIUM, ".#./###"),
        add("T_3x2_DOWN", Tier.MEDIUM, "###/.#."),
        add("S_3x2", Tier.MEDIUM, ".##/##."),
        add("Z_3x2", Tier.MEDIUM, "##./.##"),
        add("RECT_2x3", Tier.MEDIUM, "##/##/##"),
        add("RECT_3x2", Tier.MEDIUM, "###/###"),
        add("LINE_1x5", Tier.LARGE, "#/#/#/#/#"),
        add("LINE_5x1", Tier.LARGE, "#####"),
        add("BIG_CORNER_3x3_TL", Tier.LARGE, "###/#../#.."),
        add("BIG_CORNER_3x3_BR", Tier.LARGE, "..#/..#/###"),
        add("SQUARE_3x3", Tier.LARGE, "###/###/###")
    ))

    init {
        for (base in dealt) {
            var p = base
            repeat(4) { turn ->
                val shape = p.rotatedShape()
                val next = shapes.getOrPut(shape) {
                    PieceDef("${base.id}_CW${90 * (turn + 1)}", base.tier, base.accent, shape)
                }
                p.clockwise = next
                p = next
            }
            check(p === base)
        }
    }

    val all: List<PieceDef> = Collections.unmodifiableList(shapes.values.toList())
    private val ids = all.associateBy { it.id }
    operator fun get(id: String): PieceDef = ids.getValue(id)
}
