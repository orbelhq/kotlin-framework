package com.orbelhq.orbel.database

import java.sql.SQLException

/** restrict_violation, foreign_key_violation, unique_violation, exclusion_violation. */
private val conflicts = setOf("23001", "23503", "23505", "23P01")

/** serialization_failure, deadlock_detected, lock_not_available, too_many_connections, cannot_connect_now. */
private val busy = setOf("40001", "40P01", "55P03", "53300", "57P03")

/** The server stops. */
private val lost = setOf("57P01", "57P02")

/** PostgreSQL: `postgres://user:password@localhost:5432/shop`. */
public data object Postgres : Dialect {
    override val name: String = "postgres"
    override val schemes: Set<String> = setOf("postgres", "postgresql")
    override val driver: String = "org.postgresql:postgresql"

    override val migrationLock: MigrationLock =
        MigrationLock(
            take = "SELECT pg_advisory_lock(hashtext('orbel.migrations'))",
            release = "SELECT pg_advisory_unlock(hashtext('orbel.migrations'))",
        )

    /** A text goes to any column that reads one, such as a `UUID`, a `TIMESTAMPTZ` or a `JSONB`. */
    override fun source(
        url: String,
        scripts: Boolean,
    ): Source = serverSource(url, "postgresql", mapOf("stringtype" to "unspecified"))

    override fun idType(): String = "BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY"

    override fun timeType(): String = "TIMESTAMPTZ"

    override fun isConflict(error: SQLException): Boolean = error.sqlState in conflicts

    override fun isBusy(error: SQLException): Boolean = error.sqlState in busy || isUnreachable(error)

    override fun isLost(error: SQLException): Boolean = error.sqlState in lost || isBroken(error)
}
