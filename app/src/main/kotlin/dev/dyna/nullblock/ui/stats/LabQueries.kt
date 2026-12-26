package dev.dyna.nullblock.ui.stats

import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * One filter and one committed history version. The lab owns the scope, so
 * changing subviews shares even an in-flight query. Changing filters, leaving
 * the lab or replacing history cancels the scope and drops its results.
 */
internal class LabQueries(private val repo: TelemetryRepository, val filter: StatsFilter, private val scope: CoroutineScope) {
    // Only called from the UI dispatcher. Keep successful answers, retry a failed read on revisit.
    private inner class Cached<T>(val load: suspend () -> T) {
        private var answer: Deferred<Result<T>>? = null

        suspend operator fun invoke(): T {
            val pending = answer ?: scope.async {
                try {
                    Result.success(load())
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (ex: Exception) {
                    Result.failure(ex)
                }
            }.also { answer = it }
            val result = pending.await()
            if (result.isFailure && answer === pending) answer = null
            return result.getOrThrow()
        }
    }

    private val stats = Cached { repo.overview(filter) }
    private val scores = Cached {
        val summary = stats()
        val width = niceStep(summary.highScore.toDouble(), 14).toInt().coerceAtLeast(10)
        Overview(summary, repo.trend(filter), repo.histogram(filter, width), width)
    }
    private val placements = Cached { repo.heatmap(filter) to repo.depthCurve(filter) }
    private val timing = Cached { stats() to repo.hours(filter) }
    private val mastery = Cached { repo.mastery(filter) }

    suspend fun overview() = scores()
    suspend fun board() = placements()
    suspend fun cadence() = timing()
    suspend fun pieces() = mastery()

    // Preserve the extra row for the "show more" test. Fetch only missing rows,
    // and keep a single prefix rather than copies of every page loaded so far.
    private var history = emptyList<RunSummaryItem>()
    private var complete = false
    private var requested = 0
    private var page: Cached<List<RunSummaryItem>>? = null

    suspend fun runs(limit: Int): List<RunSummaryItem> {
        if (!complete && history.size < limit) {
            if (limit > requested) {
                requested = limit
                page = Cached {
                    val more = repo.runs(filter, limit - history.size, history.size)
                    history + more
                }
            }
            val current = checkNotNull(page)
            val loaded = current()
            if (current === page) {
                history = loaded
                complete = loaded.size < requested
            }
            return if (limit < loaded.size) loaded.subList(0, limit) else loaded
        }
        return if (limit < history.size) history.subList(0, limit) else history
    }
}
