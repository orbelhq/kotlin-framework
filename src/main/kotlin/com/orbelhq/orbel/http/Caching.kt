package com.orbelhq.orbel.http

import kotlin.time.Duration

private val defaults =
    Headers(
        "X-Content-Type-Options" to "nosniff",
        "Content-Security-Policy" to "default-src 'none'; frame-ancestors 'none'",
        "Referrer-Policy" to "no-referrer",
    )

private val versionPrefix = Regex("""/v\d+(/.*)?""")

/** Whether a path names its version: `/v1` or `/v2/users`. */
internal fun namesVersion(path: String): Boolean = versionPrefix.matches(path)

/**
 * The path that a request asks for, whose slash at the end counts for nothing. `Accept-Version: 1` stands for the
 * prefix `/v1` of a path that has none.
 */
public fun versionedPath(request: Request): String {
    val path = request.path.removeSuffix("/")
    val version = request.headers["Accept-Version"]?.removePrefix("v")?.toIntOrNull()
    return if (version == null || namesVersion(path)) path else "/v$version$path"
}

/** A response with the headers that every one has, except those that it already set. */
public fun withDefaults(
    exchange: Exchange,
    response: Response,
): Response {
    val request = exchange.request
    val always = defaults.with("Cache-Control", cacheControl(request, response)).with("X-Request-Id", exchange.id)
    val headers = always.with(response.headers)
    // Accept-Version chooses the version of a path that does not name it.
    return response.with(if (namesVersion(request.path)) headers else headers.adding("Vary", "Accept-Version"))
}

private fun cacheControl(
    request: Request,
    response: Response,
): String =
    when {
        givesSecret(response) -> "no-store"
        isPersonal(request.headers) -> "private, no-cache"
        else -> "no-cache"
    }

private fun givesSecret(response: Response): Boolean = response.status == 401 || "Set-Cookie" in response.headers

/** How long a client uses the `200` of a route without asking again. The handler decides when it says so itself. */
public fun withCache(
    request: Request,
    response: Response,
    lifetime: Duration,
): Response {
    val isKept = response.status == 200 && "Cache-Control" !in response.headers && !givesSecret(response)
    val scope = if (isPersonal(request.headers)) "private, " else ""
    return if (isKept) response.with("Cache-Control" to "${scope}max-age=${lifetime.inWholeSeconds}") else response
}

/**
 * The `304` of a client that already holds the resource of a `200`, or this response. What a cache keeps of the `200`
 * comes with it, without the type of a body (RFC 9110 §15.4.5).
 */
public fun revalidated(
    request: Request,
    response: Response,
): Response {
    val tag = response.headers["ETag"]
    val isHeld = tag != null && request.isRead && matchesWeakly(request.headers["If-None-Match"], tag)
    return if (isHeld && response.status == 200) Response(304, response.headers.without("Content-Type")) else response
}
