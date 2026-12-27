package dev.dyna.nullblock.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type

/** Accent, then a one-second blend into warning at 20 s and into danger at 10 s. */
internal fun blitzTint(p: Palette, leftMs: Long): Color {
    val warn = ((21_000 - leftMs) / 1000f).coerceIn(0f, 1f)
    val alarm = ((11_000 - leftMs) / 1000f).coerceIn(0f, 1f)
    return lerp(lerp(p.accent, p.warning, warn), p.danger, alarm)
}

/**
 * The bank as a bar and the clock beside it. Only the bar's draw lambda and the clock face read
 * the running time, so ten ticks a second touch nothing else. [bonusMs] is what the latest of
 * [moves] won back.
 */
@Composable
internal fun BlitzBar(session: LiveSession, bankMs: Long, bonusMs: Long, moves: Int, modifier: Modifier = Modifier,
    badge: String? = null) {
    val p = LocalPalette.current
    val seconds by remember(session) { derivedStateOf { (session.timeLeftMs + 999) / 1000 } }
    val pop = remember(session) { Animatable(1f) }
    var seen by remember(session) { mutableIntStateOf(moves) }
    LaunchedEffect(session, moves) {
        val fresh = moves > seen && bonusMs > 0
        seen = moves
        if (fresh) {
            pop.snapTo(0f)
            pop.animateTo(1f, tween(1200, easing = LinearEasing))
        }
    }
    Row(modifier.fillMaxWidth().height(28.dp).clearAndSetSemantics { contentDescription = "$seconds seconds left" },
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterStart) {
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val left = session.timeLeftMs
                val round = CornerRadius(size.height / 2)
                drawRoundRect(p.surface, cornerRadius = round)
                val part = left.toFloat() / bankMs
                if (part > 0) drawRoundRect(blitzTint(p, left), size = Size(maxOf(size.height, size.width * part), size.height),
                    cornerRadius = round)
                // The two thresholds stay marked, so the coming change of colour is no surprise.
                for (at in WARNINGS) {
                    val x = size.width * at / bankMs
                    drawLine(p.base, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                }
            }
            if (bonusMs > 0) Text("+${decimal(bonusMs / 1000.0)}s", style = Type.key, color = p.ink, modifier = Modifier
                .align(Alignment.CenterEnd).graphicsLayer {
                    val t = pop.value
                    alpha = if (t < .08f) t / .08f else ((1 - t) / .35f).coerceAtMost(1f)
                    translationY = -t * 7.dp.toPx()
                    val s = if (t < .12f) .8f + 2.5f * t else 1.1f - .1f * ((t - .12f) / .1f).coerceAtMost(1f)
                    scaleX = s
                    scaleY = s
                }.background(p.success, RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
        }
        if (badge != null) {
            val ground = p.wash(p.accent, .18f)
            Text(badge, style = Type.key, color = p.legible(p.accent, ground), modifier = Modifier
                .background(ground, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 4.dp))
        }
        ClockFace(session)
    }
}

private val WARNINGS = floatArrayOf(10_000f, 20_000f)

@Composable
private fun ClockFace(session: LiveSession) {
    val p = LocalPalette.current
    val left = session.timeLeftMs
    Text(countdown(left), style = Type.clock, color = if (left >= 21_000) p.text else p.legible(blitzTint(p, left), p.base),
        textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(80.dp))
}
