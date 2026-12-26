package dev.dyna.nullblock.ui.words

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.game.ModeChip
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.words.*

val WordMode.label: String get() = name
val WordCategory.label: String get() = name.lowercase().replaceFirstChar { it.uppercase() }

fun WordEndReason.headline(mode: WordMode): String = when (this) {
    WordEndReason.ALL_FOUND -> "Puzzle complete"
    WordEndReason.TIME_UP -> "Time's up"
    WordEndReason.FORFEIT -> if (mode == WordMode.ZEN) "Zen complete" else "Session ended"
}

/** One hue per subject, wherever it is named. MIXED is all of them and stays neutral. */
fun WordCategory.tint(p: Palette): Color = when (this) {
    WordCategory.SYSTEMS -> p.blocks[5]
    WordCategory.COSMOS -> p.blocks[7]
    WordCategory.NATURE -> p.blocks[4]
    WordCategory.PHILOSOPHY -> p.blocks[1]
    WordCategory.ARCANA -> p.blocks[3]
    WordCategory.EVERYDAY -> p.blocks[2]
    WordCategory.MIXED -> p.steel
}

@Composable
fun WordModeBadge(mode: WordMode, suffix: String = "") {
    val p = LocalPalette.current
    ModeChip(mode.label + suffix, when (mode) {
        WordMode.CLASSIC -> p.blocks[1]
        WordMode.DAILY -> p.blocks[2]
        WordMode.ZEN -> p.zen
        WordMode.BLITZ -> p.warning
        WordMode.CIPHER -> p.accent
    })
}

@Composable
fun CategoryChip(category: WordCategory) = ModeChip(category.name, category.tint(LocalPalette.current))

/** Which way a word lies, as an arrow. Text arrows sit at odd heights and vary between phones. */
@Composable
internal fun DirectionArrow(direction: WordDirection, tint: Color, side: Dp = 14.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(side)) {
        val u = size.width / 14
        rotate(direction.degrees) {
            drawLine(tint, Offset(2 * u, 7 * u), Offset(12 * u, 7 * u), 1.8f * u, StrokeCap.Round)
            drawLine(tint, Offset(12 * u, 7 * u), Offset(8.2f * u, 3.4f * u), 1.8f * u, StrokeCap.Round)
            drawLine(tint, Offset(12 * u, 7 * u), Offset(8.2f * u, 10.6f * u), 1.8f * u, StrokeCap.Round)
        }
    }
}
