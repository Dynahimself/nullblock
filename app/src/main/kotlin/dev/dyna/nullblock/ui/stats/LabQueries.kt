package dev.dyna.nullblock.ui.stats

import dev.dyna.nullblock.data.CrystalTelemetryRepository
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.data.WordTelemetryRepository
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.CoroutineScope

private fun bucketWidth(high: Long) = niceStep(high.toDouble(), 14).toInt().coerceAtLeast(10)

/**
 * One filter and one committed history version. The lab owns the scope, so
 * changing subviews shares even an in-flight query. Changing filters, leaving
 * the lab or replacing history cancels the scope and drops its results.
 */
internal class LabQueries(repo: TelemetryRepository, val filter: StatsFilter, scope: CoroutineScope) {
    private val stats = Cached(scope) { repo.overview(filter) }
    private val scores = Cached(scope) {
        val summary = stats()
        val width = bucketWidth(summary.highScore)
        Overview(summary, Scores(repo.trend(filter), repo.histogram(filter, width), width))
    }
    private val placements = Cached(scope) { repo.heatmap(filter) to repo.depthCurve(filter) }
    private val timing = Cached(scope) { stats() to repo.hours(filter) }
    private val mastery = Cached(scope) { repo.mastery(filter) }
    private val history = Pager(scope) { limit, offset -> repo.runs(filter, limit, offset) }

    suspend fun overview() = scores()
    suspend fun board() = placements()
    suspend fun cadence() = timing()
    suspend fun pieces() = mastery()
    suspend fun runs(limit: Int) = history.first(limit)
}

/** The crystal twin of [LabQueries], under the same rules. */
internal class CrystalLabQueries(repo: CrystalTelemetryRepository, val filter: CrystalStatsFilter, scope: CoroutineScope) {
    private val stats = Cached(scope) { repo.overview(filter) }
    private val scores = Cached(scope) {
        val summary = stats()
        val width = bucketWidth(summary.highScore)
        CrystalScores(summary, Scores(repo.trend(filter), repo.histogram(filter, width), width))
    }
    private val cells = Cached(scope) { stats() to repo.heatmap(filter) }
    private val timing = Cached(scope) { stats() to repo.hours(filter) }
    private val mastery = Cached(scope) { repo.mastery(filter) }
    private val history = Pager(scope) { limit, offset -> repo.runs(filter, limit, offset) }

    suspend fun overview() = scores()
    suspend fun board() = cells()
    suspend fun cadence() = timing()
    suspend fun gems() = mastery()
    suspend fun runs(limit: Int) = history.first(limit)
}

/** The word twin of [LabQueries], under the same rules. */
internal class WordLabQueries(repo: WordTelemetryRepository, val filter: WordStatsFilter, scope: CoroutineScope) {
    private val stats = Cached(scope) { repo.overview(filter) }
    private val scores = Cached(scope) {
        val summary = stats()
        val width = bucketWidth(summary.highScore)
        WordScores(summary, Scores(repo.trend(filter), repo.histogram(filter, width), width))
    }
    private val directions = Cached(scope) { repo.directions(filter) }
    private val timing = Cached(scope) { stats() to repo.hours(filter) }
    private val known = Cached(scope) { repo.lengthsAndCategories(filter) }
    private val history = Pager(scope) { limit, offset -> repo.runs(filter, limit, offset) }

    suspend fun overview() = scores()
    suspend fun compass() = directions()
    suspend fun cadence() = timing()
    suspend fun mastery() = known()
    suspend fun runs(limit: Int) = history.first(limit)
}
