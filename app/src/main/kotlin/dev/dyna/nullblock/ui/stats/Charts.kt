package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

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
private class Plot(val area: Rect, val top: Double) {
    class Tick(val y: Float, val label: TextLayoutResult)
    val grid = mutableListOf<Tick>()
    fun y(value: Double) = area.bottom - (value / top * area.height).toFloat()
}

private class ChartInk(val palette: Palette, val measurer: TextMeasurer) {
    val axis: TextStyle = Type.tiny.copy(color = palette.subtext)
    val strong: TextStyle = Type.label.copy(color = palette.text)
    fun text(value: String, style: TextStyle = axis) = measurer.measure(value, style, maxLines = 1, softWrap = false)
}

// Cache paths and shaped labels until the data, theme or layout changes.
// Reading the selection in onDrawBehind leaves the cache intact on taps.
@Composable
private fun Chart(modifier: Modifier, build: CacheDrawScope.() -> DrawResult) =
    Spacer(modifier.drawWithCache(build))

@Composable
private fun rememberChartInk(): ChartInk {
    val palette = LocalPalette.current
    // Cached draw results already retain the layouts for this chart.
    val measurer = rememberTextMeasurer(cacheSize = 0)
    return remember(palette, measurer) { ChartInk(palette, measurer) }
}

private enum class Align { START, CENTER, END }

/** [y] is the vertical centre. The label is pushed back inside the canvas when it would clip. */
private fun DrawScope.label(ink: ChartInk, laid: TextLayoutResult, x: Float, y: Float, align: Align = Align.CENTER, mask: Boolean = true) {
    val left = when (align) {
        Align.START -> x
        Align.CENTER -> x - laid.size.width / 2f
        Align.END -> x - laid.size.width
    }.coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f))
    // Callouts mask the gridline they sit on. Axis text never overlaps one.
    if (mask && laid.layoutInput.style == ink.strong) drawRect(ink.palette.card, Offset(left - 3.dp.toPx(), y - laid.size.height / 2f),
        Size(laid.size.width + 6.dp.toPx(), laid.size.height.toFloat()))
    drawText(laid, topLeft = Offset(left, y - laid.size.height / 2f))
}

/** Hairline grid at round numbers. [unit] is appended to every tick. */
private fun CacheDrawScope.plot(ink: ChartInk, max: Double, ticks: Int = 3, gutter: Dp = 34.dp, bottom: Dp = 18.dp,
    head: Dp = 7.dp, unit: String = "", whole: Boolean = false): Plot {
    val step = niceStep(max, ticks).let { if (whole) ceil(it) else it }
    val top = (ceil(max / step) * step).coerceAtLeast(step)
    val area = Rect(gutter.toPx(), head.toPx(), size.width - 2.dp.toPx(), size.height - bottom.toPx())
    val plot = Plot(area, top)
    // Quarter steps need their second digit: 0.25 must not read as 0.3.
    val digits = if (step >= 1) 0 else (1..2).firstOrNull { abs(step * 10.0.pow(it) - round(step * 10.0.pow(it))) < 1e-6 } ?: 3
    var value = 0.0
    while (value <= top + step / 100) {
        val text = (if (digits == 0 || value == 0.0) compact(value) else decimal(value, digits)) + unit
        plot.grid += Plot.Tick(plot.y(value), ink.text(text))
        value += step
    }
    return plot
}

private fun DrawScope.grid(ink: ChartInk, plot: Plot) {
    for (i in plot.grid.indices) {
        val tick = plot.grid[i]
        drawLine(ink.palette.hairline, Offset(plot.area.left, tick.y), Offset(plot.area.right, tick.y), 1.dp.toPx())
        label(ink, tick.label, plot.area.left - 6.dp.toPx(), tick.y, Align.END)
    }
}

/** Rounded at the data end, square on the baseline. */
private fun CacheDrawScope.column(x: Float, width: Float, top: Float, bottom: Float): Path? {
    if (bottom - top < .5f) return null
    val r = CornerRadius(minOf(4.dp.toPx(), width / 2, bottom - top))
    return Path().apply { addRoundRect(RoundRect(Rect(x, top, x + width, bottom), topLeft = r, topRight = r)) }
}

