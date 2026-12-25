package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import java.sql.SQLException

/** restrict_violation, foreign_key_violation, unique_violation, exclusion_violation. */
private val conflicts = setOf("23001", "23503", "23505", "23P01")

/** serialization_failure, deadlock_detected, lock_not_available, query_canceled, too_many_connections, cannot_connect_now. */
private val busy = setOf("40001", "40P01", "55P03", "57014", "53300", "57P03")

/** The server stops. */
private val lost = setOf("57P01", "57P02")

/** Spaces and comments, except a comment that holds another one. */
private const val BLANK = """(?:\s++|--.*+|/\*(?:(?!/\*)[\s\S])*?\*/)*+"""

/**
 * A single statement on an index that lets the queries of its table pass while it waits. Any other form, even one that
 * PostgreSQL would run the same way, has the short wait.
 */
private val passing =
    listOf(
        """create\s+(?:unique\s+)?index\s+concurrently\s""",
        """drop\s+index\s+concurrently\s""",
        """reindex\s+(?:index|table|schema|database)\s+concurrently\s""",
        """reindex\s*\((?:\s*verbose\s*,)?\s*concurrently\s*(?:,\s*verbose\s*)?\)""",
    ).joinToString("|", "$BLANK(?:", ")[^;]*(?:;$BLANK)?").toRegex(RegexOption.IGNORE_CASE)

/** PostgreSQL: `postgres://user:password@localhost:5432/shop`. */
public data object Postgres : Dialect {
    override val name: String = "postgres"
    override val schemes: Set<String> = setOf("postgres", "postgresql")
    override val driver: String = "org.postgresql:postgresql"

    override val migrationLock: MigrationLock =
        MigrationLock(
            take = "SELECT pg_try_advisory_lock(hashtext('orbel.migrations')) AS taken",
            release = "SELECT pg_advisory_unlock(hashtext('orbel.migrations'))",
            boundWait = { "SET lock_timeout = '${it}s'" },
        )

    override fun letsPass(migration: String): Boolean = passing.matches(migration)

    /**
     * A text goes to any column that reads one, such as a `UUID`, a `TIMESTAMPTZ` or a `JSONB`. The errors leave out the
     * values of the rows, which the log would keep. A connection that only reads refuses a write out of a transaction too.
     */
    private val settings =
        mapOf(
            "stringtype" to "unspecified",
            "logServerErrorDetail" to "false",
            "tcpKeepAlive" to "true",
            "readOnlyMode" to "always",
            "socketFactory" to PostgresSockets::class.java.name,
        )

    override fun source(
        config: DatabaseConfig,
        scripts: Boolean,
    ): Source {
        val silence = if (scripts) emptyMap() else mapOf("socketTimeout" to "${config.silence.inWholeSeconds}")
        return serverSource(config.url, "postgresql", settings + silence)
    }

    override fun idType(): String = "BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY"

    override fun timeType(): String = "TIMESTAMPTZ"

    override fun isConflict(error: SQLException): Boolean = error.sqlState in conflicts

    override fun isBusy(error: SQLException): Boolean = error.sqlState in busy || isUnreachable(error)

    /** read_only_sql_transaction */
    override fun isReadOnly(error: SQLException): Boolean = error.sqlState == "25006"

    override val readOnlyCheck: String =
        "SELECT CASE current_setting('transaction_read_only') WHEN 'on' THEN 1 ELSE 0 END AS only_reads"

    override fun isLost(error: SQLException): Boolean = error.sqlState in lost || isBroken(error)
}
