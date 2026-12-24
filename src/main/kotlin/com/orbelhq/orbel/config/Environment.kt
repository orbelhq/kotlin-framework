package com.orbelhq.orbel.config

import com.orbelhq.orbel.log.JsonLogger
import com.orbelhq.orbel.log.Level
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The settings that stop the start, each with its reason. */
public class WrongConfig(
    public val mistakes: List<String>,
) : Exception(mistakes.joinToString("\n"))

/** Where debug may start: a name that nobody foresaw, such as `prod`, never shows an internal error. */
private val debugEnvironments = setOf("local", "development", "testing")

private const val MOST_SECONDS = 2_147_483

/** How a variable is written, and what an error asks for. */
private class Writing<T>(
    val expected: String,
    val parse: (String) -> T?,
)

private const val LAST_PORT = 65_535

/**
 * The settings of the environment, by default the one of the process. Throws a [WrongConfig] that names every wrong
 * variable. `APP_DEBUG` counts only when `APP_ENV` is `local`, `development` or `testing`.
 */
public fun loadConfig(variables: Map<String, String> = System.getenv()): Config {
    val environment = Environment(variables)
    val config = environment.config()
    if (environment.mistakes.isNotEmpty()) {
        throw WrongConfig(environment.mistakes)
    }
    return config
}

/** Reads the variables, and gathers what is wrong in them. A variable that is empty is not set. */
private class Environment(
    private val variables: Map<String, String>,
) {
    val mistakes = mutableListOf<String>()

    fun config(): Config {
        val name = text("APP_ENV", "production")
        return Config(
            name = text("APP_NAME", "Orbel API"),
            version = text("APP_VERSION", "1.0.0"),
            environment = name,
            debug = flag("APP_DEBUG") && name in debugEnvironments,
            server = server(),
            database = database(),
            cachePath = text("CACHE_PATH", "storage/cache"),
            session = SessionConfig(duration("SESSION_LIFETIME", 7200), flag("SESSION_COOKIE")),
            idempotencyLifetime = duration("IDEMPOTENCY_LIFETIME", 86_400),
            logger = JsonLogger(level("LOG_LEVEL", Level.INFO)),
            accessLevel = level("ACCESS_LOG_LEVEL", Level.DEBUG),
        )
    }

    private fun server() =
        ServerConfig(
            host = text("HOST", "127.0.0.1"),
            port = whole("PORT", 8000, 0..LAST_PORT),
            maxConnections = whole("MAX_CONNECTIONS", affordableConnections(), 1..Int.MAX_VALUE),
            hosts = list("APP_HOSTS"),
            timeouts = timeouts(),
            trustedProxies = proxies(),
        )

    private fun timeouts() =
        Timeouts(
            readHeader = duration("READ_HEADER_TIMEOUT", 10),
            read = duration("READ_TIMEOUT", 60),
            write = duration("WRITE_TIMEOUT", 60),
            idle = duration("IDLE_TIMEOUT", 120),
            shutdown = duration("SHUTDOWN_TIMEOUT", 10),
        )

    private fun database() =
        DatabaseConfig(
            url = text("DATABASE_URL", DatabaseConfig().url),
            maxConnections = whole("DATABASE_MAX_CONNECTIONS", DatabaseConfig().maxConnections, 1..Int.MAX_VALUE),
            timeout = duration("DATABASE_TIMEOUT", 30),
            readUrl = find("DATABASE_READ_URL"),
        )

    private fun find(name: String): String? = variables[name]?.ifEmpty { null }

    private fun text(
        name: String,
        default: String,
    ): String = find(name) ?: default

    private fun list(name: String): List<String> = text(name, "").split(',').map(String::trim).filter(String::isNotEmpty)

    private fun flag(name: String): Boolean = read(name, false, Writing("true or false", String::toBooleanStrictOrNull))

    private fun level(
        name: String,
        default: Level,
    ): Level =
        read(name, default, Writing("debug, info, warn or error") { written -> Level.entries.find { it.name.lowercase() == written } })

    private fun whole(
        name: String,
        default: Int,
        range: IntRange,
    ): Int {
        val expected = "an integer from ${range.first} to ${range.last}"
        return read(name, default, Writing(expected) { it.toIntOrNull()?.takeIf(range::contains) })
    }

    private fun duration(
        name: String,
        default: Int,
    ): Duration = whole(name, default, 1..MOST_SECONDS).seconds

    private fun proxies(): TrustedProxies =
        try {
            TrustedProxies(list("TRUSTED_PROXIES"))
        } catch (error: IllegalArgumentException) {
            mistakes += error.message.orEmpty()
            TrustedProxies(emptyList())
        }

    private fun <T : Any> read(
        name: String,
        default: T,
        writing: Writing<T>,
    ): T {
        val written = find(name) ?: return default
        return writing.parse(written) ?: default.also { mistakes += "$name must be ${writing.expected}." }
    }
}
