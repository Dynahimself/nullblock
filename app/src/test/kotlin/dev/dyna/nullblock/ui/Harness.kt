package dev.dyna.nullblock.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.MainActivity
import dev.dyna.nullblock.NullBlockApp
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.data.ThumbLift
import dev.dyna.nullblock.data.TrayLayout
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.telemetry.BoardMetrics
import dev.dyna.nullblock.telemetry.MoveAnalyzer
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.ui.game.PlayfieldGeometry
import dev.dyna.nullblock.ui.game.dp
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.After
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

internal class RecordingFeedback : GameFeedback {
    val sounds = mutableListOf<Sfx>()
    val haptics = mutableListOf<Haptic>()
    override fun play(sfx: Sfx) {
        sounds += sfx
    }
    override fun play(haptic: Haptic) {
        haptics += haptic
    }
}

/** Robolectric gives each test its own process graph, plus any fixture graphs. */
abstract class GraphTest {
    private val fixtures = mutableListOf<AppGraph>()

    protected fun testGraph(name: String, feedback: GameFeedback = RecordingFeedback(),
        clock: () -> Long = SystemClock::elapsedRealtime) =
        AppGraph(RuntimeEnvironment.getApplication(), "$name.db", feedback, clock).also { fixtures += it }

    @After fun closeGraphs() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as NullBlockApp
        for (graph in fixtures) graph.close()
        app.graph.close()
    }
}

/** Advances the paused main looper while giving IO threads real time to answer. */
internal fun pumpUntil(what: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + 20_000_000_000L
    while (true) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        if (condition()) return
        check(System.nanoTime() < deadline) { "Timed out waiting for $what" }
        Thread.sleep(2)
    }
}

/**
 * A frame source owned by one test. Compose's own dispatcher is a static that stays bound to the
 * first test's looper. [requested] counts every frame anything asks for, so idling is measurable.
 */
internal class CountingFrameClock : MonotonicFrameClock {
    private val handler = Handler(Looper.getMainLooper())
    var requested = 0
        private set

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R = suspendCancellableCoroutine { waiting ->
        requested++
        val frame = Runnable {
            if (waiting.isActive) waiting.resumeWith(runCatching { onFrame(SystemClock.uptimeMillis() * 1_000_000) })
        }
        handler.postDelayed(frame, 16)
        waiting.invokeOnCancellation { handler.removeCallbacks(frame) }
    }
}

