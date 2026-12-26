package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/** 1, 2, 2.5 or 5 times a power of ten: the largest step that yields at least [ticks] intervals or so. */
internal fun niceStep(max: Double, ticks: Int): Double {
    if (max <= 0) return 1.0
    val raw = max / ticks
    val power = 10.0.pow(floor(log10(raw)))
    val lead = raw / power
    return power * when {
        lead <= 1 -> 1.0
        lead <= 2 -> 2.0
        lead <= 2.5 -> 2.5
        lead <= 5 -> 5.0
        else -> 10.0
    }
}

/** Plot rectangle with a zero-based linear y axis. Text is ink-coloured, never series-coloured. */
internal class Plot(val area: Rect, val top: Double) {
    fun y(value: Double) = area.bottom - (value / top * area.height).toFloat()
}

internal class ChartInk(val palette: Palette, val measurer: TextMeasurer) {
    val axis: TextStyle = Type.tiny.copy(color = palette.subtext)
    val strong: TextStyle = Type.label.copy(color = palette.text)
}

@Composable
internal fun rememberChartInk(): ChartInk {
    val palette = LocalPalette.current
    val measurer = rememberTextMeasurer(48)
    return remember(palette, measurer) { ChartInk(palette, measurer) }
}

internal enum class Align { START, CENTER, END }

/** [y] is the vertical centre. The label is pushed back inside the canvas when it would clip. */
internal fun DrawScope.label(ink: ChartInk, text: String, x: Float, y: Float, align: Align = Align.CENTER,
    style: TextStyle = ink.axis) {
    val laid = ink.measurer.measure(text, style, maxLines = 1, softWrap = false)
    val left = when (align) {
        Align.START -> x
        Align.CENTER -> x - laid.size.width / 2f
        Align.END -> x - laid.size.width
    }.coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f))
    // Callouts mask the gridline they sit on. Axis text never overlaps one.
    if (style == ink.strong) drawRect(ink.palette.card, Offset(left - 3.dp.toPx(), y - laid.size.height / 2f),
        Size(laid.size.width + 6.dp.toPx(), laid.size.height.toFloat()))
    drawText(laid, topLeft = Offset(left, y - laid.size.height / 2f))
}

/** Hairline grid at round numbers. [unit] is appended to every tick. */
internal fun DrawScope.plot(ink: ChartInk, max: Double, ticks: Int = 3, gutter: Dp = 34.dp, bottom: Dp = 18.dp,
    head: Dp = 7.dp, unit: String = "", whole: Boolean = false): Plot {
    val step = niceStep(max, ticks).let { if (whole) it.coerceAtLeast(1.0) else it }
    val top = (ceil(max / step) * step).coerceAtLeast(step)
    val area = Rect(gutter.toPx(), head.toPx(), size.width - 2.dp.toPx(), size.height - bottom.toPx())
    val plot = Plot(area, top)
    // Quarter steps need their second digit: 0.25 must not read as 0.3.
    val digits = if (step >= 1) 0 else (1..2).firstOrNull { abs(step * 10.0.pow(it) - round(step * 10.0.pow(it))) < 1e-6 } ?: 3
    var value = 0.0
    while (value <= top + step / 100) {
        val y = plot.y(value)
        drawLine(ink.palette.hairline, Offset(area.left, y), Offset(area.right, y), 1.dp.toPx())
        label(ink, (if (digits == 0 || value == 0.0) compact(value) else decimal(value, digits)) + unit, area.left - 6.dp.toPx(), y, Align.END)
        value += step
    }
    return plot
}

/** Rounded at the data end, square on the baseline. */
internal fun DrawScope.column(x: Float, width: Float, top: Float, bottom: Float, color: Color) {
    if (bottom - top < .5f) return
    val r = CornerRadius(minOf(4.dp.toPx(), width / 2, bottom - top))
    drawPath(Path().apply {
        addRoundRect(RoundRect(Rect(x, top, x + width, bottom), topLeft = r, topRight = r))
    }, color)
}

