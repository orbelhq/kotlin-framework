package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.config.Timeouts
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Postgres
import com.orbelhq.orbel.domain.Refusal
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.session.SessionStore
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import com.orbelhq.orbel.throttle.throttle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.jupiter.api.TestFactory
import java.nio.file.Files
import java.sql.Connection
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

private const val ADD_ADA = "INSERT INTO people (id) VALUES ('ada')"

private fun Connection.run(sql: String): Int = prepareStatement(sql).use { it.executeUpdate() }

/** What a library throws around the error of the driver. */
private fun <R> wrapped(work: () -> R): R =
    try {
        work()
    } catch (error: SQLException) {
        throw UnsupportedOperationException(error)
    }

private suspend fun <R> refusing(work: suspend () -> R): R =
    try {
        work()
    } catch (error: SQLException) {
        throw Refusal("Ada is here.", error)
    }

/** What a handler that fails returns, for the compiler. */
private fun raise(error: Throwable): String = throw error

/** A store that cannot remove what has expired. */
private class BrokenStore(
    val error: Exception,
) : SessionStore {
    var prunes = 0

    override suspend fun read(key: String): String? = null

    override suspend fun write(
        key: String,
        text: String,
        lifetime: Duration,
    ) = Unit

    override suspend fun delete(key: String) = false

    override suspend fun prune() {
        prunes += 1
        throw error
    }
}

class OutageTest {
    private val journal = Journal()
    private val config = Config(logger = journal, cachePath = "${Files.createTempDirectory("orbel")}")

    @Test
    fun `answers a 503 when the counter of a limit fails, and logs why`() =
        waiting {
            val app = OrbelApp(config)
            app.use(throttle(5, 1.minutes) { _, _ -> error("The store is down.") })
            app.version(1, routes { get("/hello") { handle { _: Call -> "hello" } } })
            assertProblem(503, "The API is busy. Try again in a moment.", TestClient(app.build()).get("/v1/hello"))
            assertEquals(listOf("internal error"), journal.messages(Level.ERROR))
        }

    /** Asks an API, whose database is nowhere, for a route that fails and for its readiness. */
    private suspend fun outage(error: Throwable): Response {
        val app = OrbelApp(config.copy(database = DatabaseConfig("postgres://localhost:1/none")))
        app.database.use {
            app.routes(routes { get("/fail") { handle { _: Call -> raise(error) } } })
            val client = TestClient(app.build())
            assertProblem(503, "What the API needs does not answer.", client.get("/ready"))
            return client.get("/fail")
        }
    }

    @Test
    fun `answers a 503 when the database is busy, or when its connection breaks`() =
        waiting {
            val busy = outage(SQLException("no", "53300"))
            assertProblem(503, "The API is busy. Try again in a moment.", busy)
            assertEquals("1", busy.headers["Retry-After"])
            val lost = outage(IllegalStateException("read", SQLException("no", "08006")))
            assertProblem(503, "The API lost its connection to the data. Read what is stored before you send a change again.", lost)
            val lines = journal.lines.filter { it.message == "outage" }.map { it.fields["error"] }
            assertEquals(
                listOf<Any?>("java.sql.SQLException: no", "java.lang.IllegalStateException: read: java.sql.SQLException: no"),
                lines,
            )
        }

    /** Has the sessions to come of a database of PostgreSQL only read, as those of a former primary do, or write again. */
    private suspend fun Database.letWrite(writes: Boolean) =
        transaction {
            execute("SET TRANSACTION READ WRITE")
            val name = dialect.quote(query("SELECT current_database() AS name") { it.text("name") }.single())
            execute("ALTER DATABASE $name SET default_transaction_read_only = ${if (writes) "off" else "on"}")
        }

    /** The answers of a route that adds the same person twice, in a table of its own. */
    private suspend fun addedTwice(
        database: Database,
        add: suspend (Database) -> Int,
    ): List<Response> {
        database.execute("DROP TABLE IF EXISTS people")
        database.execute("CREATE TABLE people (id VARCHAR(9) PRIMARY KEY)")
        val app = OrbelApp(config.copy(database = database.config))
        app.routes(routes { post("/people") { handle { _: Call -> add(app.database) } } })
        val api = app.build()
        return List(2) { TestClient(api).post("/people", "") }.also { api.close() }
    }

    /** Runs a test on an API whose open connections only read, in a database that writes again after `letWrite`. */
    private fun onceReadOnly(test: suspend (TestClient, letWrite: suspend () -> Unit) -> Unit) =
        onEach { database ->
            // The others say it for their whole server.
            if (database.dialect != Postgres) return@onEach
            database.execute("CREATE TABLE people (id VARCHAR(9) PRIMARY KEY)")
            database.letWrite(false)
            val app = OrbelApp(config.copy(database = database.config))
            app.routes(
                routes {
                    get("/people") { handle { _: Call -> app.database.query("SELECT id FROM people") { it.text("id") } } }
                    post("/people") { handle { _: Call -> app.database.execute("INSERT INTO people (id) VALUES ('ada')") } }
                },
            )
            coroutineScope { repeat(4) { launch { app.database.transaction { delay(200.milliseconds) } } } }
            val api = app.build()
            test(TestClient(api)) { database.letWrite(true) }
            api.close()
        }

