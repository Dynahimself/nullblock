package dev.dyna.nullblock.data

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
        RunExport.stream(this, RunTables.BLOCK, selection) { runs, moves -> RunExport.json(out, runs, moves) }
    }

    suspend fun csv(out: Writer, f: StatsFilter = StatsFilter()) = repository.read(f) { selection ->
        RunExport.stream(this, RunTables.BLOCK, selection) { runs, moves -> RunExport.csv(out, runs, moves) }
    }
}
