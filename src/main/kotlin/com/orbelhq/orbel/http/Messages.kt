package com.orbelhq.orbel.http

/** The methods that a route answers. `HEAD` runs the `GET` route, and `OPTIONS` answers by itself. */
public enum class Method {
    GET,
    POST,
    PUT,
    PATCH,
    DELETE,
}

/** The body of a request, that nothing reads before a route asks for it. */
public fun interface RequestBody {
    /** The bytes of the body, up to `limit`: throws the `413` of a larger one. */
    public suspend fun read(limit: Int): ByteArray
}

/** The body of a request that has none. */
internal val emptyRequestBody = RequestBody { ByteArray(0) }

/** A request, as its client sent it. */
public data class Request(
    /** `GET`, `HEAD`, or any other word: a client may send one that no route has. */
    val method: String,
    /** The path and the query: `/v1/users?page=2`. */
    val target: String,
    val headers: Headers = Headers(),
    val body: RequestBody = emptyRequestBody,
) {
    /** The path without its query, as the client wrote it. */
    public val path: String = target.substringBefore('?')

    /** What follows the `?`, empty without one. */
    public val query: String = target.substringAfter('?', "")

    /** Whether the request only asks to read. */
    public val isRead: Boolean = method == "GET" || method == "HEAD"
}

/** A response, whole: its body is in memory. */
public class Response(
    public val status: Int,
    public val headers: Headers = Headers(),
    public val body: ByteArray = ByteArray(0),
) {
    init {
        require(status in 200..599) { "$status is no status of a response." }
        require(body.isEmpty() || !isBodiless(status)) { "HTTP sends a $status without a body." }
    }

    /** This response with these headers in place of those that have the same names. */
    public fun with(vararg headers: Pair<String, String>): Response = with(this.headers.with(Headers(*headers)))

    public fun with(headers: Headers): Response = Response(status, headers, body)

    /** The body as a text. */
    public fun text(): String = body.decodeToString()
}

/** Whether HTTP sends a status without a body (RFC 9110 §15.3.5, §15.4.5). */
internal fun isBodiless(status: Int): Boolean = status == 204 || status == 205 || status == 304

/** The document of a success, as JSON. */
public fun jsonResponse(
    status: Int,
    json: String,
    headers: Headers = Headers(),
): Response = Response(status, Headers("Content-Type" to "application/json").with(headers), json.encodeToByteArray())

/** The `413` of a body larger than what its route reads. */
internal fun tooLarge(limit: Int) = HttpProblem(413, "The request body is larger than $limit bytes.")

/** The same request, whose body may be read twice: for the route, and for what an `Idempotency-Key` stands for. */
internal fun rereadable(request: Request): Request {
    var held: ByteArray? = null
    val body =
        RequestBody { limit ->
            val bytes = held ?: request.body.read(limit).also { held = it }
            if (bytes.size > limit) throw tooLarge(limit)
            bytes
        }
    return request.copy(body = body)
}
