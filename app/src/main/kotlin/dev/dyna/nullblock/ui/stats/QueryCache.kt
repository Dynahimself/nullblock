package dev.dyna.nullblock.ui.stats

import android.util.Log
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * [stale] tells the caller to dim the last answer while the next one loads.
 */
internal class Query<T>(val value: T?, val stale: Boolean, val failed: Boolean)

/** Runs [load] off the main thread and keeps the last answer on screen until the next arrives. */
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

/** One shared answer. Only called from the UI dispatcher. A failed read is retried on revisit. */
internal class Cached<T>(private val scope: CoroutineScope, private val load: suspend () -> T) {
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

/**
 * A run list that grows. It fetches only the missing rows, and keeps a single prefix rather than
 * a copy of every page loaded so far.
 */
internal class Pager<T>(private val scope: CoroutineScope, private val fetch: suspend (limit: Int, offset: Int) -> List<T>) {
    private var history = emptyList<T>()
    private var complete = false
    private var requested = 0
    private var page: Cached<List<T>>? = null

    suspend fun first(limit: Int): List<T> {
        if (!complete && history.size < limit) {
            if (limit > requested) {
                requested = limit
                page = Cached(scope) { history + fetch(limit - history.size, history.size) }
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
