package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.cache.Cache
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Outage
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.idempotency.IdempotencyKeys
import com.orbelhq.orbel.session.SessionStore
import com.orbelhq.orbel.throttle.DatabaseCounter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.sql.SQLException

/** Where an API keeps what it stores. Without a table nor an idempotent route, it needs no database. */
internal class Storage(
    config: Config,
) {
    private val opened = lazy { Database(config.database) }
    val database: Database by opened
    private val copy = lazy { database.replica() }
    val replica: Database by copy
    val cache: Cache = Cache(Path.of(config.cachePath))
    val stores: MutableList<SessionStore> = mutableListOf()

    /** By name. They share a table: one of them checks it and prunes it. */
    val counters: MutableMap<String, DatabaseCounter> = mutableMapOf()
    val keys: IdempotencyKeys = IdempotencyKeys(opened, config)

    /** Throws when the database does not answer, or has no table for the keys of the idempotent route. */
    suspend fun open(idempotent: String?) {
        if (opened.isInitialized() || idempotent != null) database.ping()
        if (idempotent != null) keys.check(idempotent)
        counters.values.firstOrNull()?.check()
    }

    /** Deletes what has expired in each place, then throws what failed: one place in trouble does not fill the others. */
    suspend fun prune(idempotent: String?) {
        val places =
            listOf(cache::prune) + stores.map { it::prune } + listOfNotNull(counters.values.firstOrNull()?.let { it::prune }) +
                listOfNotNull(keys::prune.takeIf { idempotent != null })
        val failures = places.mapNotNull { failureOf(it) }
        val first = failures.firstOrNull() ?: return
        failures.drop(1).forEach(first::addSuppressed)
        throw first
    }

    suspend fun close() {
        withContext(Dispatchers.IO) { listOf(copy, opened).filter { it.isInitialized() }.forEach { it.value.close() } }
    }

    /** The `503` of a database that could not answer. */
    fun outageOf(error: Throwable): HttpProblem? =
        when (if (opened.isInitialized()) database.outageOf(error) else null) {
            Outage.BUSY -> busy()
            Outage.LOST -> HttpProblem(503, LOST)
            null -> null
        }

    /** Whether a constraint refused a query that no table wrote. */
    fun isConflict(error: Throwable): Boolean = error is SQLException && opened.isInitialized() && database.dialect.isConflict(error)
}

/** What made the work fail, a cancellation of its own included. */
internal suspend fun failureOf(work: suspend () -> Unit): Exception? =
    try {
        work()
        null
    } catch (error: CancellationException) {
        currentCoroutineContext().ensureActive()
        error
    } catch (error: Exception) {
        error
    }

internal fun busy() = HttpProblem(503, "The API is busy. Try again in a moment.", "Retry-After" to "1")

private const val LOST = "The API lost its connection to the data. Read what is stored before you send a change again."
