package dev.dyna.nullblock.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import kotlin.math.min
import kotlin.math.roundToInt

enum class CalloutTone { PLAIN, GOLD, ZEN, PRISM }

/** Headline over the board. [row] keeps it near the action. It lives from [atMs] for [lifeMs]. */
@Immutable
data class Callout(val title: String, val detail: String, val row: Float, val big: Boolean,
    val tone: CalloutTone = CalloutTone.PLAIN, val atMs: Float = 0f, val lifeMs: Float = 550f)

/**
 * The result, called out over the board while the effect plays. Never takes input. [clock] is
 * read during placement only, so the animation recomposes nothing.
 */
@Composable
internal fun BoardCallout(callout: Callout?, clock: () -> Float, centerX: Float, top: Float, board: Float, cell: Float) {
    if (callout == null) return
    val p = LocalPalette.current
    // The rim is what the letters are read against, whatever tiles lie under it.
    val tint = p.legible(when (callout.tone) {
        CalloutTone.PLAIN -> p.text
        CalloutTone.GOLD -> p.warning
        CalloutTone.ZEN -> p.zen
        CalloutTone.PRISM -> p.prism
    }, p.crust)
    Column(
        Modifier.layout { measurable, room ->
            // One line at its natural width, scaled down only when it would overrun the board.
            val placeable = measurable.measure(Constraints())
            val fit = min(1f, (board - cell * .3f) / placeable.width)
            // A box wider than its parent would be moved to centre it, and the text along with it.
            layout(room.constrainWidth(placeable.width), room.constrainHeight(placeable.height)) {
                val y = top + (callout.row * cell - placeable.height / 2f)
                    .coerceIn(cell * .3f, (board - placeable.height - cell * .3f).coerceAtLeast(cell * .3f))
                placeable.placeWithLayer((centerX - placeable.width / 2f).roundToInt(), y.roundToInt()) {
                    val now = clock() - callout.atMs
                    val grow = (now / 70f).coerceIn(0f, 1f)
                    val out = ((now - callout.lifeMs + 150f) / 150f).coerceIn(0f, 1f)
                    alpha = grow * (1 - out)
                    // Zen eases in. Everything else lands with a small overshoot.
                    val s = if (callout.tone == CalloutTone.ZEN) .94f + .06f * grow
                        else if (grow < 1f) .7f + .38f * grow else 1.08f - .08f * ((now - 70f) / 90f).coerceIn(0f, 1f)
                    scaleX = s * fit
                    scaleY = s * fit
                    translationY = -out * 14.dp.toPx()
                }
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        OutlinedText(callout.title, if (callout.big) Type.score else Type.hero, tint)
        if (callout.detail.isNotEmpty()) {
            OutlinedText(callout.detail, Type.title, if (callout.tone == CalloutTone.ZEN) p.text else p.legible(p.accent, p.crust))
        }
    }
}

/** Lettering with a solid rim in the crust's tone. It stays readable over any mix of tiles. */
@Composable
private fun OutlinedText(text: String, style: TextStyle, color: Color) {
    val density = LocalDensity.current
    val rimmed = remember(style, density) {
        style.copy(drawStyle = with(density) { Stroke(7.dp.toPx(), join = StrokeJoin.Round) })
    }
    Box(contentAlignment = Alignment.Center) {
        Text(text, style = rimmed, color = LocalPalette.current.crust, maxLines = 1, softWrap = false,
            modifier = Modifier.clearAndSetSemantics { })
        Text(text, style = style, color = color, maxLines = 1, softWrap = false)
    }
}
