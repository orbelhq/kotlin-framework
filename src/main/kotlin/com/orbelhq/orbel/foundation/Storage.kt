package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.cache.Cache
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Outage
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.idempotency.IdempotencyKeys
import com.orbelhq.orbel.session.SessionStore
import com.orbelhq.orbel.throttle.UncountedRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** Where an API keeps what it stores. Without a table nor an idempotent route, it needs no database. */
internal class Storage(
    config: Config,
) {
    private val opened = lazy { Database(config.database) }
    val database: Database by opened
    val cache: Cache = Cache(Path.of(config.cachePath))
    val stores: MutableList<SessionStore> = mutableListOf()
    val keys: IdempotencyKeys = IdempotencyKeys(opened, config)

    /** Throws when the database does not answer, or has no table for the keys of the idempotent route. */
    suspend fun open(idempotent: String?) {
        if (opened.isInitialized() || idempotent != null) database.ping()
        if (idempotent != null) keys.check(idempotent)
    }

    suspend fun prune(idempotent: String?) {
        cache.prune()
        stores.forEach { it.prune() }
        if (idempotent != null) keys.prune()
    }

    suspend fun close() {
        if (opened.isInitialized()) withContext(Dispatchers.IO) { database.close() }
    }

    /** The `503` of a database that could not answer, or of a counter. */
    fun outageOf(error: Throwable): HttpProblem? =
        when (if (opened.isInitialized()) database.outageOf(error) else null) {
            Outage.BUSY -> busy()
            Outage.LOST -> HttpProblem(503, LOST)
            null -> if (error is UncountedRequest) busy() else null
        }
}

internal fun busy() = HttpProblem(503, "The API is busy. Try again in a moment.", "Retry-After" to "1")

private const val LOST = "The API lost its connection to the data. Read what is stored before you send a change again."
