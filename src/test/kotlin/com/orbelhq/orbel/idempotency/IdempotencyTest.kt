package com.orbelhq.orbel.idempotency

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.CreatePost
import com.orbelhq.orbel.routing.Created
import com.orbelhq.orbel.routing.PostResponse
import com.orbelhq.orbel.routing.Users
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Hand
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.callOf
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val POST = """{"title": "One"}"""

class IdempotencyTest {
    private val journal = Journal()
    private var started = CompletableDeferred<Unit>()

    /** An API whose posts are counted in a table. */
    private suspend fun clientOf(database: Database): TestClient {
        database.execute("CREATE TABLE posts (id ${database.dialect.idType()}, title VARCHAR(50) NOT NULL)")
        Migration.apply(database)
        started = CompletableDeferred()
        val app = OrbelApp(Config(database = database.config, logger = journal))
        app.routes(routesOf(app))
        app.version(1, routesOf(app))
        return TestClient(app.build().also { it.open() })
    }

    private suspend fun Database.add(title: String) = insert("INSERT INTO posts (title) VALUES (?)", title)

    private suspend fun Database.posts() = query("SELECT COUNT(*) AS total FROM posts") { it.long("total") }.single()

    private fun routesOf(app: OrbelApp) =
        routes {
            post("/posts") {
                idempotent()
                handle { post: CreatePost -> Created(PostResponse(app.database.add(post.title), post.title), "/posts/1") }
            }
            post("/mine") {
                requireSession(Users)
                idempotent()
                handle { _: Call -> app.database.add("mine") }
            }
            post("/broken") {
                idempotent()
                handle { _: Call -> Response(502).also { app.database.add("broken") } }
            }
            post("/refused") {
                idempotent()
                handle { _: Call -> app.database.add("refused").also { throw HttpProblem(409, "No.") } }
            }
            post("/forever") {
                idempotent(30.seconds)
                handle { _: Call -> app.database.add("forever").also { if (started.complete(Unit)) awaitCancellation() } }
            }
        }

    @TestFactory
    fun `answers a request once, and again the same to who repeats it`() =
        onEach { database ->
            val client = clientOf(database)
            val first = client.post("/posts", POST, "Idempotency-Key" to "a1")
            val again = client.post("/posts", POST, "Idempotency-Key" to "\"a1\"")
            assertEquals(201 to null, first.status to first.headers["Idempotent-Replayed"])
            assertEquals(201 to "true", again.status to again.headers["Idempotent-Replayed"])
            assertEquals(first.text() to first.headers["Location"], again.text() to again.headers["Location"])
            assertEquals(1, database.posts())
            assertEquals(201, client.post("/posts", POST, "Idempotency-Key" to "a1", "Authorization" to "Bearer b").status)
            assertProblem(
                422,
                "This Idempotency-Key came with another request: send a new one.",
                client.post("/posts", """{"title": "Two"}""", "Idempotency-Key" to "a1"),
            )
            assertEquals(422, client.post("/posts?draft=1", POST, "Idempotency-Key" to "a1").status)
        }

    @TestFactory
    fun `knows a path however it is written`() =
        onEach { database ->
            val client = clientOf(database)
            val key = "Idempotency-Key" to "a1"
            val answers = listOf("/v1/posts", "/v1/posts/", "/v1/%70osts").map { client.post(it, POST, key) }
            val unprefixed = client.post("/posts", POST, key, "Accept-Version" to "1")
            assertEquals(List(4) { 201 }, (answers + unprefixed).map { it.status })
            assertEquals(1, database.posts())
        }

    @TestFactory
    fun `creates one order for twenty requests at once with the same key`() =
        onEach { database ->
            val client = clientOf(database)
            val answers =
                withContext(Dispatchers.Default) {
                    List(20) { async { client.post("/posts", POST, "Idempotency-Key" to "same") } }.awaitAll()
                }
            assertEquals(1, database.posts())
            assertEquals(1, answers.count { it.status == 201 && "Idempotent-Replayed" !in it.headers })
            assertEquals(emptySet(), answers.map { it.status }.toSet() - setOf(201, 409))
            // What is left of the lease of 60 seconds.
            val waits = answers.filter { it.status == 409 }.map { it.headers["Retry-After"]?.toInt() }
            assertEquals(emptySet(), waits.toSet() - (1..60))
        }

