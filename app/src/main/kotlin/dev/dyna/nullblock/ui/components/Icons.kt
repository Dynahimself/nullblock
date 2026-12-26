package dev.dyna.nullblock.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Drawn on a 24-unit grid with one stroke weight, so the set reads as one hand. */
enum class Glyph { PLAY, TELEMETRY, SETTINGS, SEED, RESTART, ROTATE, REROLL, PURGE, BACK, CLOSE, COPY, EXPORT, CHEVRON }

@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, side: Dp = 22.dp) {
    Spacer(modifier.size(side).drawWithCache { glyph(glyph, tint) })
}

private fun CacheDrawScope.glyph(glyph: Glyph, tint: Color): DrawResult {
    val u = size.minDimension / 24f
    val line = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun path(vararg p: Float) = Path().apply {
        moveTo(p[0] * u, p[1] * u)
        for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u)
    }
    fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, r: Float = 1.6f, filled: Boolean = true) =
        drawRoundRect(tint, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u),
            if (filled) androidx.compose.ui.graphics.drawscope.Fill else line)
    fun DrawScope.arc(start: Float, sweep: Float, inset: Float = 4f) = drawArc(tint, start, sweep, false,
        Offset(inset * u, inset * u), Size((24 - 2 * inset) * u, (24 - 2 * inset) * u), style = line)
    fun paths(vararg lines: Path) = onDrawBehind {
        for (path in lines) drawPath(path, tint, style = line)
    }
    return when (glyph) {
        Glyph.PLAY -> onDrawBehind {
            for (i in 0..8) if (i != 4) box(3f + i % 3 * 6.5f, 3f + i / 3 * 6.5f, 5f, 5f, 1.3f)
        }
        Glyph.TELEMETRY -> onDrawBehind {
            box(3.5f, 12.5f, 4f, 8f, 1.2f)
            box(10f, 7.5f, 4f, 13f, 1.2f)
            box(16.5f, 3.5f, 4f, 17f, 1.2f)
        }
        Glyph.SETTINGS -> {
            val nut = Path().apply {
                for (i in 0..5) {
                    val a = i * PI / 3 - PI / 2
                    val x = (12 + 9.2 * cos(a)).toFloat() * u
                    val y = (12 + 9.2 * sin(a)).toFloat() * u
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            onDrawBehind {
                drawPath(nut, tint, style = line)
                drawCircle(tint, 3.3f * u, Offset(12 * u, 12 * u), style = line)
            }
        }
        Glyph.SEED -> onDrawBehind {
            box(4f, 4f, 16f, 16f, 3.6f, false)
            for (i in 0..3) {
                val x = if (i % 2 == 0) 8.4f else 15.6f
                val y = if (i < 2) 8.4f else 15.6f
                drawCircle(tint, 1.45f * u, Offset(x * u, y * u))
            }
            drawCircle(tint, 1.45f * u, Offset(12 * u, 12 * u))
        }
        Glyph.RESTART -> {
            val arrow = path(17.6f, 2.6f, 17.4f, 6.4f, 13.6f, 6.2f)
            onDrawBehind {
                arc(-50f, 290f)
                drawPath(arrow, tint, style = line)
            }
        }
        Glyph.ROTATE -> {
            val arrow = path(8.6f, 16.4f, 12.2f, 19.6f, 8.8f, 22.6f)
            onDrawBehind {
                arc(-160f, 250f, 4.4f)
                drawPath(arrow, tint, style = line)
            }
        }
        Glyph.REROLL -> paths(
            path(3f, 7f, 8f, 7f, 15.5f, 17f, 20.5f, 17f),
            path(3f, 17f, 8f, 17f, 15.5f, 7f, 20.5f, 7f),
            path(18f, 4.2f, 20.8f, 7f, 18f, 9.8f),
            path(18f, 14.2f, 20.8f, 17f, 18f, 19.8f))
        Glyph.PURGE -> onDrawBehind {
            box(3f, 9f, 18f, 6f, 1.6f, false)
            drawLine(tint, Offset(12 * u, 2.5f * u), Offset(12 * u, 5.5f * u), 2 * u, StrokeCap.Round)
            drawLine(tint, Offset(12 * u, 18.5f * u), Offset(12 * u, 21.5f * u), 2 * u, StrokeCap.Round)
            drawLine(tint, Offset(7f * u, 12 * u), Offset(17f * u, 12 * u), 2 * u, StrokeCap.Round)
        }
        Glyph.BACK -> paths(path(14.5f, 5f, 7.5f, 12f, 14.5f, 19f))
        Glyph.CHEVRON -> paths(path(9.5f, 6f, 15.5f, 12f, 9.5f, 18f))
        Glyph.CLOSE -> paths(path(6f, 6f, 18f, 18f), path(18f, 6f, 6f, 18f))
        Glyph.COPY -> {
            val back = path(4.5f, 15f, 4f, 6.5f, 6.2f, 4f, 15f, 4.4f)
            onDrawBehind {
                box(8.5f, 8.5f, 11.5f, 11.5f, 2.6f, false)
                drawPath(back, tint, style = line)
            }
        }
        Glyph.EXPORT -> paths(path(12f, 14.5f, 12f, 3.5f), path(7.6f, 7.6f, 12f, 3.2f, 16.4f, 7.6f),
            path(4f, 14.5f, 4f, 20f, 20f, 20f, 20f, 14.5f))
    }
}
