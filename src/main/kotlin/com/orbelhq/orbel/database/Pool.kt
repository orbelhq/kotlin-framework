package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.time.Duration.Companion.seconds

/** How long a query waits for a connection before the database counts as busy. */
internal val patience = 5.seconds

/** How the log calls a database. */
internal fun nameOf(onlyReads: Boolean): String = if (onlyReads) "replica" else "primary"

/** The connections of a database. None opens before the first query. */
internal fun poolOf(
    source: Source,
    config: DatabaseConfig,
    onlyReads: Boolean,
): HikariDataSource {
    requireDriver(Dialect.of(config.url), source.url)
    val settings =
        HikariConfig().apply {
            poolName = nameOf(onlyReads)
            jdbcUrl = source.url
            dataSourceProperties = source.properties()
            maximumPoolSize = config.maxConnections
            minimumIdle = 0
            isReadOnly = onlyReads
            connectionTimeout = patience.inWholeMilliseconds
            // The first query says what is wrong, with the error of the driver.
            initializationFailTimeout = -1
        }
    return HikariDataSource(settings)
}

/** The error of JDBC names neither the library nor the setting. */
internal fun requireDriver(
    dialect: Dialect,
    url: String,
) {
    check(DriverManager.drivers().anyMatch { it.acceptsURL(url) }) {
        "Nothing opens a DATABASE_URL in ${dialect.name}: add runtimeOnly(\"${dialect.driver}\") to the dependencies of the project."
    }
}

/**
 * Undoes a transaction, and gives whether the connection is as it was before: one that is not serves no other request. What
 * breaks here does not hide the reason.
 */
internal fun undo(
    connection: Connection,
    reason: Throwable,
): Boolean =
    try {
        connection.rollback()
        connection.autoCommit = true
        true
    } catch (error: SQLException) {
        reason.addSuppressed(error)
        false
    }
