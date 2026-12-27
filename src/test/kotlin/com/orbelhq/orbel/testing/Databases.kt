package com.orbelhq.orbel.testing

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Postgres
import com.orbelhq.orbel.foundation.OrbelApp
import kotlinx.coroutines.CoroutineScope
import org.junit.jupiter.api.DynamicTest
import java.nio.file.Files

/** The databases that every test of a table runs on: SQLite, and those of `TEST_DATABASES`, separated by spaces. */
private val servers =
    System
        .getenv("TEST_DATABASES")
        .orEmpty()
        .split(' ')
        .filter(String::isNotEmpty)

/** A database that nothing used, in a file of its own. */
fun emptyFile(maxConnections: Int = 8): DatabaseConfig =
    DatabaseConfig("sqlite:${Files.createTempDirectory("orbel")}/data/test.sqlite", maxConnections)

private suspend fun emptied(url: String): DatabaseConfig {
    val config = DatabaseConfig(url, maxConnections = 8)
    Database(config).use { database ->
        val schema = if (database.dialect == Postgres) "'public'" else "DATABASE()"
        val sql = "SELECT table_name AS name FROM information_schema.tables WHERE table_schema = $schema"
        database.query(sql) { it.text("name") }.forEach { database.execute("DROP TABLE ${database.dialect.quote(it)}") }
    }
    return config
}

/** Runs a test on each database, empty. */
fun onEach(test: suspend CoroutineScope.(Database) -> Unit): List<DynamicTest> =
    onEachAddress { Database(it).use { opened -> test(opened) } }

/** Runs a test on an application of each database, empty. */
fun onEachApp(test: suspend CoroutineScope.(OrbelApp) -> Unit): List<DynamicTest> =
    onEachAddress { address ->
        val app = OrbelApp(Config(database = address))
        app.database.use { test(app) }
    }

private fun onEachAddress(test: suspend CoroutineScope.(DatabaseConfig) -> Unit): List<DynamicTest> =
    (listOf("sqlite") + servers).map { url ->
        DynamicTest.dynamicTest(url.substringBefore(':')) { waiting { test(if (url == "sqlite") emptyFile() else emptied(url)) } }
    }