/** Monotone cubic through evenly spaced points: smooth, and never overshoots the data. */
internal fun curve(n: Int, x: (Int) -> Float, y: (Int) -> Float): Path = Path().apply {
    if (n == 0) return@apply
    moveTo(x(0), y(0))
    fun slope(i: Int): Float {
        if (i == 0 || i == n - 1) return 0f
        val before = (y(i) - y(i - 1)) / (x(i) - x(i - 1))
        val after = (y(i + 1) - y(i)) / (x(i + 1) - x(i))
        return if (before * after <= 0) 0f else 2 * before * after / (before + after)
    }
    for (i in 1 until n) {
        val third = (x(i) - x(i - 1)) / 3
        cubicTo(x(i - 1) + third, y(i - 1) + slope(i - 1) * third, x(i) - third, y(i) - slope(i) * third, x(i), y(i))
    }
}

@Composable
internal fun Legend(vararg entries: Pair<String, @Composable () -> Unit>) {
    val p = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)) {
        for ((name, key) in entries) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                key()
                Text(name, style = Type.label, color = p.subtext)
            }
        }
    }
}

@Composable
internal fun DotKey(color: Color, side: Dp = 8.dp) = Box(Modifier.size(side).background(color, RoundedCornerShape(50)))

@Composable
internal fun LineKey(color: Color) = Box(Modifier.size(width = 14.dp, height = 3.dp).background(color, RoundedCornerShape(50)))

