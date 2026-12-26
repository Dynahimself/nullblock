package dev.dyna.nullblock.data

import android.database.Cursor
import android.util.JsonWriter
import dev.dyna.nullblock.telemetry.StatsFilter
import java.io.OutputStream
import java.io.Writer

/** Completed runs only. UTF-8, caller owns the stream. CSV has one row per
 * move, with repeated run fields and disambiguated column names.
 */
class TelemetryExporter internal constructor(private val repository: TelemetryRepository) {
    suspend fun json(out: OutputStream, f: StatsFilter = StatsFilter()) = json(out.bufferedWriter(), f)
    suspend fun csv(out: OutputStream, f: StatsFilter = StatsFilter()) = csv(out.bufferedWriter(), f)

    // Walk two ordered, pinned cursors in lockstep. No per-run query or repeated
    // death snapshot in the moves CursorWindow. A forfeit may have zero moves.
    private suspend fun stream(f: StatsFilter, output: (Cursor, Cursor) -> Unit) = repository.read(f) { selection ->
        val where = " WHERE ${selection.where} ORDER BY r.started_at_ms,r.run_id"
        rawQuery("SELECT r.* FROM runs r$where", selection.args).use { runs ->
            rawQuery("SELECT m.* FROM runs r JOIN moves m ON m.run_id=r.run_id$where,m.move_index",
                selection.args).use { moves -> output(runs, moves) }
        }
    }

    private inline fun Cursor.forEachRun(moves: Cursor, start: (Cursor) -> Unit,
        move: (Cursor) -> Unit, end: (empty: Boolean) -> Unit) {
        val runId = getColumnIndexOrThrow("run_id")
        val parent = moves.getColumnIndexOrThrow("run_id")
        var more = moves.moveToNext()
        while (moveToNext()) {
            val id = getString(runId)
            start(this)
            var empty = true
            while (more && moves.getString(parent) == id) {
                move(moves)
                empty = false
                more = moves.moveToNext()
            }
            end(empty)
        }
    }

    suspend fun json(out: Writer, f: StatsFilter = StatsFilter()) = stream(f) { runs, moves ->
        val writer = JsonWriter(out)
        val runFields = runs.columnNames
        val moveFields = moves.columnNames
        writer.beginArray()
        runs.forEachRun(moves, start = {
            writer.beginObject()
            writer.fields(it, runFields)
            writer.name("moves").beginArray()
        }, move = {
            writer.beginObject()
            writer.fields(it, moveFields)
            writer.endObject()
        }, end = { writer.endArray().endObject() })
        writer.endArray()
        writer.flush()
    }

    private fun JsonWriter.fields(row: Cursor, names: Array<String>) {
        for (i in names.indices) {
            name(names[i])
            when (row.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> nullValue()
                Cursor.FIELD_TYPE_INTEGER -> value(row.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> value(row.getDouble(i))
                else -> value(row.getString(i))
            }
        }
    }

    suspend fun csv(out: Writer, f: StatsFilter = StatsFilter()) = stream(f) { runs, moves ->
        val fields = StringBuilder()
        fun row(cursor: Cursor, header: String? = null, empty: Boolean = false): String {
            fields.setLength(0)
            for (i in 0 until cursor.columnCount) {
                if (i > 0) fields.append(',')
                val value = when {
                    header != null -> header + cursor.getColumnName(i)
                    empty -> ""
                    else -> cursor.getString(i).orEmpty()
                }
                fields.append('"')
                if ('"' in value) fields.append(value.replace("\"", "\"\"")) else fields.append(value)
                fields.append('"')
            }
            return fields.toString()
        }
        out.write(row(runs, "runs.") + "," + row(moves, "moves.") + "\r\n")
        val blank = row(moves, empty = true)
        var prefix = ""
        fun emit(suffix: String) {
            out.write(prefix)
            out.write(suffix)
            out.write("\r\n")
        }
        runs.forEachRun(moves, start = { prefix = row(it) + "," },
            move = { emit(row(it)) }, end = { if (it) emit(blank) })
        out.flush()
    }
}
