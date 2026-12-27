package dev.dyna.nullblock.ui.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.dyna.nullblock.engine.SpecialTileType
import kotlin.math.max
import kotlin.math.min

/**
 * Cleared tiles in flight, for ARCADE. A tile is no particle: it keeps its own face. It crouches as its wave
 * draws near, leaps at the player, tumbles and drops away. Where it is follows from its age alone, so nothing
 * is stepped, and a quick next drop lets the ones in the air finish. Distances are in cells, times in milliseconds.
 */
internal class TileToss {
    val cell = IntArray(CAPACITY)
    val hue = ByteArray(CAPACITY)
    val special = Array(CAPACITY) { SpecialTileType.NONE }
    val armor = ByteArray(CAPACITY)
    /** When each tile leaves the board. */
    val atMs = FloatArray(CAPACITY)
    private val vx = FloatArray(CAPACITY)
    private val vy = FloatArray(CAPACITY)
    private val spin = FloatArray(CAPACITY)
    var count = 0
        private set
    /** When the last tile is out of sight. */
    var untilMs = 0f
        private set

    fun clear() {
        count = 0
        untilMs = 0f
    }

    /** Throws the tile in [cell] away from [fromCol], [fromRow] at [at]. The further out it stood, the wider it goes. */
    fun add(cell: Int, hue: Byte, special: SpecialTileType, armor: Byte, fromCol: Int, fromRow: Int, at: Float, force: Float) {
        if (count == CAPACITY) return
        val i = count++
        // The same cell always flies alike. A replayed move looks as it did the first time.
        val a = scatter(cell, 1)
        val b = scatter(cell, 2)
        val out = (cell % 8 - fromCol).toFloat()
        val side = if (out != 0f) if (out > 0f) 1f else -1f else if (a < .5f) -1f else 1f
        this.cell[i] = cell
        this.hue[i] = hue
        this.special[i] = special
        this.armor[i] = armor
        atMs[i] = at
        vx[i] = (out * .55f + side * (.7f + 1.5f * a)) * force
        vy[i] = (-8.2f - 3.4f * b + min(0, cell / 8 - fromRow) * .35f) * force
        spin[i] = side * (150f + 260f * a)
        untilMs = max(untilMs, at + FLIGHT_MS)
    }

    /**
     * The clock starts again at zero, [byMs] into this playback. What is in the air stays there, and what was
     * about to leave goes now: the board under it is not its board any more.
     */
    fun rebase(byMs: Float) {
        var kept = 0
        untilMs = 0f
        for (i in 0 until count) {
            val at = min(0f, atMs[i] - byMs)
            if (at + FLIGHT_MS <= 0f || kept == CARRIED) continue
            cell[kept] = cell[i]
            hue[kept] = hue[i]
            special[kept] = special[i]
            armor[kept] = armor[i]
            vx[kept] = vx[i]
            vy[kept] = vy[i]
            spin[kept] = spin[i]
            atMs[kept++] = at
            untilMs = max(untilMs, at + FLIGHT_MS)
        }
        count = kept
    }

    /** Offsets from the cell a tile stood on, and its turn in degrees, [age] milliseconds after it left. */
    fun x(i: Int, age: Float) = vx[i] * age / 1000f
    fun y(i: Int, age: Float) = (age / 1000f).let { vy[i] * it + GRAVITY / 2 * it * it }
    fun turn(i: Int, age: Float) = spin[i] * age / 1000f

    companion object {
        /** A whole board, and what still falls from the clear before it. */
        const val CAPACITY = 96
        private const val CARRIED = CAPACITY - 64
        const val FLIGHT_MS = 660f
        private const val GRAVITY = 36f
        /** How long a tile sees its wave coming, and how far it goes down for the jump. */
        const val CROUCH_MS = 90f
        const val CROUCH = .17f
    }
}

/** A repeatable number from 0 to 1 for a [cell], so that no motion needs a generator. */
internal fun scatter(cell: Int, salt: Int): Float {
    var h = cell * 374761393 + salt * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xffff) / 65535f
}

/** Tiles that wait for their wave stand on the board. The others are over it, nearest the eye at the top of the jump. */
internal fun DrawScope.flights(fx: FxPlaybackController, now: Float, art: BlockArt) {
    val pool = fx.toss
    val cell = art.cell
    for (i in 0 until pool.count) {
        val age = now - pool.atMs[i]
        if (age >= TileToss.FLIGHT_MS) continue
        val at = pool.cell[i]
        var x = (at % 8 + .5f) * cell
        var y = (at / 8 + .5f) * cell
        val hp = if (pool.special[i] == SpecialTileType.ARMOR) pool.armor[i].toInt() else 0
        if (age < 0f) {
            // Still part of the board. If it has only just landed it slides in and settles on the way.
            val near = ((age + TileToss.CROUCH_MS) / TileToss.CROUCH_MS).coerceIn(0f, 1f)
            var scale = 1 - TileToss.CROUCH * near * near
            if ((fx.landed shr at) and 1uL != 0uL) {
                scale *= fx.juice.settle(now)
                x += fx.glideX(now) * cell
                y += fx.glideY(now) * cell
            }
            with(art) { drawTile(x - cell / 2, y - cell / 2, pool.hue[i].toInt(), pool.special[i], hp, scale) }
            continue
        }
        val t = age / TileToss.FLIGHT_MS
        x += pool.x(i, age) * cell
        y += pool.y(i, age) * cell
        val leap = (age / 110f).coerceAtMost(1f)
        val scale = if (leap < 1f) 1 - TileToss.CROUCH + (.24f + TileToss.CROUCH) * leap * (2 - leap)
            else 1.24f - .62f * ((t - .166f) / .834f).coerceIn(0f, 1f)
        val alpha = if (t < .62f) 1f else 1 - (t - .62f) / .38f
        withTransform({
            translate(x, y)
            rotate(pool.turn(i, age), Offset.Zero)
        }) {
            with(art) { drawTile(-cell / 2, -cell / 2, pool.hue[i].toInt(), pool.special[i], hp, scale, alpha) }
            // It leaves in a flash, which is what says that this tile counted.
            val flare = 1 - age / 130f
            if (flare > 0f) {
                val side = cell * .93f * scale
                drawRoundRect(art.palette.specular, Offset(-side / 2, -side / 2), Size(side, side), CornerRadius(side * art.roundness), alpha = .75f * flare)
            }
        }
    }
}