private fun Path.area(left: Float, right: Float, bottom: Float) = Path().apply {
    addPath(this@area)
    lineTo(right, bottom)
    lineTo(left, bottom)
    close()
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
    val selected by rememberUpdatedState(picked)
    val best = remember(points) { points.indices.maxByOrNull { points[it].score } ?: -1 }
    fun xOf(i: Int, left: Float, right: Float) = if (points.size < 2) (left + right) / 2 else left + (right - left) * i / (points.size - 1)
    Chart(modifier.fillMaxWidth().semantics {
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
        val line = if (points.size > 1) curve(points.size, { xOf(it, left, right) }, { plot.y(points[it].rollingAvg) }) else null
        val stroke = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val high = if (best >= 0) ink.text("Best ${grouped(points[best].score)}", ink.strong) else null
        val oldest = ink.text("Oldest")
        val latest = ink.text("Latest run")
        onDrawBehind {
            grid(ink, plot)
            val current = selected
            if (current in points.indices) {
                val x = xOf(current, left, right)
                drawLine(p.subtext, Offset(x, plot.area.top), Offset(x, plot.area.bottom), 1.dp.toPx())
            }
            for (i in points.indices) {
                val at = Offset(xOf(i, left, right), plot.y(points[i].score.toDouble()))
                if (i == current) drawCircle(p.text, radius + 2.dp.toPx(), at)
                drawCircle(p.data, radius, at, alpha = if (i == current) 1f else .55f)
            }
            if (line != null) drawPath(line, p.accent, style = stroke)
            if (high != null) {
                val at = Offset(xOf(best, left, right), plot.y(points[best].score.toDouble()))
                drawCircle(p.card, radius + 3.dp.toPx(), at)
                drawCircle(p.warning, radius + 1.dp.toPx(), at)
                label(ink, high, at.x, at.y - 13.dp.toPx())
            }
            label(ink, oldest, left, size.height - 6.dp.toPx(), Align.START)
            label(ink, latest, right, size.height - 6.dp.toPx(), Align.END)
        }
    }
}

/** Sparse buckets fill in as gaps, so distance along the axis stays honest. */
@Composable
internal fun ScoreHistogram(buckets: List<HistogramBucket>, width: Int, median: Double, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val count = (buckets.last().upperExclusive / width).toInt()
    val counts = remember(buckets, width) { LongArray(count).also { for (b in buckets) it[(b.lower / width).toInt()] = b.count } }
    val mode = counts.indices.maxBy { counts[it] }
    Chart(modifier.fillMaxWidth().semantics {
        contentDescription = "Score distribution. Median ${median.roundToInt()}"
    }) {
        val plot = plot(ink, counts.max().toDouble(), ticks = 2, head = 19.dp, whole = true)
        val band = plot.area.width / count
        val bar = minOf(24.dp.toPx(), band - 2.dp.toPx())
        val paths = Array(count) { i ->
            column(plot.area.left + band * i + (band - bar) / 2, bar, plot.y(counts[i].toDouble()), plot.area.bottom)
        }
        val stride = ceil(count / 5.0).toInt().coerceAtLeast(1)
        val labels = Array(count / stride + 1) { ink.text(compact(it.toDouble() * stride * width)) }
        val x = plot.area.left + (median / width * band).toFloat()
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        val middle = ink.text("Median ${grouped(median)}", ink.strong)
        val peak = plot.area.left + band * (mode + .5f)
        val tallest = if (abs(peak - x) > 58.dp.toPx()) ink.text("${counts[mode]} runs", ink.strong) else null
        onDrawBehind {
            grid(ink, plot)
            for (path in paths) if (path != null) drawPath(path, p.data)
            for (i in labels.indices) {
                label(ink, labels[i], plot.area.left + band * (i * stride), size.height - 6.dp.toPx())
            }
            drawLine(p.subtext, Offset(x, plot.area.top - 5.dp.toPx()), Offset(x, plot.area.bottom), 1.5.dp.toPx(),
                pathEffect = dash)
            label(ink, middle, x, 6.dp.toPx())
            if (tallest != null) label(ink, tallest, peak, plot.y(counts[mode].toDouble()) - 8.dp.toPx())
        }
    }
}

/** One hue from empty cell to full strength. Labels take whichever ink reads better on their fill. */
@Composable
internal fun Heatmap(cells: IntArray, selected: Int, onSelect: (Int) -> Unit, side: Dp, description: String,
    modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val active by rememberUpdatedState(selected)
    val low = cells.min()
    val high = cells.max()
    Chart(modifier.size(side).semantics { contentDescription = description }
        .pointerInput(Unit) {
            detectTapGestures { at ->
                val cell = size.width / 8f
                onSelect((at.y / cell).toInt().coerceIn(0, 7) * 8 + (at.x / cell).toInt().coerceIn(0, 7))
            }
        }) {
        val cell = size.width / 8
        val gap = 1.dp.toPx()
        val fills = Array(64) { heat(p, cells[it], low, high) }
        val labels = Array(64) { ink.text(compactCount(cells[it]), Type.tiny.copy(color = p.on(fills[it]))) }
        val outline = Stroke(2.dp.toPx())
        onDrawBehind {
            for (i in 0..63) {
                val at = Offset(i % 8 * cell + gap, i / 8 * cell + gap)
                drawRoundRect(fills[i], at, Size(cell - 2 * gap, cell - 2 * gap), CornerRadius(5.dp.toPx()))
                label(ink, labels[i], (i % 8 + .5f) * cell, (i / 8 + .5f) * cell)
            }
            if (active in 0..63) {
                drawRoundRect(p.text, Offset(active % 8 * cell, active / 8 * cell), Size(cell, cell),
                    CornerRadius(6.dp.toPx()), outline)
            }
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
    Chart(modifier.fillMaxWidth().semantics {
        contentDescription = counts.withIndex().joinToString(prefix = "Clears: ") { "$prefix${it.index + 1} ${it.value}" }
    }) {
        val base = size.height - 16.dp.toPx()
        val head = 15.dp.toPx()
        val band = size.width / 8
        val bar = minOf(14.dp.toPx(), band - 3.dp.toPx())
        val paths = Array(8) { i ->
            val y = base - (base - head) * counts[i] / ceiling.coerceAtLeast(1)
            column(band * i + (band - bar) / 2, bar, y, base)
        }
        val labels = Array(8) { ink.text("$prefix${it + 1}") }
        val high = if (counts[top] > 0) ink.text("${counts[top]}", ink.strong) else null
        val peak = base - (base - head) * counts[top] / ceiling.coerceAtLeast(1)
        onDrawBehind {
            drawLine(ink.palette.hairline, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
            for (i in 0..7) {
                paths[i]?.let { drawPath(it, color) }
                label(ink, labels[i], band * (i + .5f), size.height - 6.dp.toPx())
                if (i == top && high != null) label(ink, high, band * (i + .5f), peak - 8.dp.toPx())
            }
        }
    }
}

/** A labelled line over evenly spaced bins, with its end value called out. */
@Composable
internal fun BinLine(values: List<Double>, bins: List<String>, unit: String, digits: Int, color: Color, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val peak = values.indices.maxBy { values[it] }
    Chart(modifier.fillMaxWidth().semantics {
        contentDescription = "Peaks at ${decimal(values[peak], digits)}$unit in moves ${bins[peak]}"
    }) {
        val plot = plot(ink, values.max(), ticks = 2, unit = unit, head = 16.dp, gutter = 30.dp)
        val left = plot.area.left + 8.dp.toPx()
        val right = plot.area.right - 8.dp.toPx()
        fun x(i: Int) = if (values.size == 1) (left + right) / 2 else left + (right - left) * i / (values.size - 1)
        val line = curve(values.size, ::x) { plot.y(values[it]) }
        val area = if (values.size > 1) line.area(x(0), x(values.lastIndex), plot.area.bottom) else null
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val dots = values.size == 1 || x(1) - x(0) >= 11.dp.toPx()
        val high = ink.text(decimal(values[peak], digits) + unit, ink.strong)
        val stride = ceil(bins.size * 46.dp.toPx() / plot.area.width).toInt().coerceAtLeast(1)
        val labels = Array(bins.lastIndex / stride + 1) { ink.text(bins[it * stride]) }
        onDrawBehind {
            grid(ink, plot)
            if (area != null) {
                drawPath(area, color, alpha = .1f)
                drawPath(line, color, style = stroke)
            }
            for (i in values.indices) {
                if (!dots && i != peak) continue
                drawCircle(p.card, 5.dp.toPx(), Offset(x(i), plot.y(values[i])))
                drawCircle(color, 3.25.dp.toPx(), Offset(x(i), plot.y(values[i])))
            }
            label(ink, high, x(peak), plot.y(values[peak]) - 11.dp.toPx())
            for (i in labels.indices) label(ink, labels[i], x(i * stride), size.height - 6.dp.toPx())
        }
    }
}

/** Average score by starting hour, over a strip whose strength is how much was played then. */
@Composable
internal fun HourMatrix(hours: List<HourOfDayStats>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier,
    volume: String = "Moves") {
    val ink = rememberChartInk()
    val p = ink.palette
    val selected by rememberUpdatedState(picked)
    val busiest = hours.maxOf { it.moves }.coerceAtLeast(1)
    Chart(modifier.fillMaxWidth().semantics { contentDescription = "Average score and move volume for each hour of the day" }
        .pointerInput(hours) {
            detectTapGestures { at ->
                val left = 34.dp.toPx()
                onPick(((at.x - left) / (size.width - 2.dp.toPx() - left) * 24).toInt().coerceIn(0, 23))
            }
        }) {
        val plot = plot(ink, hours.maxOf { it.avgScore }, bottom = 40.dp, head = 8.dp)
        val band = plot.area.width / 24
        val gap = 1.dp.toPx()
        val bars = Array(24) { i ->
            column(plot.area.left + band * i + gap, band - 2 * gap, plot.y(hours[i].avgScore), plot.area.bottom)
        }
        val fills = Array(24) { i ->
            val moves = hours[i].moves
            if (moves == 0L) p.surface else lerp(lerp(p.surface, p.data, .18f), p.data, moves.toFloat() / busiest)
        }
        val outline = Stroke(1.5.dp.toPx())
        val moves = ink.text(volume)
        val labels = Array(4) { ink.text("%02dh".format(it * 6)) }
        val last = ink.text("23h")
        onDrawBehind {
            grid(ink, plot)
            for (i in hours.indices) {
                val x = plot.area.left + band * i
                val on = i == selected
                if (on) drawRect(p.text, Offset(x, plot.area.top), Size(band, plot.area.height), alpha = .08f)
                bars[i]?.let { drawPath(it, if (on) p.accent else p.data) }
                val y = plot.area.bottom + 6.dp.toPx()
                drawRoundRect(fills[i], Offset(x + gap, y), Size(band - 2 * gap, 11.dp.toPx()), CornerRadius(2.5.dp.toPx()))
                if (on) drawRoundRect(p.text, Offset(x, y - gap), Size(band, 11.dp.toPx() + 2 * gap),
                    CornerRadius(3.dp.toPx()), outline)
            }
            label(ink, moves, plot.area.left - 6.dp.toPx(), plot.area.bottom + 11.5.dp.toPx(), Align.END)
            for (i in labels.indices) label(ink, labels[i], plot.area.left + band * (i * 6 + .5f), size.height - 6.dp.toPx())
            label(ink, last, plot.area.left + band * 23.5f, size.height - 6.dp.toPx())
        }
    }
}

/** One value per move. Dense runs become an area, short ones keep their dots. [marks] sit on the baseline. */
@Composable
internal fun MoveSeries(values: List<Double>, unit: String, color: Color, bars: Boolean, picked: Int, onPick: (Int) -> Unit,
    modifier: Modifier = Modifier, ceiling: Double? = null, axis: Boolean = true, marks: List<Int> = emptyList(),
    whole: Boolean = false) {
    val ink = rememberChartInk()
    val p = ink.palette
    val selected by rememberUpdatedState(picked)
    Chart(modifier.fillMaxWidth().pointerInput(values) {
        detectTapGestures { at ->
            val left = 34.dp.toPx()
            onPick(((at.x - left) / (size.width - 2.dp.toPx() - left) * values.size).toInt().coerceIn(0, values.lastIndex))
        }
    }) {
        val plot = plot(ink, ceiling ?: values.max(), ticks = 2, unit = unit, bottom = if (axis) 18.dp else 6.dp, whole = whole)
        val band = plot.area.width / values.size
        fun x(i: Int) = plot.area.left + band * (i + .5f)
        val gap = if (band > 4.dp.toPx()) 1.dp.toPx() else 0f
        val width = minOf(12.dp.toPx(), band - gap).coerceAtLeast(1f)
        val columns = if (!bars) null else Array(values.size) {
            column(x(it) - width / 2, width, plot.y(values[it]), plot.area.bottom)
        }
        val line = if (bars || values.size == 1) null else curve(values.size, ::x) { plot.y(values[it]) }
        val area = line?.area(x(0), x(values.lastIndex), plot.area.bottom)
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val first = if (axis) ink.text("Move 1") else null
        val last = if (axis) ink.text("${values.size}") else null
        onDrawBehind {
            grid(ink, plot)
            val highlight = band.coerceAtLeast(2.dp.toPx())
            if (selected in values.indices) drawRect(p.text, Offset(x(selected) - highlight / 2, plot.area.top),
                Size(highlight, plot.area.height), alpha = .2f)
            if (columns != null) {
                for (path in columns) if (path != null) drawPath(path, color)
            } else if (line != null && area != null) {
                drawPath(area, color, alpha = .1f)
                drawPath(line, color, style = stroke)
            } else drawCircle(color, 4.dp.toPx(), Offset(x(0), plot.y(values[0])))
            for (i in marks.indices) drawCircle(p.accent, 2.dp.toPx(), Offset(x(marks[i]), plot.area.top + 2.dp.toPx()))
            if (first != null && last != null) {
                label(ink, first, plot.area.left, size.height - 6.dp.toPx(), Align.START)
                label(ink, last, plot.area.right, size.height - 6.dp.toPx(), Align.END)
            }
        }
    }
}

/** A value per word length with its count under it. Tap a column to read it. */
@Composable
internal fun LengthBars(stats: List<WordLengthStat>, picked: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val selected by rememberUpdatedState(picked)
    Chart(modifier.fillMaxWidth().semantics {
        contentDescription = stats.joinToString(prefix = "Letters a second by word length: ") { "${it.length} letters ${decimal(it.avgCharsPerSec)}" }
    }.pointerInput(stats) {
        detectTapGestures { at ->
            val left = 34.dp.toPx()
            onPick(((at.x - left) / (size.width - 2.dp.toPx() - left) * stats.size).toInt().coerceIn(0, stats.lastIndex))
        }
    }) {
        val plot = plot(ink, stats.maxOf { it.avgCharsPerSec }, ticks = 2, bottom = 32.dp, head = 18.dp)
        val band = plot.area.width / stats.size
        val bar = minOf(30.dp.toPx(), band - 6.dp.toPx())
        fun x(i: Int) = plot.area.left + band * (i + .5f)
        val bars = Array(stats.size) { column(x(it) - bar / 2, bar, plot.y(stats[it].avgCharsPerSec), plot.area.bottom) }
        val lengths = Array(stats.size) { ink.text("${stats[it].length}", ink.axis.copy(color = p.text)) }
        val counts = Array(stats.size) { ink.text(compact(stats[it].found.toDouble())) }
        val values = Array(stats.size) { ink.text(if (stats[it].avgCharsPerSec > 0) decimal(stats[it].avgCharsPerSec) else "–", ink.strong) }
        onDrawBehind {
            grid(ink, plot)
            for (i in stats.indices) {
                val on = i == selected
                if (on) drawRoundRect(p.text, Offset(x(i) - band / 2 + 1.dp.toPx(), 0f), Size(band - 2.dp.toPx(), size.height),
                    CornerRadius(6.dp.toPx()), alpha = .08f)
                bars[i]?.let { drawPath(it, if (on) p.accent else p.data) }
                label(ink, values[i], x(i), plot.y(stats[i].avgCharsPerSec) - 9.dp.toPx(), mask = !on)
                label(ink, lengths[i], x(i), size.height - 21.dp.toPx())
                label(ink, counts[i], x(i), size.height - 7.dp.toPx())
            }
        }
    }
}

/**
 * Eight rays from the middle, each as long as the player reads fast that way. A dent in the star is
 * a blind spot. Rows of a table can be read one by one, but only the shape shows at a glance
 * which side of the board goes unseen. [stats] run clockwise from north.
 */
@Composable
internal fun CompassRose(stats: List<WordDirectionStat>, fastest: Int, slowest: Int, picked: Int, onPick: (Int) -> Unit,
    modifier: Modifier = Modifier) {
    val ink = rememberChartInk()
    val p = ink.palette
    val selected by rememberUpdatedState(picked)
    Chart(modifier.fillMaxWidth().semantics {
        contentDescription = stats.joinToString(prefix = "Reading speed by direction: ") { "${it.direction.name} ${decimal(it.avgCharsPerSec)}" }
    }.pointerInput(stats) {
        detectTapGestures { at ->
            val angle = atan2(at.x - size.width / 2f, size.height / 2f - at.y) / (PI.toFloat() / 4)
            onPick(((angle + 8.5f).toInt()) % 8)
        }
    }) {
        val center = Offset(size.width / 2, size.height / 2)
        val rim = size.height / 2 - 30.dp.toPx()
        val hub = 7.dp.toPx()
        val step = niceStep(stats.maxOf { it.avgCharsPerSec }, 3)
        val top = (ceil(stats.maxOf { it.avgCharsPerSec } / step) * step).coerceAtLeast(step)
        val rings = (top / step).roundToInt()
        fun reach(value: Double) = hub + (rim - hub) * (value / top).toFloat()
        // Each petal is a sector with a rounded head. Neighbours stay a sliver apart.
        val half = 19.5
        val petals = Array(8) { i ->
            val r = reach(stats[i].avgCharsPerSec)
            if (stats[i].avgCharsPerSec <= 0) return@Array null
            Path().apply {
                val mid = i * 45.0 - 90
                moveTo(center.x, center.y)
                arcTo(Rect(center, r), (mid - half).toFloat(), (2 * half).toFloat(), false)
                close()
            }
        }
        val names = Array(8) { ink.text(stats[it].direction.name, ink.strong.copy(fontWeight = FontWeight.Bold)) }
        val times = Array(8) { ink.text(if (stats[it].avgFindMs > 0) seconds(stats[it].avgFindMs) else "–") }
        val scale = Array(rings) { ink.text(decimal(step * (it + 1), if (step * 10 % 10 == 0.0) 0 else 1)) }
        val hair = Stroke(1.dp.toPx())
        val edge = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round)
        // The best and the worst name, on the card and under the marker of the picked one.
        val marker = p.accent.copy(alpha = .22f)
        val best = p.legible(p.success, marker.compositeOver(p.card))
        val worst = p.legible(p.danger, marker.compositeOver(p.card))
        onDrawBehind {
            for (i in 1..rings) drawCircle(p.hairline, reach(step * i), center, style = hair)
            for (i in 0..7) {
                val a = i * PI.toFloat() / 4
                val way = Offset(sin(a), -cos(a))
                drawLine(p.hairline, center, center + way * (rim + 4.dp.toPx()), 1.dp.toPx())
            }
            for (i in 0..7) {
                val petal = petals[i] ?: continue
                val tint = if (i == fastest) p.success else if (i == slowest) p.danger else p.data
                val on = i == selected
                drawPath(petal, tint, if (on) .85f else .42f)
                drawPath(petal, if (on) p.text else tint, style = edge)
            }
            drawCircle(p.card, hub * .8f, center)
            drawCircle(p.subtext, hub * .8f, center, style = hair)
            // The scale climbs between two rays. Near the hub they are too close together for a figure.
            for (i in (if (rings > 2) 1 else 0) until rings) {
                val r = reach(step * (i + 1))
                val a = PI.toFloat() / 8
                val at = center + Offset(sin(a), -cos(a)) * r
                drawRoundRect(p.card, Offset(at.x - scale[i].size.width / 2f - 2.dp.toPx(), at.y - scale[i].size.height / 2f),
                    Size(scale[i].size.width + 4.dp.toPx(), scale[i].size.height.toFloat()), CornerRadius(3.dp.toPx()), alpha = .85f)
                label(ink, scale[i], at.x, at.y)
            }
            for (i in 0..7) {
                val a = i * PI.toFloat() / 4
                val out = rim + 16.dp.toPx()
                val x = center.x + sin(a) * (out + 14.dp.toPx())
                val y = center.y - cos(a) * out
                if (i == selected) drawRoundRect(marker, Offset(x - 21.dp.toPx(), y - 14.dp.toPx()), Size(42.dp.toPx(), 28.dp.toPx()),
                    CornerRadius(7.dp.toPx()))
                drawText(names[i], topLeft = Offset(x - names[i].size.width / 2f, y - names[i].size.height + 1.dp.toPx()),
                    color = if (i == fastest) best else if (i == slowest) worst else p.text)
                drawText(times[i], topLeft = Offset(x - times[i].size.width / 2f, y))
            }
        }
    }
}
