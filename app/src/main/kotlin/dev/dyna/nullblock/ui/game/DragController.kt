package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.dyna.nullblock.engine.PieceDef
import dev.dyna.nullblock.engine.TrayPiece
import kotlin.math.hypot

/**
 * The piece in the air. Position and lift are read only inside draw and placement lambdas,
 * so a 120 Hz drag re-records one layer and recomposes nothing. [anchor] changes only when
 * the snapped cell does, which is what the ghost layer listens to.
 */
@Stable
class DragController {
    var slot by mutableIntStateOf(-1)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    /** 0 is resting in the tray, 1 is board scale above the finger. */
    var lift by mutableFloatStateOf(0f)
    /** How much larger the piece is than its lift alone would make it, as a share. Zero at rest. */
    var flex by mutableFloatStateOf(0f)
    /** Snapped board cell of the piece's top-left corner, or -1. */
    var anchor by mutableIntStateOf(-1)
        private set
    /** How the piece leans on its way. Looks only. */
    internal val sway = Sway()
    var piece by mutableStateOf<TrayPiece?>(null)
        private set
    var held by mutableStateOf(false)
        private set
    /** Times the piece moved on from one legal cell to a different one. */
    var switches by mutableIntStateOf(0)
        private set
    private var valid = 0uL
    private var lastCell = -1
    /** Where the finger picked the piece up, and whether it was a mouse. Fixed for the whole drag. */
    private var grabX = 0f
    private var grabY = 0f
    private var cursor = false
    private var armed = false

    fun begin(slot: Int, piece: TrayPiece, valid: ULong, x: Float, y: Float, cursor: Boolean = false) {
        this.piece = piece
        this.valid = valid
        this.x = x
        this.y = y
        grabX = x
        grabY = y
        this.cursor = cursor
        lift = 0f
        flex = 0f
        anchor = -1
        lastCell = -1
        switches = 0
        armed = false
        sway.clear()
        held = true
        this.slot = slot
    }

    /** Returns true when the piece settles over a new legal cell. It leans up to [lean] degrees behind the hand. */
    fun move(x: Float, y: Float, geometry: PlayfieldGeometry, thumbLift: Float, slop: Float, lean: Float = 0f): Boolean {
        val def = piece?.def ?: return false
        if (!held) return false
        sway.push((x - this.x) / geometry.cell, lean)
        this.x = x
        this.y = y
        // A plain tap must never drop a piece on whatever lies above the tray.
        if (!armed && hypot(x - grabX, y - grabY) < slop) return false
        armed = true
        val next = if (geometry.returned(x, y, grabX, grabY, slop)) -1
            else SnapResolver.resolve(valid, geometry.columnOf(def, x), geometry.rowOf(def, bottom(def, geometry, thumbLift)), anchor)
        if (next == anchor) return false
        anchor = next
        if (next < 0 || next == lastCell) return false
        if (lastCell >= 0) switches++
        lastCell = next
        sway.snap(lean)
        return true
    }

    /** Bottom edge of the piece once it is fully off the tray, at this [thumbLift]. */
    fun bottom(def: PieceDef, geometry: PlayfieldGeometry, thumbLift: Float) =
        geometry.bottomOf(def, x, y, if (cursor) PlayfieldGeometry.CURSOR else thumbLift, grabX, grabY)

    /** The finger is gone. The piece stays visible while it glides back to its slot. */
    fun release() {
        held = false
        anchor = -1
    }

    fun clear() {
        held = false
        anchor = -1
        lift = 0f
        flex = 0f
        sway.clear()
        slot = -1
        piece = null
    }

    /** One swing of the piece in the air, ending where it began. */
    internal suspend fun spring(kick: Kick) = animate(0f, 0f, kick.velocity, kick.spec) { value, _ -> flex = value }
}
