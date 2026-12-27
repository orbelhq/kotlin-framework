package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import java.sql.SQLException
import java.sql.SQLTransientConnectionException
import java.sql.Statement
import java.util.Properties
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The statements that keep the migrations to one process at a time. */
public class MigrationLock(
    /** A query that gives `taken`, and never waits: one that waits in PostgreSQL holds back the index of the other process. */
    public val take: String,
    public val release: String,
    /** Bounds the wait of a migration for a table, once the lock is taken, to a number of seconds. */
    public val boundWait: (Long) -> String,
)

/** How much longer than its query a connection waits, for a server that stopped answering. */
private val grace = 5.seconds

/** How long a connection waits for its server. Without an answer by then, it is lost. */
internal val DatabaseConfig.silence: Duration get() = timeout + grace

/** How JDBC opens a `DATABASE_URL`. */
public class Source(
    public val url: String,
    public val settings: Map<String, String>,
) {
    internal fun properties(): Properties = Properties().also { it.putAll(settings) }
}

/** Whether the server of a database takes writes, as the log and `/ready` say it. */
internal enum class Access(
    val text: String,
) {
    READ_WRITE("read_write"),
    READ_ONLY("read_only"),
}

/** What differs from a database to another. Nothing else in Orbel asks which one it talks to. */
public sealed interface Dialect {
    /** The name that `orbel about` shows. */
    public val name: String

    /** How a `DATABASE_URL` of this database starts, before the first colon. */
    public val schemes: Set<String>

    /** The library that the project adds to its `runtimeOnly` dependencies. */
    public val driver: String

    /** What a person has to know of a migration that failed, when the database undoes a part of it alone. */
    public val failureNote: String get() = ""

    /** `null` for a database whose first write gives a transaction all of it. */
    public val migrationLock: MigrationLock? get() = null

    /** Whether a migration outside a transaction holds back no query of its table while it waits: it then has a day. */
    public fun letsPass(migration: String): Boolean = false

    /** Whether one transaction at a time writes, whatever its rows. */
    public val hasOneWriter: Boolean get() = false

    /** What JDBC opens. A connection for `scripts` runs several statements at once, which the others refuse. */
    public fun source(
        config: DatabaseConfig,
        scripts: Boolean,
    ): Source

    /** Has the database stop a query that takes longer. */
    public fun limit(
        statement: Statement,
        time: Duration,
    ) {
        statement.queryTimeout = time.inWholeSeconds.toInt()
    }

    /** The name of a table or of a column, whatever it holds. */
    public fun quote(name: String): String = "\"${name.replace("\"", "\"\"")}\""

    /** The type of an `id` that its table numbers, and never gives twice. */
    public fun idType(): String

    /** The type of a moment. */
    public fun timeType(): String

    /** The type of a text beyond 64 KB. */
    public fun longTextType(): String = "TEXT"

    /** A moment in a query. */
    public fun time(moment: Instant): String = moment.toString()

    /**
     * The end of an `INSERT` that changes these columns, one or more, of the row that already has its `id`. How many rows it
     * counts differs from a database to another.
     */
    public fun upsert(changed: List<String>): String {
        require(changed.isNotEmpty()) { NOTHING_TO_CHANGE }
        return "ON CONFLICT (id) DO UPDATE SET ${changed.joinToString { "${quote(it)} = excluded.${quote(it)}" }}"
    }

    /**
     * The end of an `INSERT` that leaves alone the row that already has its `id`. MySQL counts one row for it too: read the row
     * to know which `INSERT` wrote it.
     */
    public val keepsExisting: String get() = "ON CONFLICT (id) DO NOTHING"

    /** The end of an `INSERT` that adds one to a column of the row that already has its `id`. */
    public fun increment(
        table: String,
        column: String,
    ): String = "ON CONFLICT (id) DO UPDATE SET ${quote(column)} = ${quote(table)}.${quote(column)} + 1"

    /** The end of a `SELECT` that holds its rows until the transaction ends: no other write changes them. */
    public val rowLock: String get() = " FOR UPDATE"

    /** Runs every statement of a migration. */
    public fun run(
        statement: Statement,
        script: String,
    ) {
        statement.execute(script)
        // The error of a statement comes with its result, and not before.
        do {
            val isOver = !statement.moreResults && statement.updateCount < 0
        } while (!isOver)
    }

    /** Whether a constraint refused a write: a value that must be unique, or a foreign key. */
    public fun isConflict(error: SQLException): Boolean

    /** Whether the database could not take the query, which changed nothing. */
    public fun isBusy(error: SQLException): Boolean

    /** Whether the server refused a write as it only reads, which is what a former primary does. */
    public fun isReadOnly(error: SQLException): Boolean = false

    /** A query that gives `1` as `only_reads` when the server refuses every write. */
    public val readOnlyCheck: String get() = "SELECT 0 AS only_reads"

    /** Whether the connection broke before the answer: a write may be made or not. */
    public fun isLost(error: SQLException): Boolean

    public companion object {
        private val all = listOf(Sqlite, Postgres, Mysql)

        /** The dialect of a `DATABASE_URL`. The error shows its scheme alone, as a URL may hold a password. */
        internal fun of(url: String): Dialect {
            val scheme = url.substringBefore(':')
            val known = all.flatMap { it.schemes }
            return all.find { scheme in it.schemes }
                ?: throw IllegalArgumentException("DATABASE_URL starts with ${known.joinToString(", ") { "$it:" }}, not with $scheme:")
        }
    }
}

