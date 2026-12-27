package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLException
import java.sql.Statement
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

/** Why the database could not answer, when it is not the query itself. */
public enum class Outage {
    /** It is busy or down, and nothing changed. */
    BUSY,

    /** The connection broke before the answer: a write may be made or not. */
    LOST,
}

private const val READS_ONLY = "This only reads: write with app.table and app.database."

/** A statement and what its `?` stand for. */
private class Query(
    val sql: String,
    val parameters: Array<out Any?>,
)

/** The SQL database of an API, at its `DATABASE_URL`. It connects with its first query. */
public class Database internal constructor(
    internal val config: DatabaseConfig,
    private val forScripts: Boolean,
    /** The database that this one is the replica of. */
    private val main: Database? = null,
) : AutoCloseable {
    public constructor(config: DatabaseConfig) : this(config, forScripts = false)

    public val dialect: Dialect = main?.dialect ?: Dialect.of(config.url)

    internal val onlyReads: Boolean = main != null
    private val opened = lazy(::open)
    private val reach by lazy { Reach(opened.value) }

    private val key = object : CoroutineContext.Key<Held> {}

    /** A thread for each connection: a query that waits for its turn holds none. */
    private val threads = Dispatchers.IO.limitedParallelism(config.maxConnections)
    private val connections = Turns(config.maxConnections, "Every connection to the ${nameOf(onlyReads)} is taken.")

    /** Without it, the connections would fight for the only writer of SQLite, and one of them could lose for seconds. */
    private val writes = if (dialect.hasOneWriter) Turns(1, "Another write holds the database for too long.") else null

    /** The rows of a query: `database.query("SELECT name FROM users WHERE id = ?", id) { it.text("name") }`. */
    public suspend fun <R> query(
        sql: String,
        vararg parameters: Any?,
        read: (Row) -> R,
    ): List<R> {
        val weight = currentCoroutineContext()[Weight] ?: Weight.unbounded()
        val place = readable()

        suspend fun rows() = place.prepared(Query(sql, parameters)) { weight.receiving { rowsOf(it.executeQuery(), weight) } }
        return (if (main == null && mayWrite(sql)) writing(::rows) else rows()).map(read)
    }

    /** Runs a statement, and gives how many rows it found to change. */
    public suspend fun execute(
        sql: String,
        vararg parameters: Any?,
    ): Int = writable().writing { prepared(Query(sql, parameters)) { it.executeUpdate() } }

    /** Runs an `INSERT`, and gives the `id` that the table numbered. */
    public suspend fun insert(
        sql: String,
        vararg parameters: Any?,
    ): Long =
        writable().writing {
            prepared(Query(sql, parameters), givesId = true) { statement ->
                statement.executeUpdate()
                statement.generatedKeys.use { keys ->
                    check(keys.next()) { "The table numbers no id." }
                    keys.getLong(1)
                }
            }
        }

    /**
     * Runs the queries of `work` together, or none of them when it throws or is cancelled. Those of its child coroutines
     * are part of it, one at a time. A transaction inside another one is a part of it.
     */
    public suspend fun <R> transaction(work: suspend () -> R): R =
        if (writable().isInTransaction()) {
            work()
        } else {
            writing { holding { together(Held(key, it.connection, isTransaction = true), work) } }
        }

    /**
     * Lends the connection to a library that speaks JDBC: `database.lend { DSL.using(it).fetch(sql) }`. What it writes is a part
     * of the open transaction, or of one of its own, that Orbel alone commits. Read the rows inside `work`: the connection is
     * no longer lent after it.
     */
    public suspend fun <R> lend(work: (Connection) -> R): R {
        val weight = currentCoroutineContext()[Weight] ?: Weight.unbounded()

        suspend fun lentBy(place: Database) =
            place.holding { held ->
                held.turn.withLock {
                    place.runOn(held) { connection, running ->
                        running.each { begin -> weight.keeping { work(LentConnection(connection, Loan(this, begin, held))) } }
                    }
                }
            }
        return if (main == null) transaction { lentBy(this) } else lentBy(readable())
    }

    /** Refuses the write of a library that reads, by the first word of its SQL: `null` for a statement that shows it later. */
    internal fun requireAllowed(sql: String?): Unit = check(main == null || (sql != null && !writes(sql))) { READS_ONLY }

    internal fun limit(statement: Statement): Unit = dialect.limit(statement, config.timeout)

    /**
     * What reads the replica of `DATABASE_READ_URL`, or this database without one. It refuses to write. Inside a transaction of
     * this database, it reads in the transaction, whose changes the replica has not.
     */
    internal fun replica(): Database = onlyReading(config.copy(url = config.readUrl ?: config.url))

    private fun onlyReading(config: DatabaseConfig) = Database(config, forScripts = false, main = this)

    /**
     * This database, to read alone: it refuses to write. What it lends is in no transaction of its own, and with SQLite it
     * leaves the only writer to the others. A write that hides behind a `SELECT` or a `WITH` passes: it belongs in `transaction`.
     */
    public val reader: Database by lazy { if (main == null) onlyReading(config.copy(readUrl = null)) else this }

    /** Where a query reads: a replica has its own connections only when it has a server, and out of a transaction. */
    private suspend fun readable(): Database = main?.takeIf { config.readUrl == null || it.isInTransaction() } ?: this

    private fun writable(): Database = also { check(main == null) { READS_ONLY } }

    /** Whether other changes are part of the same transaction. */
    public suspend fun isInTransaction(): Boolean = currentCoroutineContext()[(main ?: this).key]?.isTransaction == true

    /** Throws when the database does not answer. */
    public suspend fun ping() {
        access()
    }

    /**
     * What the server lets do now. The connection to one that only reads closes: after a switchover, the next one follows the
     * address to the new primary. Throws when the server does not answer.
     */
    internal suspend fun access(): Access =
        try {
            readable().prepared(Query(dialect.readOnlyCheck, emptyArray())) { statement ->
                val onlyReads = rowsOf(statement.executeQuery(), Weight.unbounded()).single().long("only_reads") == 1L
                if (onlyReads && main == null) opened.value.evictConnection(statement.connection)
                if (onlyReads) Access.READ_ONLY else Access.READ_WRITE
            }
        } catch (error: SQLException) {
            throw IllegalStateException("The database of DATABASE_URL does not answer: ${error.message}", error)
        }

    /** Why the database could not answer, `null` when the error is not of that kind. */
    public fun outageOf(error: Throwable): Outage? {
        if (isFull(error)) return Outage.LOST
        return sqlErrorsOf(error).firstNotNullOfOrNull {
            when {
                dialect.isBusy(it) || dialect.isReadOnly(it) -> Outage.BUSY
                dialect.isLost(it) -> Outage.LOST
                else -> null
            }
        }
    }

    /** Closes the connections. */
    override fun close() {
        if (opened.isInitialized()) opened.value.close()
    }

    /** Runs every query of `work` on the same connection. */
    internal suspend fun <R> pinned(work: suspend () -> R): R = holding { withContext(it) { work() } }

    /** Runs the statements of a migration. */
    internal suspend fun script(script: String): Unit =
        writing {
            blocking { connection, running ->
                connection.createStatement().use { statement -> running.run(statement) { dialect.run(it, script) } }
            }
        }

    private suspend fun <R> prepared(
        query: Query,
        givesId: Boolean = false,
        run: (PreparedStatement) -> R,
    ): R =
        blocking { connection, running ->
            val prepared = if (givesId) connection.prepareStatement(query.sql, arrayOf("id")) else connection.prepareStatement(query.sql)
            prepared.use { statement ->
                query.parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                // A migration takes the time that it needs.
                if (!forScripts) limit(statement)
                running.run(statement, run)
            }
        }

    private suspend fun <R> blocking(work: (Connection, Running) -> R): R =
        holding { held ->
            held.turn.withLock { runOn(held, work) }
        }

    /**
     * After a switchover, the address leads to the new primary, and the open connections to the former one, which refuses
     * the writes. A connection whose rows were cut serves no other request: a driver does not always say that it is broken.
     * It runs on the thread of the query: a client that left changes nothing to it.
     */
    private fun <R> followed(
        connection: Connection,
        work: () -> R,
    ): R =
        try {
            work()
        } catch (error: Exception) {
            if (main == null && sqlErrorsOf(error).any(dialect::isReadOnly)) forgetServer()
            if (isFull(error)) opened.value.evictConnection(connection)
            throw error
        }

    private suspend fun <R> runOn(
        held: Held,
        work: (Connection, Running) -> R,
    ): R {
        held.requireWhole()
        val running = Running()
        try {
            return stoppable(threads, running) { followed(held.connection) { work(held.connection, running) } }
        } finally {
            if (running.isStopped) held.cut()
        }
    }

    /** Closes each connection, once given back: the next ones follow the address. */
    internal fun forgetServer() {
        opened.value.hikariPoolMXBean.softEvictConnections()
    }

    /** Gives the connection that the coroutine holds, or takes one for the time of `work`. */
    private suspend fun <R> holding(work: suspend (Held) -> R): R {
        val held = currentCoroutineContext()[key]
        return if (held == null) connections.take { connected(work) } else work(held)
    }

    /**
     * Runs what writes when its turn comes. The turn comes before the connection: the writes that wait leave the connections to
     * the reads. A transaction has its turn already.
     */
    private suspend fun <R> writing(work: suspend () -> R): R = if (writes == null || isInTransaction()) work() else writes.take(work)

    private suspend fun <R> connected(work: suspend (Held) -> R): R {
        val connection = AtomicReference<Connection>()
        try {
            always { connection.set(reach.connection()) }
            return work(Held(key, connection.get(), isTransaction = false))
        } finally {
            always { connection.get()?.close() }
        }
    }

    private suspend fun <R> together(
        held: Held,
        work: suspend () -> R,
    ): R {
        val connection = held.connection
        withContext(threads) { connection.autoCommit = false }
        try {
            val result = withContext(held) { work() }
            currentCoroutineContext().ensureActive()
            held.requireWhole()
            always {
                followed(connection) { connection.commit() }
                connection.autoCommit = true
            }
            return result
        } catch (error: Throwable) {
            always { if (!undo(connection, error)) opened.value.evictConnection(connection) }
            throw error
        }
    }

    /** Runs to its end, even for a client that left: a connection is always given back. */
    private suspend fun <R> always(work: () -> R): R = withContext(NonCancellable + threads) { work() }

    private fun open(): HikariDataSource = poolOf(dialect.source(config, forScripts), config, onlyReads)
}
