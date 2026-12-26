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

    suspend fun json(out: Writer, f: StatsFilter = StatsFilter()) = repository.read(f) { selection ->
        val writer = JsonWriter(out)
        writer.beginArray()
        rawQuery("SELECT r.* FROM runs r WHERE ${selection.where} ORDER BY started_at_ms,run_id", selection.args).use { runs ->
            while (runs.moveToNext()) {
                writer.beginObject()
                writer.fields(runs)
                writer.name("moves").beginArray()
                val id = runs.getString(runs.getColumnIndexOrThrow("run_id"))
                rawQuery("SELECT * FROM moves WHERE run_id=? ORDER BY move_index", arrayOf(id)).use { moves ->
                    while (moves.moveToNext()) {
                        writer.beginObject()
                        writer.fields(moves)
                        writer.endObject()
                    }
                }
                writer.endArray().endObject()
            }
        }
        writer.endArray()
        writer.flush()
    }

    private fun JsonWriter.fields(row: Cursor) {
        for (i in 0 until row.columnCount) {
            name(row.getColumnName(i))
            when (row.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> nullValue()
                Cursor.FIELD_TYPE_INTEGER -> value(row.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> value(row.getDouble(i))
                else -> value(row.getString(i))
            }
        }
    }

    suspend fun csv(out: Writer, f: StatsFilter = StatsFilter()) = repository.read(f) { selection ->
        val runWidth = rawQuery("SELECT * FROM runs LIMIT 0", null).use { it.columnCount }
        rawQuery("""SELECT r.*,m.* FROM runs r LEFT JOIN moves m ON m.run_id=r.run_id
            WHERE ${selection.where} ORDER BY r.started_at_ms,r.run_id,m.move_index""", selection.args).use { rows ->
            fun line(header: Boolean) {
                for (i in 0 until rows.columnCount) {
                    if (i > 0) out.write(",")
                    val value = if (header) {
                        (if (i < runWidth) "runs." else "moves.") + rows.getColumnName(i)
                    } else rows.getString(i) ?: ""
                    out.write("\"")
                    out.write(value.replace("\"", "\"\""))
                    out.write("\"")
                }
                out.write("\r\n")
            }
            line(true)
            while (rows.moveToNext()) line(false)
        }
        out.flush()
    }
}