/** A 1080 by 2400 phone with a 28 dp status bar and a 16 dp gesture bar unless told otherwise, driven like a user would. */
internal class Phone(private val activity: MainActivity, statusDp: Int = 28, navDp: Int = 16, width: Int = 1080, height: Int = 2400,
    content: @Composable () -> Unit) {
    val view = ComposeView(activity)
    val frames = CountingFrameClock()
    private val density = activity.resources.displayMetrics.density
    /** In pixels. A longer screen shows a page that scrolls on a real one in a single picture. */
    var height = height
        set(value) {
            field = value
            idle(100)
        }
    var width = width
        private set
    /** Presses, drags and releases come from a mouse and not from a finger. */
    var mouse = false

    /** What dragging the edge of a window does. */
    fun resize(width: Int, height: Int) {
        this.width = width
        this.height = height
    }

    /** Pixels to a dp as the interface is drawn, which is more than the screen's own on a large one. */
    val scale get() = density * Stage.of(width / density, height / density).zoom
    val wide get() = Stage.of(width / density, height / density).wide
    private val scope = CoroutineScope(Dispatchers.Main + frames + Job())
    private val recomposer = Recomposer(scope.coroutineContext)

    /** Rises only when a recomposition actually changed something. */
    val recompositions get() = recomposer.changeCount

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        view.setParentCompositionContext(recomposer)
        // Every platform dispatch passes through here, so the tree always sees the same bars.
        val bars = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusDp * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navDp * density).toInt())).build()
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, _ -> bars }
        activity.setContentView(view)
        view.setContent(content)
        idle(50)
        // Robolectric runs no traversal, so a request alone would never be delivered.
        ViewCompat.dispatchApplyWindowInsets(view, bars)
        idle(400)
    }

    /** Robolectric's window never schedules traversals, so every wait ends with one. */
    fun idle(ms: Long) {
        val end = SystemClock.uptimeMillis() + ms
        do {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(minOf(8L, maxOf(0L, end - SystemClock.uptimeMillis()))))
        } while (SystemClock.uptimeMillis() < end)
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        measure()
    }

    fun close() {
        view.disposeComposition()
        recomposer.cancel()
        scope.cancel()
    }

    private fun measure() {
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        view.measure(exact(width), exact(height))
        view.layout(0, 0, width, height)
        // Nodes below the root are otherwise measured only by the next draw.
        root().measureAndLayoutForTest()
    }

    private fun root(): RootForTest {
        fun find(v: View): RootForTest? = v as? RootForTest
            ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(view)!!
    }

    private fun nodes(): List<SemanticsNode> = root().semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)

    private fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    fun texts() = nodes().flatMap { it.says() }
    fun shows(text: String) = texts().any { it.contains(text) }

    fun await(text: String) {
        try {
            pumpUntil("\"$text\" on screen") {
                measure()
                shows(text)
            }
        } catch (ex: IllegalStateException) {
            png("../failed")
            throw IllegalStateException("${ex.message}. Visible: ${texts()}", ex)
        }
        idle(700)
    }

    fun bounds(text: String, exact: Boolean = false): Rect =
        nodes().first { n -> n.says().any { if (exact) it == text else it.contains(text) } }.boundsInRoot

    /** Every label that got less room than its words need. Compose's own overflow flags compare with the room offered, not with the room given. */
    fun cut(): List<String> = root().semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).mapNotNull { n ->
        val layouts = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.firstOrNull { t ->
            t.multiParagraph.didExceedMaxLines || t.multiParagraph.height > t.size.height + 1 ||
                (0 until t.lineCount).any { t.getLineRight(it) - t.getLineLeft(it) > t.size.width + 1 }
        }?.layoutInput?.text?.text
    }

    fun selected(text: String) = nodes().any { n -> n.says().any { it == text } && n.config.getOrNull(SemanticsProperties.Selected) == true }

    fun enabled(text: String) = nodes().any { n ->
        n.says().any { it == text } && SemanticsActions.OnClick in n.config && SemanticsProperties.Disabled !in n.config
    }

    fun click(text: String) {
        val node = nodes().last { n -> n.says().any { it == text } && SemanticsActions.OnClick in n.config }
        checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
        idle(32)
    }

    /** Replaces what is in the text field called [name], as a paste would. */
    fun type(name: String, text: String) {
        val node = nodes().first { n -> n.says().any { it == name } && SemanticsActions.SetText in n.config }
        checkNotNull(node.config[SemanticsActions.SetText].action).invoke(AnnotatedString(text))
        idle(32)
    }

    /** The option beside the row label [heading], for choices that share their words with another row. */
    fun clickBeside(heading: String, text: String) {
        val row = bounds(heading, exact = true).center.y
        val node = nodes().first { n -> n.says().any { it == text } && SemanticsActions.OnClick in n.config && row in n.boundsInRoot.top..n.boundsInRoot.bottom }
        checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
        idle(32)
    }

    private var downAt = 0L

    fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val event = if (!mouse) MotionEvent.obtain(downAt, now, action, x, y, 0) else MotionEvent.obtain(downAt, now, action, 1,
            arrayOf(MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_MOUSE }),
            arrayOf(MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            }), 0, if (action == MotionEvent.ACTION_UP) 0 else MotionEvent.BUTTON_PRIMARY, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        // Compose answers false to cancels and to moves that go nowhere, so only presses are checked.
        val handled = view.dispatchTouchEvent(event)
        check(handled || action != MotionEvent.ACTION_DOWN) { "Nothing took the press at $x, $y" }
        event.recycle()
        idle(16)
    }

    fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float, steps: Int = 12) {
        touch(MotionEvent.ACTION_DOWN, fromX, fromY)
        for (i in 1..steps) {
            touch(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * i / steps, fromY + (toY - fromY) * i / steps)
        }
    }

    fun render(): Bitmap {
        idle(16)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    fun png(name: String): File {
        val target = File(System.getProperty("screenshots"), "$name.png")
        target.parentFile!!.mkdirs()
        target.outputStream().use { check(render().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return target
    }
}

/** Playfield geometry as laid out on the test phone, in root pixels. */
internal class Field(val g: PlayfieldGeometry, private val left: Float, private val top: Float, private val lift: Float) {
    fun slotX(slot: Int) = left + g.slotCenterX(slot)
    fun slotY(slot: Int) = top + g.slotCenterY(slot)
    /** All three slots of a tray under the board share it. */
    val slotY get() = slotY(0)
    val trayBottom get() = top + g.trayTop + g.trayHeight
    /** Finger position that puts the piece exactly on [anchor], for a piece picked up at [grabY] or lower than its slot's centre. */
    fun fingerX(def: PieceDef, anchor: Int) = left + g.boardLeft + (anchor % 8 + def.width / 2f) * g.cell
    fun fingerY(def: PieceDef, anchor: Int, grabY: Float = slotY, slot: Int = 0): Float {
        // The lift depends on the finger, so the finger is searched for. A higher finger is always a higher piece.
        val wanted = g.boardTop + (anchor / 8 + def.height) * g.cell
        var low = wanted - def.height * g.cell
        var high = wanted + lift.coerceAtLeast(0f)
        repeat(40) {
            val mid = (low + high) / 2
            if (g.bottomOf(def, fingerX(def, anchor) - left, mid, lift, g.slotCenterX(slot), grabY - top) < wanted) low = mid else high = mid
        }
        return top + (low + high) / 2
    }
}

internal fun Phone.field(layout: TrayLayout = TrayLayout.STANDARD, lift: ThumbLift = ThumbLift.MEDIUM): Field {
    val b = bounds("Board, ")
    return Field(PlayfieldGeometry(b.width, b.height, scale, layout, wide), b.left, b.top,
        if (mouse) PlayfieldGeometry.CURSOR else lift.dp * scale)
}

internal fun onPhone(content: @Composable () -> Unit, statusDp: Int = 28, navDp: Int = 16, width: Int = 1080, height: Int = 2400,
    block: Phone.() -> Unit) {
    Robolectric.buildActivity(MainActivity::class.java).setup().use {
        val phone = Phone(it.get(), statusDp, navDp, width, height, content)
        try {
            phone.block()
        } finally {
            phone.close()
        }
    }
}

/** Greedy one-ply player. [care] below 1 makes it sometimes take a worse move, like a person. */
internal class Bot(seed: Int, private val care: Double) {
    private val random = Random(seed)
    private val metrics = BoardMetrics()

    fun choose(game: GameEngine): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        val careless = random.nextDouble() < (1 - care) * .4
        var top = Double.NEGATIVE_INFINITY
        for (slot in 0..2) {
            val def = game.piece(slot)?.def ?: continue
            var legal = game.board.findAllValidPlacements(def)
            while (legal != 0uL) {
                val at = legal.countTrailingZeroBits()
                legal = legal and (legal - 1uL)
                val filled = game.board.mask.bits or def.maskAt(at)
                val lines = BoardBitmask(filled).detectCompletedLines()
                val after = BoardBitmask(filled and lines.cells.inv())
                MoveAnalyzer.analyze(after, after, PieceCatalog.dealt[0], 0, metrics)
                val value = lines.count * 14.0 - metrics.isolatedHoles * 5 - metrics.surfaceRoughness * .7 +
                    metrics.validCatalogPlacements * .012 + def.cellCount + random.nextDouble() * if (careless) 90.0 else 20 * (1 - care)
                if (value > top || value == top && random.nextBoolean()) {
                    top = value
                    best = slot to at
                }
            }
        }
        return best
    }

    fun timing(game: GameEngine, at: Long): MoveTiming {
        val pressure = 1 + game.board.mask.bits.countOneBits() / 40.0
        val pause = if (random.nextInt(14) == 0) 5200 else 0
        return MoveTiming((260 + pressure * 900 * exp(random.nextDouble(-1.1, .9))).toLong() + pause * random.nextInt(1, 3),
            random.nextLong(240, 900), if (random.nextInt(3) == 0) random.nextInt(1, 4) else 0, at)
    }

    /** Plays and records until the run ends or [limit] moves. Spends Surge when stuck. */
    fun play(graph: AppGraph, game: GameEngine, limit: Int = Int.MAX_VALUE) {
        var at = game.info.startedAtMs
        graph.telemetry.checkpoint(game, at)
        while (game.death == null && game.moves < limit) {
            val move = choose(game)
            if (move == null) {
                val acted = game.board.mask.bits != 0uL && game.charge >= Ability.PURGE.cost &&
                    game.purge(dev.dyna.nullblock.flux.Axis.ROW, (0..7).maxBy {
                        (BoardBitmask.row(it) and game.board.mask.bits).countOneBits() }) || game.reroll()
                if (!acted) game.forfeit()
                graph.telemetry.checkpoint(game, at)
                continue
            }
            val timing = timing(game, at)
            at += timing.thinkMs + timing.dragMs
            game.advanceActiveTime(timing.thinkMs + timing.dragMs)
            if (game.death != null) {
                // Blitz ran out while thinking.
                graph.telemetry.checkpoint(game, at)
                return
            }
            check(game.place(move.first, move.second / 8, move.second % 8))
            graph.telemetry.recordMove(game, timing.copy(timestampMs = at))
        }
    }
}

/** Spreads small test numbers over all 64 bits, so seed codes look the way they do for players. */
internal fun seedOf(n: Long) = n * -7046029254386353131L

/** Forty finished runs over the last five weeks, clustered in the evening. */
internal fun fillHistory(graph: AppGraph) {
    val random = Random(5)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    // Keep the visible times and hour bins fixed across screenshot runs.
    val cutoff = today.atTime(21, 30).atZone(zone).toInstant().toEpochMilli()
    repeat(40) { n ->
        val day = today.minusDays(((39 - n) * .9).toLong())
        val hour = listOf(8, 12, 13, 17, 19, 20, 21, 21, 22, 23, 0)[random.nextInt(11)]
        val at = minOf(day.atTime(hour, random.nextInt(60)).atZone(zone).toInstant().toEpochMilli(),
            cutoff - (40 - n) * 1_500_000L)
        val info = when (n % 5) {
            0, 2 -> RunInfo(GameMode.PURE, seedOf(1000L + n), startedAtMs = at)
            1, 4 -> RunInfo(GameMode.FLUX, seedOf(2000L + n), startedAtMs = at)
            else -> RunInfo.daily(day).copy(startedAtMs = at)
        }
        val game = GameEngine(info)
        Bot(n, .35 + n * .009).play(graph, game, limit = 190)
        if (game.death == null) {
            game.forfeit()
            graph.telemetry.checkpoint(game, at + 900_000)
        }
    }
    runBlocking { graph.telemetry.flush() }
}

/** Replaces the saved session's board state in place, keeping the run row and its recorded moves. */
internal fun rewriteSession(graph: AppGraph, game: GameEngine, change: (GameSnapshot) -> GameSnapshot) = runBlocking {
    graph.telemetry.read {
        execSQL("UPDATE saved_sessions SET snapshot_json=? WHERE mode=?",
            arrayOf(SnapshotCodec.encode(change(game.snapshot())), game.info.mode.name))
    }
}
