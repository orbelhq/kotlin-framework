package com.orbelhq.orbel.throttle

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.foundation.WrongApp
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Hand
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.onEach
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

private suspend fun createCounters(database: Database) {
    database.execute("CREATE TABLE counters (id VARCHAR(64) PRIMARY KEY, hits BIGINT NOT NULL, expires_at BIGINT NOT NULL)")
    database.execute("CREATE INDEX counters_expires_at ON counters (expires_at)")
}

class DatabaseCounterTest {
    private val until = Clock.System.now().epochSeconds + 60

    @TestFactory
    fun `counts together the requests that several instances get at once`() =
        onEach { database ->
            createCounters(database)
            Database(database.config).use { other ->
                val counters = listOf(database, other).map { DatabaseCounter(it, "api") }
                val counts = withContext(Dispatchers.Default) { List(100) { async { counters[it % 2].hit("a", until) } }.awaitAll() }
                assertEquals((1..100).toList(), counts.sorted())
            }
        }

    @TestFactory
    fun `lets many clients come at once`() =
        onEach { database ->
            createCounters(database)
            val counter = DatabaseCounter(database, "api")
            val counts = withContext(Dispatchers.Default) { List(300) { async { counter.hit("${it % 100}", until) } }.awaitAll() }
            assertEquals(listOf(100, 100, 100), (1..3).map { hits -> counts.count { it == hits } })
        }

    @TestFactory
    fun `keeps apart two limits, two clients and two windows, and removes those that ended`() =
        onEach { database ->
            createCounters(database)
            val clock = Hand()
            val counter = DatabaseCounter(database, "api", clock)
            val counts = listOf(counter.hit("a", until), counter.hit("b", until), counter.hit("a", until + 60))
            assertEquals(listOf(1, 1, 1, 1), counts + DatabaseCounter(database, "sign-in").hit("a", until))
            counter.prune()
            assertEquals(2, counter.hit("a", until))
            clock.ahead = 1.hours
            counter.prune()
            assertEquals(1, counter.hit("a", until))
        }

    @TestFactory
    fun `limits the clients of an API, which does not start without the table`() =
        onEach { database ->
            val app = OrbelApp(Config(logger = Journal(), database = database.config))
            app.use(throttle(1, 1.hours, app.counter("api")))
            app.routes(routes { get("/hello") { handle { _: Call -> "hello" } } })
            val api = app.build()
            assertContains(assertFailsWith<IllegalStateException> { api.open() }.message.orEmpty(), "needs the table counters")
            createCounters(database)
            api.open()
            assertEquals(listOf(200, 429), List(2) { TestClient(api).get("/hello").status })
            api.prune()
            app.counter("api")
            assertEquals(listOf("app.counter: api is declared twice."), assertFailsWith<WrongApp> { app.build() }.mistakes)
            api.close()
        }
}
