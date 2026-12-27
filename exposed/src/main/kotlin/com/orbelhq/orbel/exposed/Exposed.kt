package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.foundation.OrbelApp
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.core.vendors.MariaDBDialect
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

/**
 * Exposed on the database of an API: `exposed.read { UsersTable.selectAll().map(::userOf) }`. Orbel opens the connections and
 * commits, so a query has the time, the memory and the answers to an error of any other. An adapter holds one for its life:
 * Exposed forgets none of them.
 */
public class Exposed(
    app: OrbelApp,
) {
    private val main = app.database
    private val replica by lazy { app.replica.database }

    /** The connection of the thread, for the time of a work: Exposed asks for it without a parameter. */
    private val lent = ThreadLocal<Connection>()

    private val library by lazy {
        ExposedDatabase.connect(
            ::connection,
            DatabaseConfig {
                // Orbel answers 503 to a busy database: a second attempt here would run the work twice in its transaction.
                defaultMaxAttempts = 1
                // The driver of MySQL opens MariaDB too, whose SQL is not the same.
                explicitDialect = if ("MariaDB" in connection().metaData.databaseProductVersion) MariaDBDialect() else null
            },
        )
    }

    /** Reads, and refuses to write. Take the rows out of the query inside `work`, with `map` or `toList`. */
    public suspend fun <R> read(work: JdbcTransaction.() -> R): R = lend(main.reader, work)

    /** Writes in a transaction, or in the one that is open. What it throws undoes the whole of it. */
    public suspend fun <R> write(work: JdbcTransaction.() -> R): R = lend(main, work)

    /** Reads the replica of `DATABASE_READ_URL`, late by a moment, or the database without this setting. It refuses to write. */
    public suspend fun <R> replica(work: JdbcTransaction.() -> R): R = lend(replica, work)

    /** Holds the writes of several adapters together, all of them or none. */
    public suspend fun <R> transaction(work: suspend () -> R): R = main.transaction(work)

    private fun connection(): Connection =
        checkNotNull(lent.get()) { "Call Exposed inside exposed.read, exposed.write or exposed.replica." }

    private suspend fun <R> lend(
        database: Database,
        work: JdbcTransaction.() -> R,
    ): R =
        database.lend { connection ->
            lent.set(connection)
            try {
                transaction(library, statement = work)
            } finally {
                lent.remove()
            }
        }
}
