package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import java.sql.Statement
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** A foreign key, a primary key and a unique value. A missing value is a bug instead. */
private val conflicts =
    setOf(
        SQLiteErrorCode.SQLITE_CONSTRAINT_FOREIGNKEY,
        SQLiteErrorCode.SQLITE_CONSTRAINT_PRIMARYKEY,
        SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE,
    )

private val sortable = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** SQLite, whose file needs no server: `sqlite:storage/database.sqlite`. */
public data object Sqlite : Dialect {
    override val name: String = "sqlite"
    override val schemes: Set<String> = setOf("sqlite")
    override val driver: String = "org.xerial:sqlite-jdbc"

    override val hasOneWriter: Boolean = true

    /** A transaction takes the file as it begins, so that two of them never wait for each other. */
    private val settings =
        mapOf("journal_mode" to "WAL", "busy_timeout" to "5000", "foreign_keys" to "true", "transaction_mode" to "IMMEDIATE")

    override fun source(
        config: DatabaseConfig,
        scripts: Boolean,
    ): Source {
        val path = config.url.removePrefix("sqlite:").removePrefix("//")
        require(path.isNotEmpty() && !path.startsWith(":")) {
            "DATABASE_URL names the file of SQLite, such as sqlite:storage/database.sqlite: each connection to $path has its own data."
        }
        Path
            .of(path)
            .toAbsolutePath()
            .parent
            .let(Files::createDirectories)
        return Source("jdbc:sqlite:$path", settings)
    }

    /** Its driver takes this time as the one to wait for the file, and bounds no query with it. */
    override fun limit(
        statement: Statement,
        time: Duration,
    ): Unit = Unit

    /** Without AUTOINCREMENT, a new row may take the id of a deleted one. */
    override fun idType(): String = "INTEGER PRIMARY KEY AUTOINCREMENT"

    override fun timeType(): String = "TEXT"

    /** SQLite compares texts: three digits after the second, even when they are zeros, keep them in the order of the moments. */
    override fun time(moment: Instant): String = sortable.format(moment.toJavaInstant())

    /** A transaction already holds the whole file. */
    override val rowLock: String = ""

    /** Its driver runs the first statement alone of any other method. */
    override fun run(
        statement: Statement,
        script: String,
    ) {
        statement.executeUpdate(script)
    }

    override fun isConflict(error: SQLException): Boolean = error is SQLiteException && error.resultCode in conflicts

    /** Another process writes for longer than the time to wait. */
    override fun isBusy(error: SQLException): Boolean = error.errorCode == SQLiteErrorCode.SQLITE_BUSY.code || isUnreachable(error)

    /** A file has no connection to lose. */
    override fun isLost(error: SQLException): Boolean = false
}
