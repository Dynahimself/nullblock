package dev.dyna.nullblock.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.ui.theme.LocalJuiceLevel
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
 * read during placement only, so the animation recomposes nothing. How hard it lands is up to the player.
 */
@Composable
internal fun BoardCallout(callout: Callout?, clock: () -> Float, centerX: Float, top: Float, board: Float, cell: Float) {
    if (callout == null) return
    val p = LocalPalette.current
    val juice = LocalJuiceLevel.current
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
                    val ease = callout.tone == CalloutTone.ZEN || juice == JuiceLevel.CALM
                    // Where the word lands by its size, it is solid almost at once.
                    val grow = (now / if (ease) 70f else 30f).coerceIn(0f, 1f)
                    // In ARCADE it does not fade where it is: it flies up to the score it belongs to.
                    val fly = juice == JuiceLevel.ARCADE && !ease
                    val leave = if (fly) 210f else 150f
                    val out = ((now - callout.lifeMs + leave) / leave).coerceIn(0f, 1f)
                    alpha = grow * (1 - out)
                    // Zen eases in, whatever the rest of the board does. No swing carries a word off the board.
                    val s = (if (ease) JuiceLevel.CALM else juice).arrival(now)
                    val size = min(s * fit, board / placeable.width) * if (fly) 1 - .6f * out else 1f
                    scaleX = size
                    scaleY = size
                    rotationZ = if (ease) 0f else juice.askew(now)
                    translationY = if (fly) -out * out * (y + placeable.height) else -out * 14.dp.toPx()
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
    Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, style = rimmed, color = LocalPalette.current.crust, maxLines = 1, softWrap = false,
            modifier = Modifier.clearAndSetSemantics { })
        Text(text, style = style, color = color, maxLines = 1, softWrap = false)
    }
}