internal const val NOTHING_TO_CHANGE =
    "upsert changes one column or more. To do something once for each id, create the row, and catch TakenValue."

/** The errors of the driver, behind those of the libraries that wrap them. */
internal fun sqlErrorsOf(error: Throwable): Sequence<SQLException> = generateSequence(error) { it.cause }.filterIsInstance<SQLException>()

/** Nothing answers at the address, or the pool waited for too long. */
internal fun isUnreachable(error: SQLException): Boolean = error is SQLTransientConnectionException || error.sqlState == "08001"

/** The state of a connection that existed: SQL gives it the class 08. */
internal fun isBroken(error: SQLException): Boolean = error.sqlState.orEmpty().startsWith("08") && !isUnreachable(error)

/** `postgres://user:p%40ss@localhost:5432/shop?sslmode=require` for JDBC, which takes the user and the password apart. */
internal fun serverSource(
    url: String,
    scheme: String,
    settings: Map<String, String>,
): Source {
    val uri = addressOf(url)
    // The first colon ends the user: the password may hold others.
    val account = uri.rawUserInfo.orEmpty()
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    val port = if (uri.port < 0) "" else ":${uri.port}"
    val login =
        mapOf("user" to account.substringBefore(':'), "password" to account.substringAfter(':', ""))
            .mapValues { decoded(it.value) }
            .filterValues(String::isNotEmpty)
    return Source("jdbc:$scheme://${uri.host}$port${uri.rawPath}$query", settings + login)
}

/** The error of the library quotes the address, with its password. */
private fun addressOf(url: String): java.net.URI =
    try {
        java.net.URI(url).also { require(it.host != null && !isCut(it)) { NO_ADDRESS } }
    } catch (_: java.net.URISyntaxException) {
        throw IllegalArgumentException(NO_ADDRESS)
    }

/** Whether a `/`, `?` or `#` of the password ended the server too early: `postgres://me:12/3@localhost/shop`. */
private fun isCut(address: java.net.URI): Boolean {
    val query = address.rawQuery.orEmpty().substringBefore('=')
    return address.rawUserInfo == null && '@' in "${address.rawPath}$query${address.rawFragment}"
}

private const val NO_ADDRESS =
    "DATABASE_URL names no server. Write each special character of its password as its code, such as %23 for # and %25 for %."

/** What is wrong in the address of a replica, if anything. It may hold a password, that the text leaves out. */
internal fun replicaMistake(
    url: String,
    readUrl: String,
): String? {
    val dialect = Dialect.of(url)
    return when {
        dialect == Sqlite || readUrl.substringBefore(':') !in dialect.schemes -> {
            "DATABASE_READ_URL names a replica of DATABASE_URL, on a server of the same kind: SQLite has none."
        }

        hostOf(readUrl) == null -> {
            "DATABASE_READ_URL names no server."
        }

        else -> {
            null
        }
    }
}

private fun hostOf(url: String): String? =
    try {
        addressOf(url).host
    } catch (_: IllegalArgumentException) {
        null
    }

private fun decoded(text: String): String = java.net.URLDecoder.decode(text.replace("+", "%2B"), Charsets.UTF_8)
