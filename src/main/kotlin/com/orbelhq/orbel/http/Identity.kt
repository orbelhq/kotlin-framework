package com.orbelhq.orbel.http

import kotlin.reflect.KType

/** The prefix binds the cookie to this host, over HTTPS and on every path: no subdomain can set it. */
private const val COOKIE = "__Host-orbel_session"

private val bearer = Regex("""Bearer +(\S+)""", RegexOption.IGNORE_CASE)

/** Who sends a request. */
public interface Identity {
    /** What names the user for ever, such as an id. */
    public val account: String
}

/** Finds who sends a request, before its input is read. */
public interface Authenticator<out I : Identity> {
    /** The type that a handler takes to read the identity. */
    public val type: KType

    /** Throws a `401` for a request without valid credentials. */
    public suspend fun authenticate(request: Request): I
}

/** The token that a request sends, and how. */
public data class Credential(
    /** Empty when the request sends none. */
    val token: String,
    val isCookie: Boolean,
) {
    /** A token opens a session: no log shows it. */
    override fun toString(): String = "Credential(isCookie=$isCookie)"
}

/** The token of `Authorization: Bearer`, or else, when the API accepts it, the one of the session cookie. */
public fun credentialOf(
    headers: Headers,
    acceptsCookie: Boolean,
): Credential {
    val token = headers["Authorization"]?.let(bearer::matchEntire)?.groupValues?.get(1)
    val cookie = if (acceptsCookie) cookieToken(headers) else ""
    return if (token == null) Credential(cookie, isCookie = acceptsCookie) else Credential(token, isCookie = false)
}

private fun cookieToken(headers: Headers): String =
    headers
        .all("Cookie")
        .flatMap { it.split(';') }
        .map(String::trim)
        .find { it.startsWith("$COOKIE=") }
        ?.substringAfter('=')
        .orEmpty()

/** The `Set-Cookie` that gives a token to a browser for a number of seconds; with 0, the browser removes it. */
public fun sessionCookie(
    token: String,
    seconds: Long,
): String = "$COOKIE=$token; Path=/; Max-Age=$seconds; HttpOnly; Secure; SameSite=Lax"

/** Whether a request says who sends it: no shared cache keeps its answer. */
internal fun isPersonal(headers: Headers): Boolean = "Authorization" in headers || cookieToken(headers).isNotEmpty()