    @TestFactory
    fun `gives the key back after an error, whose changes are undone`() =
        onEach { database ->
            val client = clientOf(database)
            repeat(2) {
                assertEquals(502, client.post("/broken", "{}", "Idempotency-Key" to "a").status)
                assertEquals(409, client.post("/refused", "{}", "Idempotency-Key" to "b").status)
            }
            assertEquals(0, database.posts())
            val request = launch(Dispatchers.Default) { client.post("/forever", "{}", "Idempotency-Key" to "c") }
            started.await()
            val busy = client.post("/forever", "{}", "Idempotency-Key" to "c")
            assertEquals(409 to "30", busy.status to busy.headers["Retry-After"]?.replace("29", "30"))
            request.cancelAndJoin()
            assertEquals(200, client.post("/forever", "{}", "Idempotency-Key" to "c").status)
        }

    @Test
    fun `asks for a key, and keeps those of an account apart`() =
        waiting {
            Database(emptyFile()).use { database ->
                val client = clientOf(database)
                assertEquals(400, client.post("/posts", POST).status)
                assertEquals(400, client.post("/posts", POST, "Idempotency-Key" to "a b").status)
                val key = "Idempotency-Key" to "a"
                assertEquals("1", client.post("/mine", "{}", key, "X-User" to "7").text().filter(Char::isDigit))
                assertEquals("2", client.post("/mine", "{}", key, "X-User" to "8").text().filter(Char::isDigit))
                assertEquals("1", client.post("/mine", "{}", key, "X-User" to "7", "Authorization" to "x").text().filter(Char::isDigit))
            }
        }

    @Test
    fun `does not start without the table of its keys`() =
        waiting {
            val app = OrbelApp(Config(database = emptyFile(), logger = journal))
            app.version(1, routesOf(app))
            val error = assertFailsWith<IllegalStateException> { app.build().open() }
            assertEquals(
                "POST /v1/posts is idempotent and needs the table idempotency_keys: orbel make migration idempotency, then orbel migrate.",
                error.message,
            )
        }
}

private object Migration {
    suspend fun apply(database: Database) =
        database.transaction { keysTable(database.dialect).split(';').filter(String::isNotBlank).forEach { database.execute(it) } }
}

/** A clock that moves by a step each time it is read. */
private class Ticking(
    private val step: Duration,
) : Clock {
    private var time = Instant.fromEpochSeconds(0)

    override fun now(): Instant = time.also { time += step }
}

class IdempotencyKeysTest {
    private val journal = Journal()
    private val clock = Hand()

    private fun callOf(key: String) = callOf(Request("POST", "/a", Headers("Idempotency-Key" to key)))

    private fun test(work: suspend (Database, IdempotencyKeys) -> Unit) =
        waiting {
            Database(emptyFile()).use { database ->
                Migration.apply(database)
                work(database, IdempotencyKeys(lazyOf(database), Config(logger = journal), clock))
            }
        }

    @Test
    fun `forgets an answer at the end of its time`() =
        test { database, keys ->
            var count = 0

            suspend fun answer() = keys.once(callOf("a"), 60.seconds) { Response(200, body = "${++count}".encodeToByteArray()) }.text()
            assertEquals(listOf("1", "1"), listOf(answer(), answer()))
            clock.ahead = 25.hours
            assertEquals("2", answer())
            clock.ahead = 50.hours
            keys.prune()
            assertEquals(0, database.query("SELECT COUNT(*) AS total FROM idempotency_keys") { it.long("total") }.single())
        }

    @Test
    fun `keeps a key for its whole lease, whenever its second began`() =
        waiting {
            Database(emptyFile()).use { database ->
                Migration.apply(database)
                val keys = IdempotencyKeys(lazyOf(database), Config(logger = journal), Ticking(70.milliseconds))
                val answers = (1..20).map { keys.once(callOf("$it"), 1.seconds) { Response(200) }.status }
                assertEquals(List(20) { 200 }, answers)
            }
        }

    @Test
    fun `answers a 409 to the request whose key another one took back`() =
        test { database, keys ->
            val late =
                keys.once(callOf("a"), 1.seconds) {
                    database.execute("DELETE FROM idempotency_keys")
                    Response(200)
                }
            assertEquals(200, late.status)
            clock.ahead = 1.hours
            val expired = assertFailsWith<HttpProblem> { keys.once(callOf("b"), (-1).seconds) { Response(200) } }
            assertEquals(409 to "1", expired.kind.status to expired.headers["Retry-After"])
        }

    @Test
    fun `warns when the key cannot be given back`() =
        test { database, keys ->
            assertFailsWith<IllegalStateException> {
                keys.once(callOf("a"), 60.seconds) {
                    database.close()
                    error("no")
                }
            }
            assertEquals(listOf("an Idempotency-Key stays taken until the end of its lease"), journal.messages(Level.WARN))
            assertNull(journal.messages(Level.ERROR).firstOrNull())
        }
}
