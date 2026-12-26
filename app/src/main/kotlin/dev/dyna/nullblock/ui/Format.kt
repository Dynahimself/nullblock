package dev.dyna.nullblock.ui

import dev.dyna.nullblock.engine.GameMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val dayMonth = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val full = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

fun grouped(n: Long): String = String.format(Locale.US, "%,d", n)
fun grouped(n: Double): String = String.format(Locale.US, "%,.0f", n)
fun decimal(n: Double, digits: Int = 1): String = String.format(Locale.US, "%.${digits}f", n)
fun percent(n: Double): String = if (n in .05..99.95) decimal(n) + "%" else decimal(n, 0) + "%"

fun seconds(ms: Double): String = if (ms >= 100_000) decimal(ms / 1000, 0) + "s" else decimal(ms / 1000, 2) + "s"

fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 36_000 -> "${s / 3600}h"
        s >= 3600 -> "${s / 3600}h ${s % 3600 / 60}m"
        s >= 60 -> "${s / 60}m ${(s % 60).toString().padStart(2, '0')}s"
        else -> "${s}s"
    }
}

/** Axis labels: 0, 500, 1,200, 12K. */
fun compact(n: Double): String = when {
    n >= 1_000_000 -> decimal(n / 1_000_000) + "M"
    n >= 10_000 -> decimal(n / 1000, if (n % 1000 == 0.0) 0 else 1) + "K"
    n % 1.0 != 0.0 -> decimal(n)
    else -> grouped(n)
}

fun LocalDate.short(): String = format(dayMonth)

fun whenPlayed(ms: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(at.toLocalDate(), today)) {
        0L -> "Today ${at.format(clock)}"
        1L -> "Yesterday ${at.format(clock)}"
        in 2L..330L -> "${at.format(dayMonth)}, ${at.format(clock)}"
        else -> at.format(full)
    }
}

/** Modes with finished chrome. ZEN joins with its relief effect, BLITZ with its countdown. */
val playableModes = listOf(GameMode.PURE, GameMode.PURE_DAILY, GameMode.FLUX)

val GameMode.label: String get() = if (this == GameMode.PURE_DAILY) "DAILY" else name

/** Catalog IDs are width by height, e.g. LINE_1x4 becomes "Line 1×4". */
fun pieceLabel(id: String): String {
    val parts = id.split('_').filterNot { it.startsWith("CW") }
    val corner = when (parts.last()) {
        "UP" -> " up"
        "DOWN" -> " down"
        "A", "B", "TL", "TR", "BL", "BR" -> " " + parts.last()
        else -> ""
    }
    val size = parts.firstOrNull { it.length == 3 && it[1] == 'x' }?.replace('x', '×').orEmpty()
    val name = parts.takeWhile { !(it.length == 3 && it[1] == 'x') }.joinToString(" ").lowercase()
        .replaceFirstChar { it.uppercase() }
    return "$name $size$corner"
}
