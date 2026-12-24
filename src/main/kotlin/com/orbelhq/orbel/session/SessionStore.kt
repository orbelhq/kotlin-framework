package com.orbelhq.orbel.session

import com.orbelhq.orbel.cache.Cache
import com.orbelhq.orbel.codec.sha256Hex
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.deleteExpired
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * Keeps the sessions for their time, under a key that is not their token. The cache is one, for one machine; several
 * share [DatabaseSessions], or a store of your own. It keeps each text until its time is over: one that drops them
 * early may forget that `endAll` ended a session.
 */
public interface SessionStore {
    /** The text of a key, `null` when it is missing or its time is over. */
    public suspend fun read(key: String): String?

    public suspend fun write(
        key: String,
        text: String,
        lifetime: Duration,
    )

    /** Removes a key, and tells whether it was there, its time not over: of two calls at once, one alone gets `true`. */
    public suspend fun delete(key: String): Boolean

    /** Deletes what has expired. The server does it every hour. */
    public suspend fun prune()
}

/** Keeps the sessions in the cache of the API, for one machine. */
public class CachedSessions(
    private val cache: Cache,
) : SessionStore {
    override suspend fun read(key: String): String? = cache.get(key)

    override suspend fun write(
        key: String,
        text: String,
        lifetime: Duration,
    ): Unit = cache.set(key, text, lifetime)

    override suspend fun delete(key: String): Boolean = cache.delete(key)

    override suspend fun prune(): Unit = cache.prune()
}

/**
 * Keeps the sessions in the database of the API, for the machines that share it:
 * `app.sessions<Account>(DatabaseSessions(app.database))`. Its table is one of your migrations, the same for each
 * database:
 *
 * ```sql
 * CREATE TABLE sessions (id VARCHAR(64) PRIMARY KEY, content TEXT NOT NULL, expires_at BIGINT NOT NULL);
 * CREATE INDEX sessions_expires_at ON sessions (expires_at);
 * ```
 */
public class DatabaseSessions(
    private val database: Database,
    private val clock: Clock = Clock.System,
) : SessionStore {
    override suspend fun read(key: String): String? {
        val sql = "SELECT content FROM sessions WHERE id = ? AND expires_at > ?"
        return database.query(sql, sha256Hex(key), now()) { it.text("content") }.firstOrNull()
    }

    override suspend fun write(
        key: String,
        text: String,
        lifetime: Duration,
    ) {
        val upsert = database.dialect.upsert(listOf("content", "expires_at"))
        val expires = now() + lifetime.inWholeSeconds
        database.execute("INSERT INTO sessions (id, content, expires_at) VALUES (?, ?, ?) $upsert", sha256Hex(key), text, expires)
    }

    /** What has expired stays for [prune]. */
    override suspend fun delete(key: String): Boolean =
        database.execute("DELETE FROM sessions WHERE id = ? AND expires_at > ?", sha256Hex(key), now()) > 0

    override suspend fun prune() {
        database.deleteExpired("sessions", now())
    }

    private fun now(): Long = clock.now().epochSeconds
}
