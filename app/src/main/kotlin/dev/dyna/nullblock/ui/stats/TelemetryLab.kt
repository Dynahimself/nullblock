package dev.dyna.nullblock.ui.stats

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import kotlinx.coroutines.CancellationException

enum class LabView { OVERVIEW, BOARD, CADENCE, PIECES, RUNS }
enum class ExportFormat(val mime: String, val extension: String) { JSON("application/json", "json"), CSV("text/csv", "csv") }

/** Matches the modes that can be started today. ALL still counts every recorded run. */
private val shownFilters = listOf(ModeFilter.ALL, ModeFilter.PURE, ModeFilter.PURE_DAILY, ModeFilter.FLUX)
private val ModeFilter.label get() = if (this == ModeFilter.PURE_DAILY) "DAILY" else name
private val TimeWindow.label get() = when (this) {
    TimeWindow.TODAY -> "TODAY"
    TimeWindow.DAYS_7 -> "7D"
    TimeWindow.DAYS_30 -> "30D"
    TimeWindow.ALL_TIME -> "ALL"
}

/** Survives tab switches, so returning to the lab returns to the same question. */
@Stable
class LabState(view: LabView = LabView.OVERVIEW, mode: ModeFilter = ModeFilter.ALL,
    window: TimeWindow = TimeWindow.ALL_TIME) {
    var view by mutableStateOf(view)
    var mode by mutableStateOf(mode)
    var window by mutableStateOf(window)
    var openRun by mutableStateOf<String?>(null)
}

/**
 * Runs [load] off the main thread and keeps the last answer on screen until the next arrives.
 * [stale] tells the caller to dim it meanwhile.
 */
internal class Query<T>(val value: T?, val stale: Boolean, val failed: Boolean)

@Composable
internal fun <T> rememberQuery(vararg keys: Any?, load: suspend () -> T): Query<T> {
    var state by remember { mutableStateOf(Query<T>(null, stale = true, failed = false)) }
    LaunchedEffect(*keys) {
        if (!state.stale) state = Query(state.value, stale = true, failed = false)
        state = try {
            Query(load(), stale = false, failed = false)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            Log.e("NullBlock", "Query failed", ex)
            Query(null, stale = false, failed = true)
        }
    }
    return state
}

@Composable
fun TelemetryLab(state: LabState, telemetry: TelemetryRepository, onExport: (ExportFormat, StatsFilter) -> Unit,
    onReplay: (RunSummaryItem) -> Unit, onNotice: (String) -> Unit, modifier: Modifier = Modifier) {
    val version by telemetry.dataVersion.collectAsState()
    val filter = remember(state.mode, state.window) { StatsFilter(state.mode, state.window) }
    val queries = key(telemetry, filter, version) {
        val scope = rememberCoroutineScope()
        remember { LabQueries(telemetry, filter, scope) }
    }
    val open = state.openRun
    if (open != null) {
        RunPostMortemScreen(open, telemetry, { state.openRun = null }, onReplay, onNotice, modifier)
        return
    }
    val p = LocalPalette.current
    Column(modifier.fillMaxSize().padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Telemetry", style = Type.title, color = p.text, modifier = Modifier.weight(1f).semantics { heading() })
                KeyButton("EXPORT JSON", { onExport(ExportFormat.JSON, filter) }, height = 40.dp)
                KeyButton("EXPORT CSV", { onExport(ExportFormat.CSV, filter) }, height = 40.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Segmented(shownFilters, state.mode, { state.mode = it }, Modifier.weight(1.08f), height = 36.dp,
                    style = Type.label, fitted = true) { it.label }
                Segmented(TimeWindow.entries, state.window, { state.window = it }, Modifier.weight(1f), height = 36.dp,
                    style = Type.label, fitted = true) { it.label }
            }
            Segmented(LabView.entries, state.view, { state.view = it }, Modifier.fillMaxWidth(), height = 38.dp, strong = true,
                style = Type.label, fitted = true) { it.name }
        }
        when (state.view) {
            LabView.OVERVIEW -> OverviewView(queries)
            LabView.BOARD -> BoardView(queries)
            LabView.CADENCE -> CadenceView(queries)
            LabView.PIECES -> PiecesView(queries)
            LabView.RUNS -> RunsView(queries) { state.openRun = it }
        }
    }
}

@Composable
internal fun LabScroll(stale: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).alpha(if (stale) .55f else 1f)
        .padding(horizontal = 14.dp).padding(top = 8.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp), content = content)
}

/** Nothing to plot yet, or nothing under this filter. Says which, and what to do. */
@Composable
internal fun EmptyLab(filter: StatsFilter, failed: Boolean = false) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(36.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally) {
        GlyphIcon(Glyph.PLAY, p.raised, side = 64.dp)
        Text(if (failed) "Stats could not be read" else "No finished runs here", style = Type.heading, color = p.text,
            modifier = Modifier.padding(top = 10.dp))
        Text(
            when {
                failed -> "Close and reopen the app, then try again. Your saved runs were not changed."
                filter.mode != ModeFilter.ALL || filter.window != TimeWindow.ALL_TIME ->
                    "Widen the mode or time filter, or finish a run that matches it."
                else -> "Finish a run and every move you made will be charted here."
            }, style = Type.body, color = p.subtext, textAlign = TextAlign.Center)
    }
}
