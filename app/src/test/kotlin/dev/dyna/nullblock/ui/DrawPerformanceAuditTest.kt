package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.FxEvent
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.crystal.*
import dev.dyna.nullblock.ui.game.*
import dev.dyna.nullblock.ui.theme.contrast
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.ui.words.*
import dev.dyna.nullblock.words.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    private class Probe(canvas: Canvas = silent(), scope: CanvasDrawScope = CanvasDrawScope()) : DrawScope by scope {
        var ops = 0
        var last: DrawStyle? = null

        init {
            scope.drawContext.canvas = canvas
        }

        private companion object {
            fun silent() = object : Canvas by Canvas(android.graphics.Canvas()) {
                override fun save() {}
                override fun restore() {}
                override fun translate(dx: Float, dy: Float) {}
                override fun scale(sx: Float, sy: Float) {}
                override fun rotate(degrees: Float) {}
                override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) {}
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

        override fun drawRect(brush: Brush, topLeft: Offset, size: Size, alpha: Float, style: DrawStyle,
            colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawRoundRect(brush: Brush, topLeft: Offset, size: Size, cornerRadius: CornerRadius, alpha: Float,
            style: DrawStyle, colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawPath(path: Path, color: Color, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?,
            blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawPath(path: Path, brush: Brush, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?,
            blendMode: BlendMode) {
            ops++
            last = style
        }

        override fun drawLine(color: Color, start: Offset, end: Offset, strokeWidth: Float, cap: StrokeCap,
            pathEffect: PathEffect?, alpha: Float, colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
        }

        override fun drawCircle(color: Color, radius: Float, center: Offset, alpha: Float, style: DrawStyle,
            colorFilter: ColorFilter?, blendMode: BlendMode) {
            ops++
            last = style
        }
    }

    /** The same for letters, which go to the platform's own canvas. It counts them and paints nothing. */
    private class Paper : android.graphics.Canvas() {
        var letters = 0
        override fun save() = 1
        override fun restore() {}
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
        override fun rotate(degrees: Float) {}
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: android.graphics.Paint) {
            letters++
        }
    }

    private val scope = Probe()
    private val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean

    /** Median bytes allocated per frame, once warm. */
    private fun measure(label: String, scope: Probe = this.scope, frame: DrawScope.(Int) -> Unit): Double {
        bean.isThreadAllocatedMemoryEnabled = true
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

    /** A full board with every special on it, then every kind of light at once over falling gems. */
    @Test fun crystalBoardAndHyperFxDrawAllocations() {
        val g = CrystalGeometry(996f, 1200f, 3f)
        val art = CrystalArt(AppTheme.HIGH_CONTRAST.palette, g.cell)
        val ink = CrystalInk(art.palette, g.cell)
        val specials = CrystalSpecial.entries
        val board = quietBoard(specials = (0..63).associateWith { specials[it % 5] })
        val fx = CrystalFxController(RecordingFeedback())
        fx.capture(board)
        fx.play(CrystalFxDensity.HYPER, listOf(
            CrystalFxEvent.MegaCombo(MegaComboKind.PRISM_NOVA, 27, 28, CrystalColor.AMBER, ULong.MAX_VALUE, cellsOf(27), cellsOf(3, 17, 40, 55),
                0uL, 800),
            CrystalFxEvent.BeamFire(1, 1, 10, true, BoardBitmask.row(1), BoardBitmask.row(1), 100),
            CrystalFxEvent.BeamFire(1, 1, 45, false, BoardBitmask.col(5), BoardBitmask.col(5) and BoardBitmask.row(1).inv(), 100),
            CrystalFxEvent.NovaDetonate(1, 1, 50, Grid.box(50, 1), Grid.box(50, 1), 100),
            CrystalFxEvent.PrismZap(1, 1, 36, CrystalColor.SAPPHIRE, cellsOf(36, 0, 7, 56, 63, 31), cellsOf(36, 0, 7, 56, 63, 31), 100),
            CrystalFxEvent.SpecialSpawn(1, 36, CrystalSpecial.PRISM, CrystalColor.RUBY, 200)), false)
        // Up to the first wave, where everything has gone off and nothing has faded.
        val clock = BroadcastFrameClock()
        val job = CoroutineScope(Dispatchers.Unconfined + clock).launch { fx.run() }
        var nanos = 0L
        while (fx.lights.count < 6) {
            clock.sendFrame(nanos)
            nanos += 8_000_000
            check(nanos < 4_000_000_000L) { "Only ${fx.lights.count} lights" }
        }
        repeat(5) {
            clock.sendFrame(nanos)
            nanos += 8_000_000
        }
        val now = fx.clockMs
        assertTrue("${fx.shards.count} shards, ${fx.lights.count} lights", fx.shards.count >= 100 && fx.lights.count >= 6)
        val control = measure("crystal probe-control") { repeat(16) { drawRect(Color.Black) } }
        val still = measure("crystal 64 gems at rest") {
            for (i in 0..63) with(art) { drawGem(i % 8 * cell, i / 8 * cell, board.color(i), board.special(i)) }
        }
        val gems = measure("crystal gems in motion") { drawMotion(fx, fx.flashAt + 20 + (it and 63), art, ink, g) }
        val light = measure("crystal HYPER light, ${fx.shards.count} shards, ${fx.lights.count} lights") {
            drawLight(fx, now + (it and 63), art, ink, g)
        }
        for ((name, bytes) in listOf("rest" to still, "motion" to gems, "light" to light)) {
            assertTrue("crystal $name allocates above probe overhead: $bytes", bytes <= control + 1)
        }
        job.cancel()
    }

    /** What every option of the PIECES and THEME tabs costs per frame, board by board, against an empty probe. */
    private fun audit(name: String, scope: Probe = this.scope, frame: DrawScope.(Int) -> Unit) {
        val control = measure("$name probe-control") { repeat(16) { drawRect(Color.Black) } }
        val bytes = measure(name, scope, frame)
        assertTrue("$name allocates above probe overhead: $bytes against $control", bytes <= control + 1)
    }

    /** Six in ten cells filled, with every special and armour at both strengths among them. */
    private fun mixedBoard() = BoardState().apply {
        val specials = SpecialTileType.entries
        for (i in 0..63) if (i % 5 < 3) specials[i % specials.size].let {
            setCell(i, (i % 8).toByte(), it, if (it == SpecialTileType.ARMOR) (1 + i / 8 % 2).toByte() else 0)
        }
    }

    @Test fun everyBlockTextureDrawsWithoutAllocating() {
        val g = PlayfieldGeometry(1080f, 1700f, 3f, TrayLayout.STANDARD)
        val board = mixedBoard()
        val strokes = FieldStrokes(3f)
        val piece = TrayPiece(PieceCatalog["TROMINO_3x1"])
        // One theme with pattern cues, one on paper: between them they take every branch.
        for (theme in listOf(AppTheme.HIGH_CONTRAST, AppTheme.SAKURA_CREAM)) for (style in BlockStyle.entries) {
            val art = BlockArt(theme.palette, style, g.cell)
            val floor = BoardFloor(theme.palette, BoardSurface.RECESSED, 3f)
            audit("blocks $style $theme") {
                board(board, art, floor, g, 3f)
                ghost(board, piece, 0, GhostPreview.FULL, art.palette, g, 3f, strokes)
                with(art) { drawPiece(piece, 40f, 1500f, .6f, .9f) }
            }
        }
    }

    @Test fun everyGemFinishDrawsWithoutAllocating() {
        val g = CrystalGeometry(996f, 1200f, 3f)
        val specials = CrystalSpecial.entries
        val board = quietBoard(specials = (0..63).associateWith { specials[it % 5] })
        assertEquals("the presets wear every shape there is", GemShape.entries.toSet(), GemPreset.entries.flatMap { it.shapes }.toSet())
        // Again one theme with pattern cues and one on paper, where the foil is laid differently.
        for (theme in listOf(AppTheme.HIGH_CONTRAST, AppTheme.SAKURA_CREAM)) for (style in CrystalStyle.entries) for (preset in GemPreset.entries) {
            val art = CrystalArt(theme.palette, g.cell, style, preset.shapes)
            audit("gems $style $preset $theme") {
                for (i in 0..63) with(art) {
                    drawGem(i % 8 * cell, i / 8 * cell, board.color(i), board.special(i), if (i % 7 == 0) 1.1f else 1f, if (i % 9 == 0) .3f else 1f)
                }
            }
        }
    }

    @Test fun everyLetterTileAndBoardSurfaceDrawsWithoutAllocating() {
        val words = WordGeometry(10, 996f, 996f, 3f)
        val puzzle = WordEngine(WordRunInfo(WordMode.CLASSIC, 5, WordCategory.NATURE)).puzzle
        val page = Probe(Canvas(Paper()))
        for (surface in BoardSurface.entries) for (style in WordTileStyle.entries) {
            val art = WordArt(AppTheme.HIGH_CONTRAST.palette, words.cell, 3f, style, surface)
            audit("letters $style on $surface", page) {
                letterWell(art, words, 3f)
                foundPill(puzzle.words[0].path, 0, 1f, art, words)
                letters(puzzle.grid, art, words)
            }
        }
        val blocks = PlayfieldGeometry(1080f, 1700f, 3f, TrayLayout.STANDARD)
        val crystals = CrystalGeometry(996f, 1200f, 3f)
        val board = mixedBoard()
        for (surface in BoardSurface.entries) for (theme in listOf(AppTheme.HIGH_CONTRAST, AppTheme.OCEAN_BREEZE)) {
            val floor = BoardFloor(theme.palette, surface, 3f)
            val art = BlockArt(theme.palette, BlockStyle.BEVEL_TACTILE, blocks.cell)
            audit("block board on $surface $theme") { board(board, art, floor, blocks, 3f) }
            audit("crystal board on $surface $theme") { crystalWell(floor, crystals, 3f) }
        }
    }

    /** A letter on every tile, board surface and theme, bare and under the pills that may cover it. */
    @Test fun lettersStayCrispOnEveryTile() {
        for (theme in AppTheme.entries) for (surface in BoardSurface.entries) for (style in WordTileStyle.entries) {
            val p = theme.palette
            val art = WordArt(p, 99f, 3f, style, surface)
            val grounds = if (style != WordTileStyle.CLEAN_INK) art.tiles.tones else when (surface) {
                BoardSurface.RECESSED -> listOf(art.page)
                BoardSurface.CHECKER -> listOf(art.floor.light, art.floor.dark)
                BoardSurface.SOFT_GLOW -> listOf(art.floor.glow, p.cell, art.floor.dusk)
            }
            for (ground in grounds) {
                val bare = contrast(art.tiles.ink, ground)
                assertTrue("$theme $style $surface: $bare", bare >= 6f)
                val rune = contrast(art.runeInk, ground)
                assertTrue("$theme $style $surface rune: $rune", rune >= 4.5f)
                for (hue in p.blocks) contrast(art.tiles.ink, hue.copy(alpha = WordArt.PILL).compositeOver(ground)).let {
                    assertTrue("$theme $style $surface under a found pill: $it", it >= 4.5f)
                }
                contrast(art.tiles.ink, p.accent.copy(alpha = WordArt.SWIPE).compositeOver(ground)).let {
                    assertTrue("$theme $style $surface under the swipe: $it", it >= 4.5f)
                }
            }
        }
    }

    /** Gradients are the one thing here with a native shader behind it. It must be made once per canvas size, not per frame. */
    @Test fun gradientsKeepTheirShader() {
        val art = CrystalArt(AppTheme.SAKURA_CREAM.palette, 120f, CrystalStyle.GLOSSY_CANDY)
        val floor = BoardFloor(AppTheme.SAKURA_CREAM.palette, BoardSurface.SOFT_GLOW, 3f)
        val real = CanvasDrawScope()
        val canvas = Canvas(ImageBitmap(960, 960))
        fun frame() = real.draw(Density(3f), LayoutDirection.Ltr, canvas, Size(960f, 960f)) {
            crystalWell(floor, CrystalGeometry(960f, 960f, 3f), 3f)
            for (i in 0..63) with(art) { drawGem(i % 8 * cell, i / 8 * cell, i % 6) }
        }
        fun shaders() = brushes(art) + brushes(floor)
        frame()
        val first = shaders().map(::shaderOf)
        assertTrue("${first.size} gradients", first.size >= 7 && first.none { it == null })
        repeat(5) { frame() }
        shaders().map(::shaderOf).forEachIndexed { i, shader -> assertSame(first[i], shader) }
    }

    /** Every brush reachable from [root] through its own fields, arrays and lazies. */
    private fun brushes(root: Any): List<ShaderBrush> {
        val seen = java.util.IdentityHashMap<Any, Unit>()
        val found = mutableListOf<ShaderBrush>()
        fun visit(at: Any?) {
            if (at == null || at is String || at is Number || at is Boolean || at is Enum<*> || seen.put(at, Unit) != null) return
            when {
                at is ShaderBrush -> found += at
                at is Lazy<*> -> if (at.isInitialized()) visit(at.value)
                at is Array<*> -> at.forEach(::visit)
                at.javaClass.name.startsWith("dev.dyna.nullblock.ui") && at !is dev.dyna.nullblock.ui.theme.Palette ->
                    for (field in at.javaClass.declaredFields) if (!field.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(field.modifiers)) {
                        field.isAccessible = true
                        visit(field.get(at))
                    }
            }
        }
        visit(root)
        return found
    }

    /** Compose keeps the platform shader inside a wrapper of its own. */
    private fun shaderOf(brush: ShaderBrush): Any? {
        val wrapper = ShaderBrush::class.java.getDeclaredField("internalTransformShader").apply { isAccessible = true }.get(brush) ?: return null
        return wrapper.javaClass.declaredFields.first { it.type == android.graphics.Shader::class.java }.apply { isAccessible = true }.get(wrapper)
    }

    /** Ten by ten letters, eight pills, runes, a hint and a live swipe, then the brightest find HYPER can throw at them. */
    @Test fun wordBoardSwipeAndHyperFxDrawAllocations() {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val art = WordArt(AppTheme.CATPPUCCIN_MOCHA.palette, g.cell, 3f)
        // The eighth word crosses a rune, so its rings and its flare are in the picture too.
        val (game, last) = (1L..500L).firstNotNullOf { seed ->
            val game = WordEngine.restore(WordEngine(WordRunInfo(WordMode.CIPHER, seed, WordCategory.ARCANA)).snapshot().copy(charge = 100))
            val puzzle = game.puzzle
            puzzle.words.indices.firstOrNull { i -> puzzle.words[i].path.cells().count(puzzle::isBonus) >= 2 }?.let { game to it }
        }
        for (i in game.puzzle.words.indices) if (i != last && game.foundCount < 7) assertEquals(WordSwipe.FOUND, game.find(i))
        val open = game.open().first { it != last }
        val swipe = game.puzzle.words[open].path
        val fx = WordFxController(RecordingFeedback())
        val touch = WordTouch()
        touch.press(swipe.start, 10)
        assertTrue(touch.drag(g, g.centerX(swipe.end) + 6f, g.centerY(swipe.end) - 4f))
        assertEquals(swipe, touch.path)

        val paper = Paper()
        val page = Probe(Canvas(paper))
        val control = measure("words probe-control") { repeat(16) { drawRect(Color.Black) } }
        val board = measure("words 10x10 letters, 7 pills, runes", page) {
            letterWell(art, g, 3f)
            marks(game, fx, -1f, art, g)
            letters(game.puzzle.grid, art, g)
        }
        assertTrue("every letter is drawn, every frame", paper.letters >= 2560 * 100)
        val live = measure("words live swipe, ${touch.length} letters", page) {
            capsule(touch, art, g)
            fingertip(touch, game.puzzle.grid, art, g)
            repeat(3) { drawRect(Color.Black) }
            spell(touch.path, touch.direction, game.puzzle.grid, art.letters, art.palette, art.edge)
        }

        // Up to where the second rune has gone off and nothing has faded.
        fx.capture(game)
        assertEquals(WordSwipe.FOUND, game.find(last))
        assertEquals(8, game.foundCount)
        fx.play(WordFxDensity.HYPER, game.events)
        val clock = BroadcastFrameClock()
        val job = CoroutineScope(Dispatchers.Unconfined + clock).launch { fx.run() }
        var nanos = 0L
        while (fx.clockMs < 150f) {
            clock.sendFrame(nanos)
            nanos += 8_000_000
        }
        val now = fx.clockMs
        assertTrue("${fx.shards.count} sparks, ${fx.runes} runes", fx.shards.count >= 20 && fx.runes >= 2)
        val closing = measure("words 8th pill closing", page) {
            marks(game, fx, now + (it and 63), art, g)
            letters(game.puzzle.grid, art, g)
        }
        val light = measure("words HYPER light, ${fx.shards.count} sparks, ${fx.runes} runes", page) {
            drawWordLight(fx, now + (it and 63), art, g)
        }
        // All of it at once: the worst frame there is.
        val all = measure("words everything at once", page) {
            letterWell(art, g, 3f)
            marks(game, fx, now + (it and 63), art, g)
            capsule(touch, art, g)
            letters(game.puzzle.grid, art, g)
            fingertip(touch, game.puzzle.grid, art, g)
            drawWordLight(fx, now + (it and 63), art, g)
        }
        for ((name, bytes) in listOf("board" to board, "swipe" to live, "closing pill" to closing, "light" to light, "everything" to all)) {
            assertTrue("words $name allocates above probe overhead: $bytes against $control", bytes <= control + 1)
        }
        job.cancel()
    }

    /**
     * The fullest frames JUICY has: a piece still landing, two lines and a column going, paper, gold and a
     * new best. The board leaves the landing tiles out and the effects draw them, so both are measured together.
     */
    @Test fun juicyLandingsAndClearsDrawWithoutAllocating() {
        val g = PlayfieldGeometry(1080f, 1700f, 3f, TrayLayout.STANDARD)
        val ink = FxInk(g.cell)
        val piece = TrayPiece(PieceCatalog["SQUARE_3x3"])
        val drag = DragController()
        for (theme in listOf(AppTheme.HIGH_CONTRAST, AppTheme.SAKURA_CREAM)) for (style in listOf(BlockStyle.BEVEL_TACTILE, BlockStyle.GLOSSY_JELLY)) {
            val art = BlockArt(theme.palette, style, g.cell)
            val floor = BoardFloor(theme.palette, BoardSurface.CHECKER, 3f)
            for (level in JuiceLevel.entries) {
                val board = mixedBoard()
                for (r in 2..4) for (c in 2..4) board.setCell(r * 8 + c, 0, SpecialTileType.NONE, 0)
                for (c in 0..7) for (r in 2..3) if (c !in 2..4) board.setCell(r * 8 + c, (c % 8).toByte(), SpecialTileType.NONE, 0)
                val fx = FxPlaybackController(RecordingFeedback())
                fx.capture(board)
                fx.stamp(piece, 2, 2)
                val gone = BoardBitmask.row(2) or BoardBitmask.row(3)
                board.clear(gone)
                fx.play(FxIntensity.FULL, gone, Lines(0b1100), listOf(FxEvent.LineClearWave(Lines(0b1100), 300)), false, 4, 900, 7, false,
                    juiceLevel = level, newBest = true)
                val seated = if (level == JuiceLevel.CALM) 0 else 3
                if (level == JuiceLevel.ARCADE) assertTrue("the tiles around it are shoved as well", fx.seating.countOneBits() > seated)
                else assertEquals("three tiles of the piece stay", seated, fx.seating.countOneBits())
                if (level == JuiceLevel.JUICY) assertTrue("a full sky: ${fx.particles.count}", fx.particles.count > 140)
                val name = "$level $style $theme"
                audit("block landing, $name") {
                    board(board, art, floor, g, 3f, fx.seating)
                    drawFx(fx, (it and 127).toFloat(), art, ink, g)
                    fx.knock((it and 127).toFloat())
                }
                audit("block clear, $name") {
                    board(board, art, floor, g, 3f, fx.seating)
                    drawFx(fx, 90f + (it and 255), art, ink, g)
                    fx.knock(90f + (it and 255))
                }
                if (level == JuiceLevel.ARCADE) {
                    assertTrue("every tile that left is in the air: ${fx.toss.count}", fx.toss.count == 16)
                    fx.cancel()
                    fx.rise(board, FxIntensity.FULL, level)
                    audit("block rise, $name") {
                        board(board, art, floor, g, 3f, fx.seating)
                        drawFx(fx, 60f + (it and 255), art, ink, g)
                    }
                    fx.cancel()
                    fx.fall(board, FxIntensity.FULL, level)
                    audit("block bow, $name") {
                        board(board, art, floor, g, 3f, fx.seating)
                        drawFx(fx, (it and 511).toFloat(), art, ink, g)
                    }
                    fx.cancel()
                }
                audit("piece in hand, $name") {
                    if (it == 0) {
                        drag.begin(0, piece, 0uL, 300f, 1500f)
                        drag.lift = 1f
                        drag.flex = .1f
                    }
                    board(board, art, floor, g, 3f)
                    floating(drag, piece, 216f, art, g, 3f)
                }
            }
        }
    }

    @Test fun aWaveChangeDrawAllocations() {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val art = WordArt(AppTheme.CATPPUCCIN_MOCHA.palette, g.cell, 3f)
        val game = WordEngine(WordRunInfo(WordMode.ZEN, 5, WordCategory.NATURE))
        while (game.open().size > 1) game.find(game.open().first())
        val fx = WordFxController(RecordingFeedback())
        fx.capture(game)
        game.find(game.open().single())
        fx.play(WordFxDensity.HYPER, game.events, calm = true)
        val page = Probe(Canvas(Paper()))
        val control = measure("wave probe-control") { repeat(16) { drawRect(Color.Black) } }
        val old = measure("words wave leaving", page) {
            dealLetters(fx, fx.clearedAt + (it and 127), game.puzzle.grid, art, g)
            drawWordLight(fx, fx.clearedAt + (it and 127), art, g)
        }
        val new = measure("words wave arriving", page) {
            dealLetters(fx, fx.dealtAt + (it and 127), game.puzzle.grid, art, g)
            repeat(16) { drawRect(Color.Black) }
        }
        assertTrue("leaving $old against $control", old <= control + 1)
        assertTrue("arriving $new against $control", new <= control + 1)
        fx.cancel()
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
        // Kotlin's receiver-function invocation boxes the frame index above 127.
        val control = measure("probe-control") { repeat(16) { drawRect(Color.Black) } }
        val moving = measure("drag+clear-ghost") {
            floating(drag, piece, 216f, art, g, 3f)
            ghost(board, piece, 0, GhostPreview.FULL, art.palette, g, 3f, strokes)
        }
        val effects = measure("full-FX") { drawFx(fx, 40f + (it and 127), art, ink, g) }
        for (i in 0..63) board.setCell(i, (i % 8).toByte(), SpecialTileType.NONE, 0)
        fx.capture(board)
        val relief = BoardBitmask.row(2) or BoardBitmask.row(5) or BoardBitmask.col(1) or BoardBitmask.col(6)
        fx.play(FxIntensity.FULL, relief, Lines(0), emptyList(), false, 0, 0, 0, false, Lines(0b100100 or (0b1000010 shl 8)), relief)
        val breath = measure("zen relief") { drawFx(fx, fx.reliefAt + 20 + (it and 127), art, ink, g) }
        assertTrue("relief allocations above probe overhead", breath <= control + 1)
        assertTrue("drag allocations above probe overhead", moving <= control + 1)
        assertTrue("FX allocations above probe overhead", effects <= control + 1)
    }
}
