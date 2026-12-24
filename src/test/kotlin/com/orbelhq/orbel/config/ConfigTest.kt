package com.orbelhq.orbel.config

import com.orbelhq.orbel.log.Level
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ConfigTest {
    @Test
    fun `has the settings of production without a variable, or with an empty one`() {
        val config = loadConfig(mapOf("APP_NAME" to "", "PORT" to ""))
        assertEquals(Config(server = config.server, logger = config.logger), config)
        assertEquals(Timeouts(), config.server.timeouts)
        assertEquals("127.0.0.1" to 8000, config.server.host to config.server.port)
        assertEquals("production", loadConfig().environment)
    }

    @Test
    fun `reads each variable`() {
        val config =
            loadConfig(
                mapOf(
                    "APP_ENV" to "local",
                    "APP_DEBUG" to "true",
                    "APP_HOSTS" to "api.example.com, ::1,",
                    "WRITE_TIMEOUT" to "5",
                    "DATABASE_URL" to "postgres://a:secret@localhost/shop",
                    "DATABASE_MAX_CONNECTIONS" to "3",
                    "ACCESS_LOG_LEVEL" to "info",
                    "SESSION_LIFETIME" to "3600",
                    "SESSION_COOKIE" to "true",
                ),
            )
        assertTrue(config.debug)
        assertEquals(listOf("api.example.com", "::1"), config.server.hosts)
        assertEquals(5.seconds to Level.INFO, config.server.timeouts.write to config.accessLevel)
        assertEquals("DatabaseConfig(postgres, 3)", config.database.toString())
        assertEquals(SessionConfig(1.hours, cookie = true), config.session)
    }

    @Test
    fun `bounds the queries and the connections, without a setting too, and names a replica when one is set`() {
        val config = loadConfig(mapOf("DATABASE_TIMEOUT" to "7", "MAX_CONNECTIONS" to "9"))
        assertNull(config.database.readUrl)
        assertEquals("postgres://b/shop", loadConfig(mapOf("DATABASE_READ_URL" to "postgres://b/shop")).database.readUrl)
        assertEquals(7.seconds to 9, config.database.timeout to config.server.maxConnections)
        assertEquals(Config().database.timeout to Config().server.maxConnections, 30.seconds to affordableConnections())
        assertFailsWith<IllegalArgumentException> { DatabaseConfig(timeout = 500.milliseconds) }
    }

    @Test
    fun `never debugs out of the environments of a developer`() {
        assertFalse(loadConfig(mapOf("APP_DEBUG" to "true")).debug)
        assertFalse(loadConfig(mapOf("APP_DEBUG" to "true", "APP_ENV" to "prod")).debug)
    }

    @Test
    fun `names every wrong variable at once`() {
        val variables =
            mapOf(
                "PORT" to "70000",
                "APP_DEBUG" to "yes",
                "LOG_LEVEL" to "loud",
                "READ_TIMEOUT" to "0",
                "TRUSTED_PROXIES" to "10.0.0.0/8, proxy",
            )
        val error = assertFailsWith<WrongConfig> { loadConfig(variables) }
        assertEquals(
            setOf(
                "PORT must be an integer from 0 to 65535.",
                "APP_DEBUG must be true or false.",
                "LOG_LEVEL must be debug, info, warn or error.",
                "READ_TIMEOUT must be an integer from 1 to 2147483.",
                "TRUSTED_PROXIES must list IP addresses or networks, not \"proxy\".",
            ),
            error.mistakes.toSet(),
        )
    }
}

class TrustedProxiesTest {
    private val proxies = TrustedProxies(listOf("10.0.0.0/8", "192.0.2.1", "2001:db8::/33"))

    @Test
    fun `believes the header of a trusted proxy alone`() {
        assertEquals("203.0.113.9", proxies.clientAddress("203.0.113.9", "1.1.1.1"))
        assertEquals("1.1.1.1", proxies.clientAddress("10.2.3.4", "9.9.9.9, 1.1.1.1"))
        assertEquals("1.1.1.1", proxies.clientAddress("::ffff:10.2.3.4", "1.1.1.1, 2001:db8::7, 192.0.2.1"))
        assertEquals("2001:db8:8000::1", proxies.clientAddress("10.2.3.4", "2001:db8:8000::1"))
        assertEquals("10.2.3.4", proxies.clientAddress("10.2.3.4", null))
    }

    @Test
    fun `takes the closest address that it knows when a hop is none`() {
        assertEquals("192.0.2.1", proxies.clientAddress("10.2.3.4", "1.1.1.1, forged, 192.0.2.1"))
        assertEquals("10.2.3.4", proxies.clientAddress("10.2.3.4", "1:2:3:4:5:6:7:8:9"))
    }

    @Test
    fun `refuses what is no network`() {
        listOf("10.0.0.0/33", "10.0.0.0/x", "10.0.0/8", "256.1.1.1", "example.com").forEach {
            assertFailsWith<IllegalArgumentException>(it) { TrustedProxies(listOf(it)) }
        }
    }
}
