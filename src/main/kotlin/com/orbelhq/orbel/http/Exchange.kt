package com.orbelhq.orbel.http

import com.orbelhq.orbel.log.LogContext
import java.util.UUID

private val safeId = Regex("""[\w.-]{1,64}""")

/**
 * A version, a trace of 16 bytes, a parent of 8 and the flags. The version is not `ff`, no id is all zeros, and only a
 * version after `00` may add something at the end.
 */
private val traceParent = Regex("""(?!ff|00-.{53})[\da-f]{2}-(?!0{32})([\da-f]{32})-(?!0{16})[\da-f]{16}-[\da-f]{2}(-.*)?""")

/** A request on its way through the API, with what the API knows of it. */
public class Exchange(
    received: Request,
    /** The IP address of the client, behind the trusted proxies. */
    public val address: String,
) {
    /** The request, whose body several parts of the API may read. */
    public val request: Request = rereadable(received)

    /** The `X-Request-Id` of the response and of the log: that of the client when it is safe there, or a new one. */
    public val id: String = request.headers["X-Request-Id"]?.takeIf(safeId::matches) ?: UUID.randomUUID().toString()

    /** The trace that the request belongs to, when its `traceparent` names one (W3C Trace Context). */
    public val trace: String? =
        request.headers["traceparent"]
            ?.let(traceParent::matchEntire)
            ?.groupValues
            ?.get(1)

    /** What every line of the log of the request carries. */
    public val logContext: LogContext =
        LogContext(listOfNotNull("request_id" to id, trace?.let { "trace_id" to it }).toMap())
}

/** Answers what follows a middleware: the next one, or the route. An error is a response already. */
public typealias Next = suspend () -> Response

/** Runs around the routes: answers by itself, or changes the response of `next()`. */
public fun interface Middleware {
    public suspend fun answer(
        exchange: Exchange,
        next: Next,
    ): Response
}
