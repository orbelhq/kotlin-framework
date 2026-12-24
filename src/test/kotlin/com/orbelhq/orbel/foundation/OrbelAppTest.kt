package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.config.TrustedProxies
import com.orbelhq.orbel.domain.MissingRow
import com.orbelhq.orbel.domain.Refusal
import com.orbelhq.orbel.domain.TakenValue
import com.orbelhq.orbel.domain.WriteConflict
import com.orbelhq.orbel.http.Deprecation
import com.orbelhq.orbel.http.PreconditionFailed
import com.orbelhq.orbel.http.ProblemType
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.DraftResponse
import com.orbelhq.orbel.routing.Routes
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.json
import com.orbelhq.orbel.testing.waiting
import com.orbelhq.orbel.throttle.throttle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

sealed class OrderError(
    message: String,
) : Exception(message)

class OrderNotFound : OrderError("No order has this id.")

class OrderClosed : OrderError("The order is closed.")

/** What a handler that fails returns, for the compiler. */
private fun raise(error: Throwable): String = throw error

class OrbelAppTest {
    private val journal = Journal()
    private val config = Config(logger = journal)

    private fun failing(error: () -> Throwable): Routes = routes { get("/fail") { handle { _: Call -> raise(error()) } } }

    private suspend fun answerTo(
        config: Config = this.config,
        error: () -> Throwable,
    ): Response {
        val app = OrbelApp(config)
        app.routes(failing(error))
        app.problems<OrderError> {
            when (it) {
                is OrderNotFound -> ProblemType(404)
                is OrderClosed -> ProblemType(409, "Closed", "https://example.com/closed")
            }
        }
        app.problems<PreconditionFailed> { ProblemType(412, type = "https://example.com/stale") }
        return TestClient(app.build()).get("/fail")
    }

    @Test
    fun `answers the errors of a domain as the project says`() =
        waiting {
            assertProblem(404, "No order has this id.", answerTo { OrderNotFound() })
            val closed = answerTo { OrderClosed() }.json()
            assertEquals("\"Closed\"" to "\"https://example.com/closed\"", closed.at("title").toString() to closed.at("type").toString())
            assertEquals("\"https://example.com/stale\"", answerTo { PreconditionFailed() }.json().at("type").toString())
            assertEquals(emptyList(), journal.messages(Level.ERROR))
        }

    @Test
    fun `answers the refusals of a rule and of the storage`() =
        waiting {
            assertProblem(409, "It is paid.", answerTo { Refusal("It is paid.") })
            assertProblem(404, "Nothing in users has the id 7.", answerTo { MissingRow("users", 7) })
            assertEquals(409, answerTo { WriteConflict(IllegalStateException("unique")) }.status)
            assertEquals("[\"The email field is already taken.\"]", answerTo { TakenValue("email") }.json().at("errors.email").toString())
        }

    @Test
    fun `hides an internal error, and logs it with the request`() =
        waiting {
            val hidden = answerTo { IllegalStateException("password=secret") }
            assertEquals(500, hidden.status)
            assertFalse("secret" in hidden.text())
            val line = journal.lines.single { it.level == Level.ERROR }
            assertEquals("GET" to "/fail", line.fields["method"] to line.fields["path"])
            val shown = answerTo(config.copy(debug = true)) { NotImplementedError("later") }
            assertProblem(500, "later", shown)
            assertProblem(500, "java.lang.Error", answerTo(config.copy(debug = true)) { Error() })
        }

    @Test
    fun `answers a timeout of the handler, which cancels nothing of the request`() =
        waiting {
            val late = routes { get("/late") { handle { _: Call -> withTimeout(5.milliseconds) { delay(1.hours) } } } }
            assertEquals(500, TestClient(apiOf(late, config)).get("/v1/late").status)
            assertEquals(1, journal.messages(Level.ERROR).size)
        }

    @Test
    fun `lets a client that leaves cancel the handler`() =
        waiting {
            val started = CompletableDeferred<Unit>()
            val api =
                apiOf(config) {
                    get("/forever") {
                        handle { _: Call ->
                            started.complete(Unit)
                            delay(1.hours)
                        }
                    }
                }
            val request = launch { TestClient(api).get("/v1/forever") }
            started.await()
            request.cancelAndJoin()
            assertEquals(true to emptyList(), request.isCancelled to journal.messages(Level.ERROR))
        }

    private fun wronglyDeclared(): OrbelApp {
        val app = OrbelApp(config)
        app.version(0)
        app.version(1, failing { Error() })
        app.version(1)
        app.deprecate(2, Deprecation(Instant.DISTANT_PAST))
        app.routes(routes { get("/health") { handle { _: Call -> "ok" } } })
        app.problems<RuntimeException> { ProblemType(400) }
        app.problems<OrderError> { ProblemType(400) }
        app.problems<OrderError> { ProblemType(400) }
        app.problems<OrderNotFound> { ProblemType(404) }
        return app
    }

