package com.orbelhq.orbel.session

import com.orbelhq.orbel.codec.randomToken
import com.orbelhq.orbel.codec.sha256Hex
import com.orbelhq.orbel.config.SessionConfig
import com.orbelhq.orbel.http.Authenticator
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.credentialOf
import com.orbelhq.orbel.http.sessionCookie
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import kotlin.reflect.KType
import kotlin.time.Duration.Companion.days

private const val TOKEN_BYTES = 32

/** The longest life of a session, that of a cookie in a browser. */
private val longest = 400.days

/**
 * A mark outlives every session that it ended, with a day for the clocks of the servers and the requests in flight. It
 * does not follow the lifetime, which a deployment may lower.
 */
private val markLifetime = longest + 1.days

private const val WRONG_TOKEN = "The token is invalid or expired."

/** What the store keeps of a session. */
@Serializable
private data class Stored<T>(
    val account: String,
    /** The mark of the account when the session started: `endAll` gives the account another one. */
    val mark: String?,
    val values: T,
)

/** What a session holds: how it is written, and the type that a handler takes, `Session<Account>`. */
public class SessionType<T>(
    internal val values: KSerializer<T>,
    internal val session: KType,
)

/**
 * The sessions of an API: `app.sessions<Account>()`, with the class of what a session holds. Only the hash of each token
 * is stored, so a copy of the store opens no session. A route asks for one with `requireSession(sessions)`.
 */
public class Sessions<T>(
    held: SessionType<T>,
    private val store: SessionStore,
    private val config: SessionConfig,
) : Authenticator<Session<T>> {
    override val type: KType = held.session
    private val stored = Stored.serializer(held.values)
    private val lifetime = minOf(config.lifetime, longest)

    /**
     * Starts a session of an account, that names the user for ever, such as an id. Give its token to the client, or its
     * cookie to a browser.
     */
    public suspend fun start(
        account: String,
        values: T,
    ): Session<T> = open(Stored(account, store.read(markOf(account)), values))

    /** The session of a token, `null` when it is wrong or expired, or `endAll` ended it. */
    public suspend fun find(token: String): Session<T>? = read(token)?.let { Session(token, it.account, it.values) }

    /**
     * Ends every session of an account, for example when its password changes: then `start` a new one for the client that
     * changed it.
     */
    public suspend fun endAll(account: String): Unit = store.write(markOf(account), randomToken(TOKEN_BYTES), markLifetime)

    /** Ends a session: its token stops working. One that has already ended is no error. */
    public suspend fun end(session: Session<T>) {
        store.delete(keyOf(session.token))
    }

    /**
     * Gives a session a new token, with the same values: do it when its rights change. The old token stops working, and
     * the other sessions of the account go on. Throws a `401` when the session has ended meanwhile, so that a token gives
     * one other at most. A client that leaves changes nothing of it.
     */
    public suspend fun rotate(session: Session<T>): Session<T> =
        withContext(NonCancellable) {
            val current = read(session.token) ?: throw unauthorized(session.token)
            // The new one is stored first: a store that fails between the two signs nobody out.
            val next = open(current)
            if (!store.delete(keyOf(session.token))) {
                end(next)
                throw unauthorized(session.token)
            }
            next
        }

    /** The `Set-Cookie` header that gives the session to a browser, for an API with `SESSION_COOKIE=true`. */
    public fun cookie(session: Session<T>): String = sessionCookie(session.token, lifetime.inWholeSeconds)

    /** The `Set-Cookie` header that removes the session from a browser, when it signs out. */
    public fun expiredCookie(): String = sessionCookie("", 0)

    /**
     * The session of a request. Throws a `401` without a valid token, and a `403` for the cookie without its
     * `X-CSRF-Token` on a request that changes something.
     */
    override suspend fun authenticate(request: Request): Session<T> {
        val credential = credentialOf(request.headers, config.cookie)
        val session = find(credential.token) ?: throw unauthorized(credential.token)
        if (credential.isCookie && !request.isRead) checkCsrf(request, session)
        return session
    }

    private suspend fun open(values: Stored<T>): Session<T> {
        val token = randomToken(TOKEN_BYTES)
        store.write(keyOf(token), Json.encodeToString(stored, values), lifetime)
        return Session(token, values.account, values.values)
    }

    private suspend fun read(token: String): Stored<T>? {
        val found = store.read(keyOf(token))?.let(::decode) ?: return null
        // An account without a mark has ended no session that could go on: its mark outlives them.
        val mark = store.read(markOf(found.account))
        return found.takeIf { mark == null || mark == it.mark }
    }

    /** Another version of the API may have stored other values. */
    private fun decode(text: String): Stored<T>? =
        try {
            Json.decodeFromString(stored, text)
        } catch (_: SerializationException) {
            null
        }
}

private fun keyOf(token: String): String = "session.${sha256Hex(token)}"

private fun markOf(account: String): String = "account.${sha256Hex(account)}"

/** A request without a token learns the scheme only, one with a wrong token why it is refused (RFC 6750 §3). */
private fun unauthorized(token: String): HttpProblem {
    val isAbsent = token.isEmpty()
    val challenge = if (isAbsent) "Bearer" else "Bearer error=\"invalid_token\", error_description=\"$WRONG_TOKEN\""
    return HttpProblem(401, if (isAbsent) "A bearer token is required." else WRONG_TOKEN, "WWW-Authenticate" to challenge)
}

/** A browser sends the cookie by itself, even for the page of another site: only a page of the client knows the token. */
private fun checkCsrf(
    request: Request,
    session: Session<*>,
) {
    val given = request.headers["X-CSRF-Token"].orEmpty().encodeToByteArray()
    if (!MessageDigest.isEqual(session.csrfToken.encodeToByteArray(), given)) {
        throw HttpProblem(403, "The X-CSRF-Token header is missing or does not match the session.")
    }
}
