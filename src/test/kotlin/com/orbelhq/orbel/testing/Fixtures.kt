package com.orbelhq.orbel.testing

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.OrbelApi
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.log.Logger
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.RouteList
import com.orbelhq.orbel.routing.Routes
import com.orbelhq.orbel.routing.routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration

/** A line of the log of a test. */
data class Line(
    val level: Level,
    val message: String,
    val fields: Map<String, Any?>,
)

/** Keeps the log of an API under test. */
class Journal : Logger {
    val lines = CopyOnWriteArrayList<Line>()

    override fun log(
        level: Level,
        message: String,
        fields: Map<String, Any?>,
    ) {
        lines += Line(level, message, fields)
    }

    fun messages(level: Level) = lines.filter { it.level == level }.map { it.message }

    fun pathOf(message: String) = lines.first { it.message == message }.fields["path"]
}

/** An API with these routes under `/v1`. */
fun apiOf(
    routes: Routes,
    config: Config = Config(logger = Journal()),
): OrbelApi = OrbelApp(config).apply { version(1, routes) }.build()

fun apiOf(
    config: Config = Config(logger = Journal()),
    declare: RouteList.() -> Unit,
): OrbelApi = apiOf(routes(declare), config)

fun clientOf(
    config: Config = Config(logger = Journal()),
    declare: RouteList.() -> Unit,
) = TestClient(apiOf(config, declare))

/** Runs a test that waits: JUnit wants a function without a result. */
fun waiting(test: suspend CoroutineScope.() -> Unit): Unit = runBlocking { test() }

fun assertProblem(
    status: Int,
    detail: String,
    response: Response,
) {
    assertEquals(
        status to detail,
        response.status to
            response
                .json()
                .at("detail")
                .toString()
                .trim('"')
                .replace("\\\"", "\""),
    )
    assertEquals("application/problem+json", response.headers["Content-Type"])
}

/** The detail of a problem. */
fun refusal(response: Response): String =
    response
        .json()
        .at("detail")
        .toString()
        .trim('"')

/** A request as a handler gets it. */
fun callOf(request: Request): Call = Call(Exchange(request, "127.0.0.1"), emptyMap(), null)

/** A clock that a test moves. */
class Hand : Clock {
    var ahead: Duration = Duration.ZERO

    override fun now() = Clock.System.now() + ahead
}
