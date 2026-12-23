package com.orbelhq.orbel.cors

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Next
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response

private const val EXPOSED =
    "Location, ETag, Link, Deprecation, Sunset, Retry-After, RateLimit, RateLimit-Policy, X-Request-Id, Idempotent-Replayed"

/** Lets browsers call the API from other origins: `app.use(cors("https://app.example.com"))`, or `*` alone for any. */
public fun cors(
    vararg origins: String,
    /** Lets the pages of these origins send cookies. Refused with `*`: any site could then act for the user. */
    credentials: Boolean = false,
): Middleware {
    require(!credentials || "*" !in origins) { "cors: name each origin that may send cookies, never \"*\"." }
    return Cors(origins.toSet(), credentials)
}

/** The answer of the API to each origin, the same for every request. */
private class Cors(
    private val origins: Set<String>,
    credentials: Boolean,
) : Middleware {
    private val isOpen = "*" in origins
    private val shared =
        Headers("Access-Control-Expose-Headers" to EXPOSED)
            .with(if (credentials) Headers("Access-Control-Allow-Credentials" to "true") else Headers())

    override suspend fun answer(
        exchange: Exchange,
        next: Next,
    ): Response {
        val request = exchange.request
        val allowed = allowed(request.headers["Origin"])
        val response = if (allowed != null && isPreflight(request)) preflight(request) else next()
        val varied = varied(response.headers)
        return response.with(allowed?.let { varied.with(shared).with("Access-Control-Allow-Origin", it) } ?: varied)
    }

    private fun allowed(origin: String?): String? = if (isOpen) "*" else origin?.takeIf { it in origins }

    /** With a list, a cache keeps one response per origin, the refused ones too. */
    private fun varied(headers: Headers): Headers = if (isOpen) headers else headers.adding("Vary", "Origin")
}

private fun isPreflight(request: Request): Boolean =
    request.method == "OPTIONS" && "Origin" in request.headers && "Access-Control-Request-Method" in request.headers

/** What an allowed preflight answers. The browser keeps it for 10 minutes. */
private fun preflight(request: Request): Response {
    val asked = request.headers["Access-Control-Request-Headers"]
    val headers =
        Headers(
            "Access-Control-Allow-Methods" to request.headers["Access-Control-Request-Method"].orEmpty(),
            "Access-Control-Max-Age" to "600",
            "Vary" to "Access-Control-Request-Method, Access-Control-Request-Headers",
        )
    return Response(204, if (asked == null) headers else headers.with("Access-Control-Allow-Headers", asked))
}
