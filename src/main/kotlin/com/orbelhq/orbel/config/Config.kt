package com.orbelhq.orbel.config

import com.orbelhq.orbel.log.JsonLogger
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.log.Logger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** The settings of an API. A test writes those it needs; [loadConfig] reads them from the environment. */
public data class Config(
    /** The title and the version of the OpenAPI document. */
    val name: String = "Orbel API",
    val version: String = "1.0.0",
    /** Where the API runs: `production` unless `APP_ENV` says otherwise. */
    val environment: String = "production",
    /** Serves `/openapi.json` and shows the message of internal errors: never on a public server. */
    val debug: Boolean = false,
    val server: ServerConfig = ServerConfig(),
    val database: DatabaseConfig = DatabaseConfig(),
    /** The folder of the cache, that holds the sessions too. */
    val cachePath: String = "storage/cache",
    val session: SessionConfig = SessionConfig(),
    /** How long an idempotent route keeps an answer. */
    val idempotencyLifetime: Duration = 24.hours,
    val logger: Logger = JsonLogger(Level.INFO),
    /** The level of the line that each request writes: `DEBUG`, so that production has none. */
    val accessLevel: Level = Level.DEBUG,
)

/** Where the server listens, and whom it answers. */
public data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 8000,
    /** The hosts that the API answers, besides this computer. Without one, any host is answered out of debug. */
    val hosts: List<String> = emptyList(),
    val timeouts: Timeouts = Timeouts(),
    val trustedProxies: TrustedProxies = TrustedProxies(emptyList()),
    /**
     * The most connections at once, `MAX_CONNECTIONS`: by default, as many as the memory and the open files of the process
     * allow. One client that is no trusted proxy takes a fourth of them.
     */
    val maxConnections: Int = affordableConnections(),
)

/** How long the server waits, so that a slow client cannot hold a connection forever. */
public data class Timeouts(
    /** For the headers of a request, `READ_HEADER_TIMEOUT`. */
    val readHeader: Duration = 10.seconds,
    /** For the whole request, its body included, `READ_TIMEOUT`. */
    val read: Duration = 60.seconds,
    /** For the handler and its answer, `WRITE_TIMEOUT`. */
    val write: Duration = 60.seconds,
    /** For the next request of a connection, `IDLE_TIMEOUT`. */
    val idle: Duration = 120.seconds,
    /** For the requests in flight once the server stops, `SHUTDOWN_TIMEOUT`. */
    val shutdown: Duration = 10.seconds,
)

/** The database of the tables. */
public data class DatabaseConfig(
    val url: String = "sqlite:storage/database.sqlite",
    /** The most connections that the process keeps open. */
    val maxConnections: Int = 25,
    /** For a query, `DATABASE_TIMEOUT`, in whole seconds. SQLite, which has no server, bounds none. */
    val timeout: Duration = 30.seconds,
    /**
     * A replica of the database, `DATABASE_READ_URL`, on a server of the same kind, that `app.replica` reads. Without one,
     * it reads the database. It has as many connections, and as much time.
     */
    val readUrl: String? = null,
) {
    init {
        require(timeout >= 1.seconds) { "DATABASE_TIMEOUT is one second or more: JDBC reads less as no limit." }
    }

    /** The URL may hold a password: neither a log nor an error shows it. */
    override fun toString(): String = "DatabaseConfig(${url.substringBefore(':')}, $maxConnections)"
}

/** How long a session lasts, and how a client sends it. */
public data class SessionConfig(
    val lifetime: Duration = 2.hours,
    /** Lets a browser send its session in a cookie: a request that changes something then needs `X-CSRF-Token`. */
    val cookie: Boolean = false,
)
