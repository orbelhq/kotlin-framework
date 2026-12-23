package com.orbelhq.orbel.testing

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.database.Migrations
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.log.JsonLogger
import com.orbelhq.orbel.log.Level
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path

/** Where a test keeps what its API stores. */
private fun testConfig(folder: Path): Config =
    Config(
        environment = "testing",
        database = DatabaseConfig("sqlite:$folder/test.sqlite"),
        cachePath = "$folder/cache",
        logger = JsonLogger(Level.WARN),
    )

/**
 * Runs a test on an API of its own, whose database is empty and has the migrations of the project:
 *
 * ```kotlin
 * @Test
 * fun `creates a user`() = testApi(::api) { client ->
 *     assertEquals(201, client.post("/v1/users", """{"email": "ada@example.com"}""").status)
 * }
 * ```
 */
public fun testApi(
    declare: (Config) -> OrbelApp,
    test: suspend (TestClient) -> Unit,
): Unit =
    testApp(declare) { app ->
        val api = app.build()
        api.open()
        test(TestClient(api))
    }

/** Runs a test on the declaration of an API, for what no request does: `app.seed()`. */
public fun testApp(
    declare: (Config) -> OrbelApp,
    test: suspend (OrbelApp) -> Unit,
): Unit =
    runBlocking {
        val folder = Files.createTempDirectory("orbel")
        try {
            val config = testConfig(folder)
            Migrations(config.database).apply()
            val app = declare(config)
            app.database.use { test(app) }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
