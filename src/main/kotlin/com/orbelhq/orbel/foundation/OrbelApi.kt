package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Access
import com.orbelhq.orbel.database.Weight
import com.orbelhq.orbel.database.shareOfTheRows
import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.compressed
import com.orbelhq.orbel.http.isBodiless
import com.orbelhq.orbel.http.jsonResponse
import com.orbelhq.orbel.http.withDefaults
import com.orbelhq.orbel.routing.Around
import com.orbelhq.orbel.routing.Router
import com.orbelhq.orbel.routing.describe
import com.orbelhq.orbel.routing.openApiOf
import com.orbelhq.orbel.routing.unrouted
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What an API needs besides its routes, and what it does as it starts and stops. */
internal class Lifecycle(
    private val storage: Storage,
    /** A route whose answers the database keeps. */
    private val idempotent: String?,
    private val checks: List<suspend () -> Unit>,
) {
    val config: Config = storage.config
    val access: Access? get() = storage.access

    /** Throws when something that the API needs does not answer. */
    suspend fun open() {
        storage.open(idempotent)
        checks.forEach { it() }
    }

    /** Deletes what has expired. */
    suspend fun prune(): Unit = storage.prune(idempotent)

    suspend fun close(): Unit = storage.close()
}

/** What answers the requests: the routes, inside the middlewares of the application, and their errors. */
internal class Pipeline(
    val router: Router,
    val around: Around,
    val failures: Failures,
)

/**
 * An API whose declaration was checked. Nothing changes it any more: it answers requests, with a [Server] or without
 * one in a test.
 */
public class OrbelApi internal constructor(
    private val pipeline: Pipeline,
    private val lifecycle: Lifecycle,
    /** The entries of the domains that are not served, as their version is not open: `users.userRoutesV2`. */
    public val pending: List<String>,
) {
    public val config: Config = lifecycle.config
    private val rows = shareOfTheRows()

    /** A server whose memory is full still answers those who ask for it. */
    private val readiness = Readiness(config.logger) { withContext(Weight.unbounded()) { lifecycle.open() } }

    /** What the framework answers itself, before the middlewares: a load balancer is never throttled. */
    private val entryPoints: Map<String, suspend (Exchange) -> Response> =
        buildMap {
            put(HEALTH) { healthy() }
            put(READY, ::ready)
            if (config.debug) put(OPENAPI) { uncached(openApi().toString()) }
        }

    /** The routes for a person, one a line: `GET /v1/users`. */
    public val routes: String = pipeline.router.toString()

    /** The routes for a program, each with the JSON Schema of what it takes. */
    public fun describeRoutes(): JsonArray = describe(pipeline.router)

    /** Answers a request that the IP address `peer` sent. An error is a response too. */
    public suspend fun answer(
        request: Request,
        peer: String = "127.0.0.1",
    ): Response {
        val weight = weigh()
        return try {
            answer(request, peer, weight)
        } finally {
            weight.free()
        }
    }

    /** What a request holds of the memory, which its caller frees. */
    internal fun weigh(): Weight = Weight(rows)

    internal suspend fun answer(
        request: Request,
        peer: String,
        weight: Weight,
    ): Response {
        val address = config.server.trustedProxies.clientAddress(peer, request.headers["X-Forwarded-For"])
        val exchange = Exchange(request, address)
        return withContext(exchange.logContext + weight) { logged(exchange) }
    }

    private suspend fun logged(exchange: Exchange): Response {
        val request = exchange.request
        val started = TimeSource.Monotonic.markNow()
        val response = compressed(request, pipeline.failures.recover(exchange) { enterInTime(exchange) })
        val fields =
            mapOf(
                "method" to request.method,
                "path" to request.path,
                "status" to response.status,
                "milliseconds" to started.elapsedNow().inWholeMilliseconds,
            )
        config.logger.log(config.accessLevel, "request", fields)
        val whole = withDefaults(exchange, response)
        return if (request.method == "HEAD") withoutBody(whole) else whole
    }

    /** Answers before `WRITE_TIMEOUT` cuts the connection: a client that reads nothing cannot tell what happened. */
    private suspend fun enterInTime(exchange: Exchange): Response {
        val write = config.server.timeouts.write
        val response = withTimeoutOrNull(write - minOf(margin, write / 4)) { enter(exchange) }
        if (response == null) config.logger.warn("no answer in time: WRITE_TIMEOUT", "path" to exchange.request.path)
        return response ?: throw HttpProblem(503, TOO_LATE)
    }

    private suspend fun enter(exchange: Exchange): Response {
        val entry = entryPoints[exchange.request.path.removeSuffix("/")]
        return when {
            entry == null -> pipeline.around.answer(exchange) { pipeline.router.answer(exchange) }
            exchange.request.isRead -> entry(exchange)
            else -> unrouted(exchange.request, setOf(Method.GET))
        }
    }

    /**
     * A load balancer sends requests to an instance only while what it needs answers. A database that only reads still
     * serves the reads: the body says it, and the writes get `503`.
     */
    private suspend fun ready(exchange: Exchange): Response =
        if (readiness.isReady()) {
            healthy(lifecycle.access)
        } else {
            pipeline.failures.answer(exchange, HttpProblem(503, "What the API needs does not answer."))
        }

    /** The OpenAPI 3.1 document of the routes. */
    public fun openApi(): JsonObject = openApiOf(pipeline.router, config.name, config.version)

    /**
     * Throws when the database does not answer, has no table for the keys of the idempotent routes, or when one of
     * `app.checks` throws. A server that starts then stops at once.
     */
    public suspend fun open(): Unit = lifecycle.open()

    /** Deletes what has expired and that nothing reads again. The server does it every hour. */
    public suspend fun prune(): Unit = lifecycle.prune()

    /** Closes the database, once the last request is answered. */
    public suspend fun close(): Unit = lifecycle.close()

    internal companion object {
        const val HEALTH = "/health"
        const val READY = "/ready"
        const val OPENAPI = "/openapi.json"

        /** The paths that Orbel answers itself, now or in a next version. */
        val reserved: Set<String> = setOf(HEALTH, READY, OPENAPI, "/docs", "/mcp")
    }
}

/** The time to send the answer of a request that took too long. */
private val margin = 2.seconds

private const val TOO_LATE = "The API took too long to answer. Read what is stored before you send a change again."

private fun healthy(access: Access? = null): Response {
    val database = if (access == Access.READ_ONLY) ""","database":"${access.text}"""" else ""
    return uncached("""{"data":{"status":"ok"$database}}""")
}

private fun uncached(json: String): Response = jsonResponse(200, json).with("Cache-Control" to "no-store")

/** The `HEAD` of a resource says the size of its `GET` (RFC 9110 §9.3.2), unless its status has no body. */
private fun withoutBody(response: Response): Response {
    if (isBodiless(response.status)) return response
    return Response(response.status, response.headers.with("Content-Length", "${response.body.size}"))
}