/** Every run as a dot, the ten-run average as a line, and one marked personal best. Tap to read a run. */
@Composable
internal fun ScoreTrend(points: List<ScoreTrendPoint>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val best = remember(points) { points.indices.maxByOrNull { points[it].score } ?: -1 }
    fun xOf(i: Int, left: Float, right: Float) = if (points.size < 2) (left + right) / 2 else left + (right - left) * i / (points.size - 1)
    Canvas(modifier.fillMaxWidth().semantics {
        contentDescription = "Score by run. Best ${points.getOrNull(best)?.score}, latest average ${points.lastOrNull()?.rollingAvg?.roundToInt()}"
    }.pointerInput(points) {
        detectTapGestures { at ->
            val left = 34.dp.toPx() + 6.dp.toPx()
            val right = size.width - 8.dp.toPx()
            val i = ((at.x - left) / (right - left) * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
            onPick(i)
        }
    }) {
        val plot = plot(ink, points.maxOf { it.score }.toDouble(), head = 17.dp)
        val left = plot.area.left + 6.dp.toPx()
        val right = plot.area.right - 6.dp.toPx()
        val crowded = points.size > 60
        val radius = (if (crowded) 2.5.dp else 3.5.dp).toPx()
        if (picked in points.indices) {
            val x = xOf(picked, left, right)
            drawLine(p.subtext, Offset(x, plot.area.top), Offset(x, plot.area.bottom), 1.dp.toPx())
        }
        for (i in points.indices) {
            val at = Offset(xOf(i, left, right), plot.y(points[i].score.toDouble()))
            if (i == picked) drawCircle(p.text, radius + 2.dp.toPx(), at)
            drawCircle(p.data, radius, at, alpha = if (i == picked) 1f else .55f)
        }
        if (points.size > 1) {
            val line = curve(points.size, { xOf(it, left, right) }, { plot.y(points[it].rollingAvg) })
            drawPath(line, p.accent, style = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (best >= 0) {
            val at = Offset(xOf(best, left, right), plot.y(points[best].score.toDouble()))
            drawCircle(p.card, radius + 3.dp.toPx(), at)
            drawCircle(p.warning, radius + 1.dp.toPx(), at)
            label(ink, "Best ${grouped(points[best].score)}", at.x, at.y - 13.dp.toPx(), style = ink.strong)
        }
        label(ink, "Oldest", left, size.height - 6.dp.toPx(), Align.START)
        label(ink, "Latest run", right, size.height - 6.dp.toPx(), Align.END)
    }
}

/** Sparse buckets fill in as gaps, so distance along the axis stays honest. */
@Composable
internal fun ScoreHistogram(buckets: List<HistogramBucket>, width: Int, median: Double, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val count = (buckets.last().upperExclusive / width).toInt()
    val counts = remember(buckets) { LongArray(count).also { for (b in buckets) it[(b.lower / width).toInt()] = b.count } }
    val mode = counts.indices.maxBy { counts[it] }
    Canvas(modifier.fillMaxWidth().semantics {
        contentDescription = "Score distribution. Median ${median.roundToInt()}"
    }) {
        val plot = plot(ink, counts.max().toDouble(), ticks = 2, head = 19.dp, whole = true)
        val band = plot.area.width / count
        val bar = minOf(24.dp.toPx(), band - 2.dp.toPx())
        for (i in counts.indices) {
            val top = plot.y(counts[i].toDouble())
            column(plot.area.left + band * i + (band - bar) / 2, bar, top, plot.area.bottom, p.data)
        }
        val stride = ceil(count / 5.0).toInt().coerceAtLeast(1)
        for (i in 0..count step stride) {
            label(ink, compact(i.toDouble() * width), plot.area.left + band * i, size.height - 6.dp.toPx())
        }
        val x = plot.area.left + (median / width * band).toFloat()
        drawLine(p.subtext, Offset(x, plot.area.top - 5.dp.toPx()), Offset(x, plot.area.bottom), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        label(ink, "Median ${grouped(median)}", x, 6.dp.toPx(), style = ink.strong)
        // The tallest bar names its count unless the median label already owns that spot.
        val peak = plot.area.left + band * (mode + .5f)
        if (kotlin.math.abs(peak - x) > 58.dp.toPx()) {
            label(ink, "${counts[mode]} runs", peak, plot.y(counts[mode].toDouble()) - 8.dp.toPx(), style = ink.strong)
        }
    }
}

/** One hue from empty cell to full strength. Labels switch ink by the fill's luminance. */
@Composable
internal fun Heatmap(cells: IntArray, selected: Int, onSelect: (Int) -> Unit, side: Dp, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val low = cells.min()
    val high = cells.max()
    Canvas(modifier.size(side).semantics { contentDescription = "Placement heatmap, busiest cell $high blocks" }
        .pointerInput(Unit) {
            detectTapGestures { at ->
                val cell = size.width / 8f
                onSelect((at.y / cell).toInt().coerceIn(0, 7) * 8 + (at.x / cell).toInt().coerceIn(0, 7))
            }
        }) {
        val cell = size.width / 8
        val gap = 1.dp.toPx()
        for (i in 0..63) {
            val fill = heat(p, cells[i], low, high)
            val at = Offset(i % 8 * cell + gap, i / 8 * cell + gap)
            drawRoundRect(fill, at, Size(cell - 2 * gap, cell - 2 * gap), CornerRadius(5.dp.toPx()))
            label(ink, compactCount(cells[i]), (i % 8 + .5f) * cell, (i / 8 + .5f) * cell,
                style = Type.tiny.copy(color = if (fill.luminance() > .15f) p.ink else p.text))
        }
        if (selected in 0..63) {
            drawRoundRect(p.text, Offset(selected % 8 * cell, selected / 8 * cell), Size(cell, cell),
                CornerRadius(6.dp.toPx()), Stroke(2.dp.toPx()))
        }
    }
}

private fun compactCount(n: Int) = if (n >= 1000) decimal(n / 1000.0, if (n >= 10_000) 0 else 1) + "k" else "$n"

/** Scaled between the quietest and busiest cell, because no cell is ever near zero for long. */
internal fun heat(p: Palette, value: Int, low: Int, high: Int): Color {
    if (value == 0) return p.surface
    val t = if (high == low) .5f else (value - low).toFloat() / (high - low)
    return lerp(lerp(p.surface, p.data, .12f), p.data, t)
}

@Composable
internal fun HeatLegend(low: Int, high: Int) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (i in 0..5) Box(Modifier.weight(1f).height(8.dp).background(heat(p, 1 + i, 1, 6), RoundedCornerShape(2.dp)))
        }
        Row {
            Text(grouped(low.toLong()), style = Type.tiny, color = p.subtext, modifier = Modifier.weight(1f))
            Text(grouped(high.toLong()), style = Type.tiny, color = p.subtext)
        }
    }
}

/** Eight columns sharing a caller-supplied ceiling, so rows and columns compare directly. */
@Composable
internal fun ClearBars(counts: IntArray, prefix: String, ceiling: Int, color: Color, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val top = counts.indices.maxBy { counts[it] }
    Canvas(modifier.fillMaxWidth().semantics {
        contentDescription = counts.withIndex().joinToString(prefix = "Clears: ") { "$prefix${it.index + 1} ${it.value}" }
    }) {
        val base = size.height - 16.dp.toPx()
        val head = 15.dp.toPx()
        val band = size.width / 8
        val bar = minOf(14.dp.toPx(), band - 3.dp.toPx())
        drawLine(ink.palette.hairline, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        for (i in 0..7) {
            val y = base - (base - head) * counts[i] / ceiling.coerceAtLeast(1)
            column(band * i + (band - bar) / 2, bar, y, base, color)
            label(ink, "$prefix${i + 1}", band * (i + .5f), size.height - 6.dp.toPx())
            if (i == top && counts[i] > 0) label(ink, "${counts[i]}", band * (i + .5f), y - 8.dp.toPx(), style = ink.strong)
        }
    }
}

/** A labelled line over evenly spaced bins, with its end value called out. */
@Composable
internal fun BinLine(values: List<Double>, bins: List<String>, unit: String, digits: Int, color: Color, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val peak = values.indices.maxBy { values[it] }
    Canvas(modifier.fillMaxWidth().semantics {
        contentDescription = "Peaks at ${decimal(values[peak], digits)}$unit in moves ${bins[peak]}"
    }) {
        val plot = plot(ink, values.max(), ticks = 2, unit = unit, head = 16.dp, gutter = 30.dp)
        val left = plot.area.left + 8.dp.toPx()
        val right = plot.area.right - 8.dp.toPx()
        fun x(i: Int) = if (values.size == 1) (left + right) / 2 else left + (right - left) * i / (values.size - 1)
        val line = curve(values.size, ::x) { plot.y(values[it]) }
        if (values.size > 1) {
            drawPath(Path().apply {
                addPath(line)
                lineTo(x(values.lastIndex), plot.area.bottom)
                lineTo(x(0), plot.area.bottom)
                close()
            }, color, alpha = .1f)
            drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Dots only while they have room to be separate. The peak always gets one.
        val dots = values.size == 1 || x(1) - x(0) >= 11.dp.toPx()
        for (i in values.indices) {
            if (!dots && i != peak) continue
            drawCircle(p.card, 5.dp.toPx(), Offset(x(i), plot.y(values[i])))
            drawCircle(color, 3.25.dp.toPx(), Offset(x(i), plot.y(values[i])))
        }
        label(ink, decimal(values[peak], digits) + unit, x(peak), plot.y(values[peak]) - 11.dp.toPx(), style = ink.strong)
        val stride = ceil(bins.size * 46.dp.toPx() / plot.area.width).toInt().coerceAtLeast(1)
        for (i in bins.indices step stride) label(ink, bins[i], x(i), size.height - 6.dp.toPx())
    }
}

/** Average score by starting hour, over a strip whose strength is how much was played then. */
@Composable
internal fun HourMatrix(hours: List<HourOfDayStats>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val busiest = hours.maxOf { it.moves }.coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().semantics { contentDescription = "Average score and move volume for each hour of the day" }
        .pointerInput(hours) {
            detectTapGestures { at ->
                val left = 34.dp.toPx()
                onPick(((at.x - left) / (size.width - 2.dp.toPx() - left) * 24).toInt().coerceIn(0, 23))
            }
        }) {
        val plot = plot(ink, hours.maxOf { it.avgScore }, bottom = 40.dp, head = 8.dp)
        val band = plot.area.width / 24
        val gap = 1.dp.toPx()
        for (h in hours) {
            val x = plot.area.left + band * h.hour
            val on = h.hour == picked
            if (on) drawRect(p.text, Offset(x, plot.area.top), Size(band, plot.area.height), alpha = .08f)
            column(x + gap, band - 2 * gap, plot.y(h.avgScore), plot.area.bottom, if (on) p.accent else p.data)
            val y = plot.area.bottom + 6.dp.toPx()
            val fill = if (h.moves == 0L) p.surface else lerp(lerp(p.surface, p.data, .18f), p.data, h.moves.toFloat() / busiest)
            drawRoundRect(fill, Offset(x + gap, y), Size(band - 2 * gap, 11.dp.toPx()), CornerRadius(2.5.dp.toPx()))
            if (on) drawRoundRect(p.text, Offset(x, y - gap), Size(band, 11.dp.toPx() + 2 * gap), CornerRadius(3.dp.toPx()),
                Stroke(1.5.dp.toPx()))
        }
        label(ink, "Moves", plot.area.left - 6.dp.toPx(), plot.area.bottom + 11.5.dp.toPx(), Align.END)
        for (h in 0..23 step 6) label(ink, "%02dh".format(h), plot.area.left + band * (h + .5f), size.height - 6.dp.toPx())
        label(ink, "23h", plot.area.left + band * 23.5f, size.height - 6.dp.toPx())
    }
}

/** One value per move. Dense runs become an area, short ones keep their dots. [marks] sit on the baseline. */
@Composable
internal fun MoveSeries(values: List<Double>, unit: String, color: Color, bars: Boolean, picked: Int, onPick: (Int) -> Unit,
    modifier: Modifier = Modifier, ceiling: Double? = null, axis: Boolean = true, marks: List<Int> = emptyList()) {
    val ink = rememberChartInk()
    val p = ink.palette
    Canvas(modifier.fillMaxWidth().pointerInput(values) {
        detectTapGestures { at ->
            val left = 34.dp.toPx()
            onPick(((at.x - left) / (size.width - 2.dp.toPx() - left) * values.size).toInt().coerceIn(0, values.lastIndex))
        }
    }) {
        val plot = plot(ink, ceiling ?: values.max(), ticks = 2, unit = unit, bottom = if (axis) 18.dp else 6.dp)
        val band = plot.area.width / values.size
        fun x(i: Int) = plot.area.left + band * (i + .5f)
        if (picked in values.indices) drawRect(p.text, Offset(x(picked) - band.coerceAtLeast(2.dp.toPx()) / 2, plot.area.top),
            Size(band.coerceAtLeast(2.dp.toPx()), plot.area.height), alpha = .2f)
        if (bars) {
            val gap = if (band > 4.dp.toPx()) 1.dp.toPx() else 0f
            val width = minOf(12.dp.toPx(), band - gap).coerceAtLeast(1f)
            for (i in values.indices) column(x(i) - width / 2, width, plot.y(values[i]), plot.area.bottom, color)
        } else {
            val line = curve(values.size, ::x) { plot.y(values[it]) }
            if (values.size > 1) {
                drawPath(Path().apply {
                    addPath(line)
                    lineTo(x(values.lastIndex), plot.area.bottom)
                    lineTo(x(0), plot.area.bottom)
                    close()
                }, color, alpha = .1f)
                drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (values.size == 1) drawCircle(color, 4.dp.toPx(), Offset(x(0), plot.y(values[0])))
        }
        for (i in marks) drawCircle(p.accent, 2.dp.toPx(), Offset(x(i), plot.area.top + 2.dp.toPx()))
        if (axis) {
            label(ink, "Move 1", plot.area.left, size.height - 6.dp.toPx(), Align.START)
            label(ink, "${values.size}", plot.area.right, size.height - 6.dp.toPx(), Align.END)
        }
    }
}
