package com.orbelhq.orbel.throttle

import com.orbelhq.orbel.codec.sha256Hex
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.deleteExpired
import java.sql.SQLException
import kotlin.time.Clock

/** Counts in the table `counters`, for the instances that share a database. The name keeps two limits apart. */
internal class DatabaseCounter(
    private val database: Database,
    private val name: String,
    private val clock: Clock = Clock.System,
) : RateCounter {
    /** The row stays held from its change to its read: two requests never get the same count. */
    override suspend fun hit(
        client: String,
        until: Long,
    ): Int {
        val id = sha256Hex("$name $until $client")
        val sql = "INSERT INTO counters (id, hits, expires_at) VALUES (?, 1, ?) ${database.dialect.increment("counters", "hits")}"
        return database.transaction {
            database.execute(sql, id, until)
            database.query("SELECT hits FROM counters WHERE id = ?", id) { it.long("hits") }.single().toInt()
        }
    }

    /** Throws when the table cannot be read: each request of the limit would be refused. */
    suspend fun check() {
        try {
            database.query("SELECT id FROM counters WHERE id = ''") {}
        } catch (error: SQLException) {
            throw IllegalStateException("app.counter(\"$name\") needs the table counters, as its documentation shows.", error)
        }
    }

    suspend fun prune() {
        database.deleteExpired("counters", clock.now().epochSeconds)
    }
}
