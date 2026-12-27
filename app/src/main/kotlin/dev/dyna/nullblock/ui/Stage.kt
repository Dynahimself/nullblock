package dev.dyna.nullblock.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * What the window is shaped like. An upright one stacks everything, as on a phone. In a [wide] one the board
 * takes the full height and the rest stands beside it. [zoom] enlarges the whole interface alike, so a
 * monitor three times the size of a phone shows the same game three times as large and not a small one lost in it.
 */
@Immutable
data class Stage(val wide: Boolean = false, val zoom: Float = 1f) {
    companion object {
        /** The window each layout is drawn for, in dp. No phone held upright is as large as that. */
        private const val TALL_W = 540f
        private const val TALL_H = 960f
        private const val WIDE_W = 1040f
        private const val WIDE_H = 640f
        /** Below this much width for its height, a stacked board is the larger one. */
        private const val WIDE_FROM = 1.15f

        fun of(width: Float, height: Float): Stage = if (width >= height * WIDE_FROM)
            Stage(true, min(width / WIDE_W, height / WIDE_H).coerceIn(.6f, 4f))
        else Stage(false, min(width / TALL_W, height / TALL_H).coerceIn(1f, 4f))
    }
}

val LocalStage = staticCompositionLocalOf { Stage() }

/** Measures the window and sets the stage in it. A phone's own density passes through untouched. */
@Composable
internal fun StageBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val stage = remember(constraints.maxWidth, constraints.maxHeight, density) {
            Stage.of(constraints.maxWidth / density.density, constraints.maxHeight / density.density)
        }
        val zoomed = remember(density, stage) {
            if (stage.zoom == 1f) density else Density(density.density * stage.zoom, density.fontScale)
        }
        CompositionLocalProvider(LocalStage provides stage, LocalDensity provides zoomed) {
            Box(Modifier.fillMaxSize(), content = content)
        }
    }
}

/**
 * The page over the tab bar, or beside it in a wide window. Both keep their place in the tree either way, so
 * resizing the window loses neither a scroll position nor a game. No page grows past [pageMax], which centres it.
 */
@Composable
internal fun Shell(bar: @Composable () -> Unit, pageMax: Dp, page: @Composable () -> Unit) {
    val wide = LocalStage.current.wide
    val around = if (wide) Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)) else Modifier.statusBarsPadding()
    Layout({
        Box { page() }
        Box { bar() }
    }, Modifier.fillMaxSize().then(around)) { parts, room ->
        val width = room.maxWidth
        val height = room.maxHeight
        val tabs = parts[1].measure(if (wide) Constraints(maxWidth = width, minHeight = height, maxHeight = height)
            else Constraints(minWidth = width, maxWidth = width, maxHeight = height))
        val left = if (wide) tabs.width else 0
        val free = width - left
        val across = if (wide && pageMax != Dp.Unspecified) min(free, pageMax.roundToPx()) else free
        val body = parts[0].measure(Constraints.fixed(across, if (wide) height else height - tabs.height))
        layout(width, height) {
            body.place(left + (free - across) / 2, 0)
            tabs.place(0, if (wide) 0 else height - tabs.height)
        }
    }
}

/**
 * The three parts of every game. Upright, the board takes the height that [head] and [foot] leave. In a wide window
 * it takes the full height, and those two share the column to its left. [beside] is what the board needs next to
 * its own square. One layout does both, so a board in play is never rebuilt by the window around it.
 */
@Composable
internal fun GameFrame(modifier: Modifier, head: @Composable ColumnScope.() -> Unit, foot: @Composable ColumnScope.() -> Unit,
    beside: Dp = 0.dp, board: @Composable () -> Unit) {
    val wide = LocalStage.current.wide
    val edges = if (wide) Modifier.padding(horizontal = 16.dp, vertical = 12.dp) else Modifier.padding(horizontal = 14.dp).padding(top = 4.dp)
    Layout({
        Column(content = head)
        board()
        Column(content = foot)
    }, modifier.fillMaxSize().then(edges)) { parts, room ->
        val width = room.maxWidth
        val height = room.maxHeight
        if (!wide) {
            val top = parts[0].measure(Constraints(width, width, 0, height))
            val bottom = parts[2].measure(Constraints(width, width, 0, height - top.height))
            val middle = parts[1].measure(Constraints.fixed(width, height - top.height - bottom.height))
            return@Layout layout(width, height) {
                top.place(0, 0)
                middle.place(0, top.height)
                bottom.place(0, height - bottom.height)
            }
        }
        val gutter = 18.dp.roundToPx()
        val wanted = height + beside.roundToPx()
        // The column takes what the board cannot use, between the least it can be read at and the most it needs.
        val side = (width - gutter - wanted).coerceIn(SIDE_MIN.roundToPx(), SIDE_MAX.roundToPx()).coerceAtMost(width / 2)
        val across = min(width - gutter - side, wanted)
        val bottom = parts[2].measure(Constraints(side, side, 0, height))
        val top = parts[0].measure(Constraints(side, side, 0, height - bottom.height))
        val middle = parts[1].measure(Constraints.fixed(across, height))
        val left = (width - side - gutter - across) / 2
        layout(width, height) {
            top.place(left, 0)
            middle.place(left + side + gutter, 0)
            bottom.place(left, height - bottom.height)
        }
    }
}

/** What the smallest phone gives the same controls. */
private val SIDE_MIN = 328.dp
private val SIDE_MAX = 372.dp