    @TestFactory
    fun `writes again after a write that a former primary refused`() =
        onceReadOnly { client, letWrite ->
            val refused = client.post("/people", "")
            letWrite()
            assertEquals(listOf(503, 200), listOf(refused, client.post("/people", "")).map { it.status })
            assertEquals("1", refused.headers["Retry-After"])
        }

    @TestFactory
    fun `says that the database only reads, and writes again once it can`() =
        onceReadOnly { client, letWrite ->
            val states = mutableListOf(client.get("/ready").text())
            // Another connection to the former primary, that the next check finds.
            assertEquals(200, client.get("/people").status)
            letWrite()
            repeat(2) {
                delay(1.seconds)
                states += client.get("/ready").text()
            }
            val readOnly = """{"data":{"status":"ok","database":"read_only"}}"""
            assertEquals(listOf(readOnly, readOnly, """{"data":{"status":"ok"}}"""), states)
            assertEquals(200, client.post("/people", "").status)
            assertEquals(List(2) { "the database changed its access" }, journal.messages(Level.WARN))
        }

    @TestFactory
    fun `answers a 409 when a constraint refuses a query of the project, or of a library that wraps its error`() =
        onEach { database ->
            assertEquals(listOf(200, 409), addedTwice(database) { it.execute(ADD_ADA) }.map { it.status })
            assertEquals(409, addedTwice(database) { it.lend { connection -> wrapped { connection.run(ADD_ADA) } } }.last().status)
            assertEquals(listOf("a constraint refused a query"), journal.messages(Level.INFO).distinct())
        }

    @TestFactory
    fun `keeps the message of a refusal that has the error of a constraint as its cause`() =
        onEach { database ->
            val answers = addedTwice(database) { refusing { it.execute(ADD_ADA) } }
            assertProblem(409, "Ada is here.", answers.last())
        }

    @Test
    fun `answers a 503 before WRITE_TIMEOUT, and cancels the handler`() =
        waiting {
            var isOver = false
            val slow = config.copy(server = ServerConfig(timeouts = Timeouts(write = 100.milliseconds)))
            val api =
                apiOf(slow) {
                    get("/slow") {
                        handle { _: Call ->
                            try {
                                delay(1.hours)
                            } finally {
                                isOver = true
                            }
                        }
                    }
                }
            val detail = "The API took too long to answer. Read what is stored before you send a change again."
            assertProblem(503, detail, TestClient(api).get("/v1/slow"))
            assertEquals(true, isOver)
            assertEquals("/v1/slow", journal.pathOf("no answer in time: WRITE_TIMEOUT"))
        }

    @Test
    fun `asks what it needs once for the requests of a second`() =
        waiting {
            val time = TestTimeSource()
            var asked = 0
            val readiness =
                Readiness(journal, time) {
                    asked += 1
                    delay(5.milliseconds)
                    check(asked == 1)
                }
            assertEquals(List(50) { true }, List(50) { async { readiness.isReady() } }.awaitAll())
            time += 1.seconds
            assertEquals(false to 2, readiness.isReady() to asked)
        }

    @Test
    fun `ends its check without the client that asked, and refuses one that cancels itself`() =
        waiting {
            var asked = 0
            val readiness =
                Readiness(journal) {
                    asked += 1
                    delay(50.milliseconds)
                    throw CancellationException("stopped")
                }
            val left = launch { readiness.isReady() }
            yield()
            left.cancel()
            assertEquals(false to 1, readiness.isReady() to asked)
            assertEquals(listOf("the API is not ready"), journal.messages(Level.ERROR))
        }

    @Test
    fun `is not ready when what it needs does not answer within 5 seconds`() =
        waiting {
            assertEquals(false, Readiness(journal) { awaitCancellation() }.isReady())
            assertContains(
                journal.lines
                    .single()
                    .fields["error"]
                    .toString(),
                "No answer within 5s.",
            )
        }

    @Test
    fun `removes what has expired in each place, even when one fails`() =
        waiting {
            val store = BrokenStore(IllegalStateException("a"))
            val app = OrbelApp(config.copy(database = emptyFile()))
            app.sessionStore(store)
            app.counter("without its table")
            val error = assertFailsWith<IllegalStateException> { app.build().prune() }
            assertEquals("a" to 1, error.message to store.prunes)
            assertContains(
                error.suppressed
                    .single()
                    .message
                    .orEmpty(),
                "counters",
            )
        }
}
