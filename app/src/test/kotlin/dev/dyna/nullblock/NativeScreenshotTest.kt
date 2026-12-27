package dev.dyna.nullblock

import android.graphics.Bitmap
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.crystal.CrystalModeMemory
import dev.dyna.nullblock.ui.game.BlockArt
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.NullBlockTheme
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.theme.contrast
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.ui.words.WordModeMemory
import dev.dyna.nullblock.words.*
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class NativeScreenshotTest : GraphTest() {
    @Test fun shell() {
        val file = captureNativePng("shell") { NullBlockShell() }
        assertArrayEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10),
            file.inputStream().use { it.readNBytes(8) })
        val image = android.graphics.BitmapFactory.decodeFile(file.path)
        assertEquals(1080, image.width)
        assertEquals(2400, image.height)
        val background = image.getPixel(0, 0)
        assertEquals(0xff1e1e2e.toInt(), background)
        var foreground = 0
        var teal = 0
        for (y in 0 until image.height step 4) {
            for (x in 0 until image.width step 4) {
                val pixel = image.getPixel(x, y)
                if (pixel != background) foreground++
                if (pixel == 0xff94e2d5.toInt()) teal++
            }
        }
        assertTrue("Only $foreground foreground samples", foreground > 4000)
        assertTrue("Missing logo", teal > 1000)
    }

    // The game itself, reached by playing and dressed through the same settings a player would tap.

    private fun open(graph: AppGraph, ready: () -> Boolean, block: Phone.() -> Unit) {
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved board", ready)
            idle(600)
            block()
        }
    }

    private fun blocks(name: String, mode: GameMode, look: (AppSettings) -> AppSettings, wanted: (GameEngine) -> Boolean) {
        val graph = testGraph(name)
        ModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        repeat(2) { Bot(it, .5).play(graph, GameEngine(RunInfo(mode, seedOf(40L + it))), 160) }
        val (seed, moves) = (1L..400L).firstNotNullOf { seed ->
            val game = GameEngine(RunInfo(mode, seedOf(seed)))
            val bot = Bot(seed.toInt(), .9)
            var at = -1
            while (at < 0 && game.death == null && game.moves < 90) {
                val (slot, cell) = bot.choose(game) ?: break
                game.place(slot, cell / 8, cell % 8)
                if (game.death == null && game.moves > 24 && wanted(game)) at = game.moves
            }
            if (at < 0) null else seed to at
        }
        val game = GameEngine(RunInfo(mode, seedOf(seed)))
        val bot = Bot(seed.toInt(), .9)
        graph.telemetry.checkpoint(game)
        while (game.moves < moves) {
            val (slot, cell) = bot.choose(game)!!
            game.place(slot, cell / 8, cell % 8)
            graph.telemetry.recordMove(game, MoveTiming(900, 300, 0, System.currentTimeMillis()))
        }
        runBlocking { graph.telemetry.flush() }
        graph.settings.update(look)
        open(graph, { graph.session.engine != null && !graph.session.busy }) { png(name) }
    }

    private fun full(game: GameEngine, cells: IntRange) = game.board.mask.bits.countOneBits() in cells && (0..2).all { game.piece(it) != null }

    @Test fun sakuraJellyBlocks() = blocks("v4_sakura_block_jelly", GameMode.PURE, {
        it.copy(theme = AppTheme.SAKURA_CREAM, blockStyle = BlockStyle.GLOSSY_JELLY)
    }) { full(it, 26..38) && it.comboStreak in 2..6 }

    @Test fun starlightQuiltBlocks() = blocks("v4_starlight_block_quilt", GameMode.FLUX, {
        it.copy(theme = AppTheme.STARLIGHT_BERRY, blockStyle = BlockStyle.QUILT_SOFT, boardSurface = BoardSurface.SOFT_GLOW)
    }) { game -> full(game, 28..42) && (0..63).map { game.board.special(it) }.toSet().size >= 4 }

    /**
     * The best moment there is: a double at full juice that takes the run past its best. Both runs are played by
     * a bot, the older one given up at a score the double will just pass.
     */
    private fun newBest(name: String, atMs: Int, look: (AppSettings) -> AppSettings) {
        val graph = testGraph(name)
        val mode = GameMode.PURE
        ModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        fun play(seed: Long, care: Double, until: (GameEngine, Long) -> Boolean): Pair<GameEngine, Long>? {
            val game = GameEngine(RunInfo(mode, seedOf(seed)))
            val bot = Bot(seed.toInt(), care)
            while (game.death == null && game.moves < 90) {
                val before = game.score
                val (slot, cell) = bot.choose(game) ?: break
                game.place(slot, cell / 8, cell % 8)
                if (until(game, before)) return game to before
            }
            return null
        }
        // In the middle of the board, with one tile or more of the piece left standing.
        val (seed, end) = (1L..900L).firstNotNullOf { seed ->
            play(seed, .9) { game, _ ->
                val left = game.lastMove.let { it.piece.def.maskAt(it.row * 8 + it.col) and it.lines.cells.inv() }
                val middle = game.lastMove.let { it.lines.count == 2 && !it.perfect && it.row in 2..4 }
                game.moves > 18 && middle && left != 0uL && game.board.mask.bits.countOneBits() in 18..34 && game.comboStreak in 2..5
            }?.let { seed to it }
        }
        val (after, before) = end
        val (older, moves) = (901L..1900L).firstNotNullOf { other ->
            play(other, .8) { game, _ -> game.score >= before }?.first?.takeIf { it.score in before + 1..<after.score }?.let { other to it.moves }
        }
        fun record(seed: Long, care: Double, moves: Int): Pair<GameEngine, Bot> {
            val game = GameEngine(RunInfo(mode, seedOf(seed)))
            val bot = Bot(seed.toInt(), care)
            graph.telemetry.checkpoint(game)
            while (game.moves < moves) {
                val (slot, cell) = bot.choose(game)!!
                game.place(slot, cell / 8, cell % 8)
                graph.telemetry.recordMove(game, MoveTiming(900, 300, 0, System.currentTimeMillis()))
            }
            return game to bot
        }
        val past = record(older, .8, moves).first
        past.forfeit()
        graph.telemetry.checkpoint(past)
        val bot = record(seed, .9, after.moves - 1).second
        runBlocking { graph.telemetry.flush() }
        graph.settings.update(look)
        open(graph, { graph.session.engine != null && !graph.session.busy }) {
            val s = graph.session
            assertEquals(past.score, s.priorBest)
            assertFalse(s.bestCelebrated)
            val (slot, cell) = bot.choose(s.engine!!)!!
            assertNotNull(s.grab(slot))
            assertTrue(s.drop(slot, cell / 8, cell % 8, 0))
            assertTrue(s.bestCelebrated)
            // By the effect's own clock. Taking the picture is a frame of its own.
            pumpUntil("$atMs ms") { s.fx.clockMs >= atMs - 20 }
            assertTrue(shows("NEW BEST!"))
            png(name)
            idle(1500)
            assertEquals(-1f, s.fx.clockMs, 0f)
            assertTrue(shows("New best"))
        }
    }

    @Test fun juicyNewBestClear() = newBest("v4_block_juicy_clear", 130) {
        it.copy(theme = AppTheme.SUNSET_ARCADE, blockStyle = BlockStyle.GLOSSY_JELLY, juice = JuiceLevel.JUICY)
    }

    private fun crystals(name: String, look: (AppSettings) -> AppSettings) {
        val graph = testGraph(name)
        graph.games.game = ActiveGame.CRYSTAL
        CrystalModeMemory(RuntimeEnvironment.getApplication()).mode = CrystalMode.CLASSIC
        val past = CrystalEngine(crystalInfo(CrystalMode.CLASSIC, 77))
        CrystalBot(4, .95).play(graph, past)
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seedOf(9)))
        CrystalBot(8, .7).play(graph, game, 11)
        // One of each special, saved into the run the way the engine saves them.
        rewriteCrystals(graph, game) { s ->
            s.copy(board = s.board.copy().apply {
                for ((cell, special) in mapOf(10 to CrystalSpecial.BEAM_H, 29 to CrystalSpecial.BEAM_V, 43 to CrystalSpecial.NOVA, 37 to CrystalSpecial.PRISM))
                    set(cell, color(cell), special)
            })
        }
        graph.settings.update(look)
        open(graph, { graph.crystalSession.engine != null && !graph.crystalSession.busy }) { png(name) }
    }

    @Test fun matchaCozyCrystals() = crystals("v4_matcha_crystal_cozy") {
        it.copy(theme = AppTheme.MATCHA_GARDEN, crystalStyle = CrystalStyle.ENAMEL_PIN, gemShapes = GemPreset.COZY.shapes, boardSurface = BoardSurface.SOFT_GLOW)
    }

    @Test fun sunsetCandyCrystals() = crystals("v4_sunset_crystal_candy") {
        it.copy(theme = AppTheme.SUNSET_ARCADE, crystalStyle = CrystalStyle.GLOSSY_CANDY, gemShapes = GemPreset.CANDY.shapes, boardSurface = BoardSurface.CHECKER)
    }

    private fun words(name: String, category: WordCategory, look: (AppSettings) -> AppSettings) {
        val graph = testGraph(name)
        graph.games.game = ActiveGame.WORDS
        with(WordModeMemory(RuntimeEnvironment.getApplication())) {
            this.mode = WordMode.CLASSIC
            this.category = category
        }
        WordBot(8, .8).play(graph, WordEngine(WordRunInfo(WordMode.CLASSIC, seedOf(9), category)), 4)
        graph.settings.update(look)
        open(graph, { graph.wordSession.engine != null && !graph.wordSession.busy }) {
            val s = graph.wordSession
            val puzzle = s.engine!!.puzzle
            val word = puzzle.words.indices.filter { !s.engine!!.isFound(it) }.maxBy { puzzle.words[it].text.length }.let { puzzle.words[it].path }
            // With a swipe under way, so ink, found pills and the live one are all in the picture.
            val f = letters(10)
            drag(f.x(word.start), f.y(word.start), f.x(word.end), f.y(word.end), 14)
            png(name)
            touch(MotionEvent.ACTION_CANCEL, f.x(word.end), f.y(word.end))
        }
    }

    @Test fun latteWoodenWords() = words("v4_latte_words_wood", WordCategory.NATURE) {
        it.copy(theme = AppTheme.CATPPUCCIN_LATTE, wordTiles = WordTileStyle.WOOD_TILES)
    }

    @Test fun oceanKeyCapWords() = words("v4_ocean_words_caps", WordCategory.COSMOS) {
        it.copy(theme = AppTheme.OCEAN_BREEZE, wordTiles = WordTileStyle.CANDY_CAPS, boardSurface = BoardSurface.SOFT_GLOW)
    }

    /** Bounds are clipped to what shows, so a card that runs under the tab bar would end exactly at its edge. */
    private fun Phone.whole(vararg cards: String) {
        val edge = bounds("TELEMETRY").top
        for (card in cards) with(bounds(card, exact = true)) { assertTrue("$card at $top..$bottom, over $edge", height > 150 && bottom < edge - 20) }
    }

    /** The longest names at the largest text most people use. Names give way with an ellipsis and push nothing off a card. */
    @Test fun settingsInLargeText() {
        val graph = testGraph("v4large")
        graph.settings.update { it.copy(theme = AppTheme.STARLIGHT_BERRY) }
        graph.setResumed(true)
        graph.start()
        onPhone({ CompositionLocalProvider(LocalDensity provides Density(3f, 1.3f)) { NullBlockRoot(graph) } }) {
            pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
            click("SETTINGS")
            idle(300)
            height = 2860
            whole("Recessed", "Checker", "Soft glow")
            png("extra_settings_large_text")
        }
    }

    @Test fun settingsTabs() {
        val graph = testGraph("v4settings")
        graph.settings.update { it.copy(theme = AppTheme.SAKURA_CREAM, blockStyle = BlockStyle.GLOSSY_JELLY, crystalStyle = CrystalStyle.GLOSSY_CANDY,
            gemShapes = GemPreset.COZY.shapes, wordTiles = WordTileStyle.SOFT_TILES) }
        open(graph, { graph.session.engine != null && !graph.session.busy }) {
            click("SETTINGS")
            idle(300)
            for (name in listOf("Sakura Cream", "Latte", "Matcha Garden", "Ocean Breeze", "Mocha", "AMOLED", "Nord", "Contrast", "Sunset Arcade",
                "Starlight Berry", "Recessed", "Checker", "Soft glow", "Cozy & Bright", "Dark & Arcade")) assertTrue(name, shows(name))
            assertTrue(selected("Sakura Cream") && selected("Recessed"))
            // A screen long enough to show the whole page, down to the last card, in one picture.
            height = 2760
            whole("Recessed", "Checker", "Soft glow")
            png("v4_settings_theme")
            height = 2400
            click("PIECES")
            idle(100)
            assertTrue(selected("Jelly") && selected("Candy") && selected("Cozy") && selected("Heart") && selected("Soft tiles"))
            png("v4_settings_pieces")
            // Down to the gem customizer and the letter tiles.
            drag(540f, 2000f, 540f, 760f, 24)
            touch(MotionEvent.ACTION_UP, 540f, 760f)
            idle(1200)
            // Ruby takes the paw Quartz wears, so Quartz gets Ruby's heart.
            click("Paw")
            assertEquals(GemShape.PAW, graph.settings.settings.value.gemShapes[0])
            assertEquals(GemShape.HEART, graph.settings.settings.value.gemShapes[5])
            click("Quartz gem")
            assertTrue(selected("Heart") && shows("Choose a shape for Quartz"))
            height = 2900
            whole("Clean ink", "Soft tiles", "Wood tiles", "Candy caps")
            png("v4_settings_gems")
            height = 2400
            click("FEEL")
            idle(100)
            for ((row, option) in listOf("Sound pack" to "Cozy", "Juice" to "Juicy", "Swap hint" to "15 s")) clickBeside(row, option)
            with(graph.settings.settings.value) {
                assertEquals(SoundPack.COZY, soundPack)
                assertEquals(JuiceLevel.JUICY, juice)
                assertEquals(SwapHint.CALM_15S, swapHint)
            }
            png("v4_settings_feel")
            click("DATA")
            idle(100)
            png("v4_settings_data")
        }
    }

    /** All eight textures: eight hues, a joined pair, every Flux mark, in the dark, on paper and with pattern cues. */
    @Test fun blockTextures() {
        captureNativePng("v4_block_textures_sheet") {
            Column(Modifier.fillMaxSize()) {
                for (theme in listOf(AppTheme.CATPPUCCIN_MOCHA, AppTheme.SAKURA_CREAM, AppTheme.HIGH_CONTRAST)) NullBlockTheme(AppSettings(theme = theme)) {
                    val p = LocalPalette.current
                    Column(Modifier.fillMaxWidth().weight(if (theme == AppTheme.HIGH_CONTRAST) .72f else 1f).background(p.base).padding(horizontal = 10.dp, vertical = 5.dp),
                        Arrangement.SpaceEvenly) {
                        for (style in BlockStyle.entries) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(style.name.substringBefore('_'), style = Type.tiny, color = p.subtext, modifier = Modifier.width(48.dp))
                            Canvas(Modifier.fillMaxWidth().height(if (theme == AppTheme.HIGH_CONTRAST) 24.dp else 34.dp)) {
                                val cell = minOf(size.height, size.width / 13.4f)
                                val art = BlockArt(p, style, cell)
                                drawRoundRect(p.cell, cornerRadius = CornerRadius(cell * .2f))
                                with(art) {
                                    for (i in 0..7) drawTile(i * cell, 0f, i)
                                    val marks = listOf(SpecialTileType.NOVA to 0, SpecialTileType.PRISM to 0, SpecialTileType.ARMOR to 2,
                                        SpecialTileType.ARMOR to 1, SpecialTileType.AMP to 0)
                                    marks.forEachIndexed { i, (special, hp) -> drawTile((8.3f + i) * cell, 0f, (i * 3 + 2) % 8, special, hp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Every pixel of [shape] in holo foil. [Foil.pale] and [Foil.lost] are the shares under 3:1 and under 2:1. */
    private fun foil(p: Palette, shape: GemShape, color: Int): Foil {
        val side = 120
        val image = ImageBitmap(side, side)
        val art = CrystalArt(p, side.toFloat(), CrystalStyle.HOLO_PRISM, List(6) { shape })
        CanvasDrawScope().draw(Density(3f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(120f, 120f)) {
            with(art) { drawGem(0f, 0f, color) }
        }
        val pixels = IntArray(side * side).also { image.readPixels(it) }
        fun solid(i: Int) = pixels[i] ushr 24 == 255
        val body = pixels.indices.filter(::solid)
        // Solid pixels with bare cell within two steps, on any side.
        val edge = body.filter { i -> listOf(-2, 2, -2 * side, 2 * side).any { i + it in pixels.indices && !solid(i + it) } }
        fun contrasts(of: List<Int>) = of.map { contrast(Color(pixels[it]), p.cell) }.sorted()
        val all = contrasts(body)
        val tones = body.map { Color(pixels[it]) }
        val mean = Color(tones.map { it.red }.average().toFloat(), tones.map { it.green }.average().toFloat(), tones.map { it.blue }.average().toFloat())
        return Foil(all[all.size / 2], all.count { it < 3f } / all.size.toFloat(), all.count { it < 2f } / all.size.toFloat(),
            contrasts(edge).let { it[it.size / 2] }, mean)
    }

    private fun far(a: Color, b: Color): Float {
        val x = a.convert(ColorSpaces.Oklab)
        val y = b.convert(ColorSpaces.Oklab)
        return kotlin.math.hypot(kotlin.math.hypot(x.red - y.red, x.green - y.green), x.blue - y.blue)
    }

    /** Foil that shines on black can bleach on paper. Measured as it is drawn: all sixteen shapes in all six hues. */
    @Test fun holoFoilHoldsItsOwnOnPaper() {
        for (theme in AppTheme.entries.filter { it.palette.isLight }) with(theme.palette) {
            val foils = GemShape.entries.flatMap { shape -> crystals.indices.map { Triple(shape, it, foil(this, shape, it)) } }
            println("AUDIT holo on $theme: median ${"%.2f".format(foils.minOf { it.third.median })}:1 or better, at most " +
                "${"%.1f".format(foils.maxOf { it.third.pale } * 100)}% under 3:1 and ${"%.1f".format(foils.maxOf { it.third.lost } * 100)}% under 2:1, " +
                "edge ${"%.2f".format(foils.minOf { it.third.rim })}:1 or better")
            for ((shape, i, foil) in foils.sortedByDescending { it.third.pale }) {
                val name = "$theme $shape ${CrystalColor.entries[i]}"
                assertTrue("$name body ${foil.median}", foil.median >= 3.3f)
                assertTrue("$name pale ${foil.pale}", foil.pale <= .3f)
                assertTrue("$name lost ${foil.lost}", foil.lost <= .12f)
                assertTrue("$name edge ${foil.rim}", foil.rim >= 4.5f)
                assertEquals("$name is taken for another gem", i, crystals.indices.minBy { far(foil.mean, crystals[it]) })
            }
        }
    }

    /** The foil on each paper skin, every shape at the size of a board and larger. */
    @Test fun holoOnPaper() {
        captureNativePng("v4_holo_light_sheet") {
            Column(Modifier.fillMaxSize()) {
                for (theme in AppTheme.entries.filter { it.palette.isLight }) NullBlockTheme(AppSettings(theme = theme)) {
                    val p = LocalPalette.current
                    Canvas(Modifier.fillMaxWidth().weight(1f).background(p.cell)) {
                        val side = size.height / 4.2f
                        val pitch = size.width / 8
                        GemShape.entries.forEachIndexed { i, shape ->
                            val art = CrystalArt(p, minOf(side, pitch), CrystalStyle.HOLO_PRISM, List(6) { shape })
                            for (row in 0..1) with(art) { drawGem(i % 8 * pitch, (i / 8 + row * 2) * side + side * .1f, (i + i / 8 * 3 + row * 2) % 6) }
                        }
                    }
                }
            }
        }
    }

    /** Sixteen silhouettes in six finishes, then the four inlays on the shapes that make them hardest, and the smallest size there is. */
    @Test fun gemCatalog() {
        captureNativePng("v4_gem_catalog_sheet") {
            Column(Modifier.fillMaxSize()) {
                for (theme in listOf(AppTheme.CATPPUCCIN_MOCHA, AppTheme.SAKURA_CREAM)) NullBlockTheme(AppSettings(theme = theme)) {
                    val p = LocalPalette.current
                    Canvas(Modifier.fillMaxWidth().weight(1f).background(p.cell)) {
                        // Three finishes large on each skin, the others at the size of a list icon.
                        val large = if (theme.palette.isLight) listOf(CrystalStyle.GLOSSY_CANDY, CrystalStyle.HOLO_PRISM, CrystalStyle.PIXEL_GEM)
                            else listOf(CrystalStyle.FACETED, CrystalStyle.ENAMEL_PIN, CrystalStyle.MINIMAL_SILK)
                        val left = size.width * .012f
                        var y = left
                        for (style in large + (CrystalStyle.entries - large.toSet())) {
                            val big = style in large
                            val side = size.width / if (big) 11.6f else 16.4f
                            val pitch = size.width * .976f / if (big) 8 else 16
                            GemShape.entries.forEachIndexed { i, shape ->
                                val art = CrystalArt(p, side, style, List(6) { shape })
                                with(art) { drawGem(left + (if (big) i % 8 else i) * pitch + (pitch - side) / 2, y + if (big) i / 8 * side else 0f, (i + style.ordinal) % 6) }
                            }
                            y += side * if (big) 2.06f else 1.06f
                        }
                        val hard = listOf(GemShape.CRESCENT, GemShape.PAW, GemShape.CLOVER, GemShape.BLOSSOM, GemShape.HEART, GemShape.SHELL)
                        val specials = listOf(CrystalSpecial.BEAM_H, CrystalSpecial.BEAM_V, CrystalSpecial.NOVA, CrystalSpecial.PRISM)
                        val side = minOf(size.width / 12.3f, (size.height - y) / 4.05f)
                        for ((row, special) in specials.withIndex()) for ((col, shape) in (hard + hard).withIndex()) {
                            val art = CrystalArt(p, side, CrystalStyle.entries[(col + row) % 6], List(6) { shape })
                            with(art) { drawGem(left + col * side, y + row * side, col % 6, special) }
                        }
                    }
                }
            }
        }
    }
}

/** What the holo foil of one gem looks like from a distance, against the cell it lies on. */
private class Foil(val median: Float, val pale: Float, val lost: Float, val rim: Float, val mean: Color)

/** Use in an API 35 NATIVE Robolectric test on the main thread. */
internal fun captureNativePng(name: String, content: @Composable () -> Unit): File {
    val target = File(System.getProperty("screenshots"), "$name.png")
    target.parentFile!!.mkdirs()
    Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
        val view = ComposeView(activity.get())
        activity.get().setContentView(view)
        view.setContent(content)
        shadowOf(Looper.getMainLooper()).idle()
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        view.measure(exact(1080), exact(2400))
        view.layout(0, 0, 1080, 2400)
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
    return target
}
