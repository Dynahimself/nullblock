package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.JsonWriter
import java.io.Writer

/** Streams finished runs of any one game with their moves. Columns keep table order and names. */
internal object RunExport {
    // Walk two ordered, pinned cursors in lockstep. No per-run query or repeated
    // final snapshot in the moves CursorWindow. A forfeit may have zero moves.
    fun stream(db: SQLiteDatabase, tables: RunTables, s: Selection, output: (Cursor, Cursor) -> Unit) {
        val where = " WHERE ${s.where} ORDER BY r.started_at_ms,r.run_id"
        db.rawQuery("SELECT r.* FROM ${tables.runs} r$where", s.args).use { runs ->
            db.rawQuery("SELECT m.* FROM ${tables.runs} r JOIN ${tables.moves} m ON m.run_id=r.run_id$where,m.move_index",
                s.args).use { moves -> output(runs, moves) }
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

    fun json(out: Writer, runs: Cursor, moves: Cursor) {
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

    /** RFC 4180: every field quoted, quotes doubled, CRLF rows. */
    fun csv(out: Writer, runs: Cursor, moves: Cursor) {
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
