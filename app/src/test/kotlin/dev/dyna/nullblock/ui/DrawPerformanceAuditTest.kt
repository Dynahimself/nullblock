package dev.dyna.nullblock.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.FxEvent
import dev.dyna.nullblock.ui.game.*
import dev.dyna.nullblock.ui.theme.palette
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.management.ManagementFactory

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DrawPerformanceAuditTest {
    // Count application-side draw commands without including Robolectric's native paint shadows.
    // ScreensTest separately exercises the real renderer and pixel output.
    private class Probe(scope: CanvasDrawScope = CanvasDrawScope()) : DrawScope by scope {
        var ops = 0
        var last: DrawStyle? = null

        init {
            scope.drawContext.canvas = object : Canvas by Canvas(android.graphics.Canvas()) {
                override fun save() {}
                override fun restore() {}
                override fun translate(dx: Float, dy: Float) {}
                override fun scale(sx: Float, sy: Float) {}
                override fun rotate(degrees: Float) {}
            }
        }

        override fun drawRoundRect(color: Color, topLeft: Offset, size: Size, cornerRadius: CornerRadius,
            style: DrawStyle, alpha: Float, colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawRect(color: Color, topLeft: Offset, size: Size, alpha: Float, style: DrawStyle,
            colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawCircle(color: Color, radius: Float, center: Offset, alpha: Float, style: DrawStyle,
            colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }
    }

    @Test fun dragAndFullFxDrawAllocations() {
        val g = PlayfieldGeometry(1080f, 1700f, 3f, TrayLayout.STANDARD)
        val art = BlockArt(AppTheme.CATPPUCCIN_MOCHA.palette, BlockStyle.BEVEL_TACTILE, g.cell)
        val ink = FxInk(g.cell)
        val strokes = FieldStrokes(3f)
        val board = BoardState()
        for (i in 3..7) board.setCell(i, 1, SpecialTileType.NONE, 0)
        val piece = TrayPiece(PieceCatalog["TROMINO_3x1"])
        val drag = DragController()
        drag.begin(0, piece, board.findAllValidPlacements(piece.def), 160f, 1500f)
        drag.move(215f, 350f, g, 216f, 18f)
        drag.lift = 1f
        val fx = FxPlaybackController(RecordingFeedback())
        for (i in 0..63) board.setCell(i, (i % 8).toByte(), SpecialTileType.NONE, 0)
        fx.capture(board)
        fx.play(FxIntensity.FULL, ULong.MAX_VALUE, Lines(255),
            List(8) { FxEvent.NovaBlast(it * 8, 0, ULong.MAX_VALUE) }, true, 5, 800, 7, true)
        assertEquals(96, fx.particles.count)
        board.clear(ULong.MAX_VALUE)
        for (i in 3..7) board.setCell(i, 1, SpecialTileType.NONE, 0)
        val scope = Probe()
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        fun measure(label: String, frame: DrawScope.(Int) -> Unit): Double {
            fun sample(): Long {
                val start = bean.currentThreadAllocatedBytes
                repeat(512) { scope.frame(it) }
                return bean.currentThreadAllocatedBytes - start
            }
            repeat(5) { sample() }
            val ops = scope.ops
            val bytes = LongArray(5) { sample() }.sorted()[2] / 512.0
            println("AUDIT $label $bytes bytes/frame, ${(scope.ops - ops) / 2560} commands/frame")
            assertTrue(scope.ops - ops > 2560 * 10)
            assertTrue("$label $bytes bytes/frame", bytes < 64)
            return bytes
        }
        // Kotlin's receiver-function invocation boxes the frame index above 127.
        val control = measure("probe-control") { repeat(16) { drawRect(Color.Black) } }
        val moving = measure("drag+clear-ghost") {
            floating(drag, piece, 216f, art, g, 3f)
            ghost(board, piece, 0, GhostPreview.FULL, art.palette, g, 3f, strokes)
        }
        val effects = measure("full-FX") { drawFx(fx, 40f + (it and 127), art, ink, g) }
        assertTrue("drag allocations above probe overhead", moving <= control + 1)
        assertTrue("FX allocations above probe overhead", effects <= control + 1)
    }
}