    @Test
    fun `names everything that is wrong at once`() {
        val app = wronglyDeclared()
        assertEquals(
            listOf(
                "app.version: a version is a whole number from 1, not 0.",
                "app.version: the version 1 is declared twice.",
                "app.deprecate: the version 2 is not declared before.",
                "app.routes: Orbel answers /health itself.",
                "app.problems: RuntimeException is too broad, name the errors of a domain.",
                "app.problems: OrderError is declared twice.",
                "app.problems: OrderNotFound and OrderError answer the same errors.",
            ),
            assertFailsWith<WrongApp> { app.build() }.mistakes,
        )
    }

    @Test
    fun `announces the end of a version, the errors included`() =
        waiting {
            val app = OrbelApp(config)
            app.version(1, failing { OrderNotFound() })
            app.version(2, failing { OrderNotFound() })
            app.deprecate(1, Deprecation(Instant.parse("2026-12-20T00:00:00Z")))
            val client = TestClient(app.build())
            assertEquals("@1797724800", client.get("/v1/fail").headers["Deprecation"])
            assertFalse("Deprecation" in client.get("/v2/fail").headers)
            assertEquals("GET /v1/fail\nGET /v2/fail", app.build().routes)
        }

    @Test
    fun `is ready while what it needs answers`() =
        waiting {
            var error: Exception? = null
            val app = OrbelApp(config)
            app.checks { error?.let { throw it } }
            app.use({ _, _ -> Response(204) })
            val client = TestClient(app.build())
            assertEquals("""{"data":{"status":"ok"}}""", client.get("/ready").text())
            error = IllegalStateException("queue")
            assertProblem(503, "What the API needs does not answer.", client.get("/ready"))
            assertEquals(listOf("the API is not ready"), journal.messages(Level.ERROR))
            assertEquals(200, client.get("/health/").status)
            assertEquals(204, client.get("/anything").status)
            error = CancellationException("stopped")
            assertEquals(500, client.get("/ready").status)
        }

    @Test
    fun `logs each request with its id, and the address of its client`() =
        waiting {
            val proxied = config.copy(server = ServerConfig(trustedProxies = TrustedProxies(listOf("127.0.0.1"))), accessLevel = Level.INFO)
            val app = OrbelApp(proxied)
            app.routes(routes { get("/me") { handle { call: Call -> call.exchange.address } } })
            val response = TestClient(app.build()).get("/me", "X-Forwarded-For" to "1.1.1.1", "X-Request-Id" to "a1")
            assertEquals("""{"data":"1.1.1.1"}""" to "a1", response.text() to response.headers["X-Request-Id"])
            assertEquals("nosniff", response.headers["X-Content-Type-Options"])
            val line = journal.lines.single()
            assertEquals(listOf<Any?>("GET", "/me", 200), listOf("method", "path", "status").map(line.fields::get))
        }

    @Test
    fun `opens, prunes and closes what it holds`() =
        waiting {
            val api = OrbelApp(config).build()
            api.open()
            api.prune()
            api.close()
        }

    @Test
    fun `answers a 503 when the counter of a limit fails, and logs why`() =
        waiting {
            val journal = Journal()
            val app = OrbelApp(Config(logger = journal))
            app.use(throttle(5, 1.minutes) { _, _ -> error("The store is down.") })
            app.version(1, routes { get("/hello") { handle { _: Call -> "hello" } } })
            assertProblem(503, "The API is busy. Try again in a moment.", TestClient(app.build()).get("/v1/hello"))
            assertEquals(listOf("internal error"), journal.messages(Level.ERROR))
        }

    @Test
    fun `answers a 503 when the database is busy, or when its connection breaks`() =
        waiting {
            val app = OrbelApp(config.copy(database = DatabaseConfig("postgres://localhost:1/none")))
            app.table<DraftResponse, Long>("drafts")
            app.routes(
                routes {
                    get("/busy") { handle { _: Call -> raise(SQLException("no", "53300")) } }
                    get("/lost") { handle { _: Call -> raise(IllegalStateException(SQLException("no", "08006"))) } }
                },
            )
            val api = app.build()
            val busy = TestClient(api).get("/busy")
            assertProblem(503, "The API is busy. Try again in a moment.", busy)
            assertEquals("1", busy.headers["Retry-After"])
            val detail = "The API lost its connection to the data. Read what is stored before you send a change again."
            assertProblem(503, detail, TestClient(api).get("/lost"))
            assertProblem(503, "What the API needs does not answer.", TestClient(api).get("/ready"))
            api.close()
        }
}
