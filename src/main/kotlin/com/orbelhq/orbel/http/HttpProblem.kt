package com.orbelhq.orbel.http

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The reason phrases of RFC 9110 and RFC 6585 for the errors. */
private val titles =
    mapOf(
        400 to "Bad Request",
        401 to "Unauthorized",
        402 to "Payment Required",
        403 to "Forbidden",
        404 to "Not Found",
        405 to "Method Not Allowed",
        406 to "Not Acceptable",
        408 to "Request Timeout",
        409 to "Conflict",
        410 to "Gone",
        411 to "Length Required",
        412 to "Precondition Failed",
        413 to "Content Too Large",
        414 to "URI Too Long",
        415 to "Unsupported Media Type",
        416 to "Range Not Satisfiable",
        417 to "Expectation Failed",
        421 to "Misdirected Request",
        422 to "Unprocessable Content",
        423 to "Locked",
        424 to "Failed Dependency",
        425 to "Too Early",
        426 to "Upgrade Required",
        428 to "Precondition Required",
        429 to "Too Many Requests",
        431 to "Request Header Fields Too Large",
        451 to "Unavailable For Legal Reasons",
        500 to "Internal Server Error",
        501 to "Not Implemented",
        502 to "Bad Gateway",
        503 to "Service Unavailable",
        504 to "Gateway Timeout",
    )

/** What names a problem, apart from the occurrence that a client reads (RFC 9457). */
public data class ProblemType(
    val status: Int,
    /** What the problem is, in a few words: the reason phrase of the status by default. */
    val title: String = titles[status] ?: "Error",
    /** The URI that names the problem: `https://example.com/problems/order-closed`. */
    val type: String = "about:blank",
) {
    init {
        require(status in 400..599) { "A problem has a status from 400 to 599, not $status." }
    }
}

/** An error that the client may read: `throw HttpProblem(409, "The order is already paid.")`. */
public open class HttpProblem(
    public val kind: ProblemType,
    /** What happened this time, for the client. */
    public val detail: String,
    /** Headers of the response, such as `Retry-After`. */
    public val headers: Headers = Headers(),
) : RuntimeException(detail) {
    public constructor(status: Int, detail: String, vararg headers: Pair<String, String>) :
        this(ProblemType(status), detail, Headers(*headers))

    init {
        require(kind.status != 401 || "WWW-Authenticate" in headers) { "A 401 names its challenge in WWW-Authenticate." }
        require(kind.status != 405 || "Allow" in headers) { "A 405 names the methods of its path in Allow." }
    }

    /** Members added to the document, which never replace the standard ones. */
    public open val extensions: Map<String, JsonElement> = emptyMap()
}

/** The `422` of an input, with the sentences of each field. */
public class InvalidInput(
    public val errors: Map<String, List<String>>,
) : HttpProblem(422, "The request is invalid.") {
    override val extensions: Map<String, JsonElement> =
        mapOf("errors" to JsonObject(errors.mapValues { (_, sentences) -> textsOf(sentences) }))
}

private fun textsOf(sentences: List<String>): JsonElement = kotlinx.serialization.json.JsonArray(sentences.map(::JsonPrimitive))

/** The response of a problem, whose `instance` names the request by the id that the log has too. */
public fun problemResponse(
    problem: HttpProblem,
    requestId: String? = null,
): Response {
    val document =
        buildJsonObject {
            problem.extensions.forEach(::put)
            put("type", problem.kind.type)
            put("title", problem.kind.title)
            put("status", problem.kind.status)
            if (problem.detail.isNotEmpty()) put("detail", problem.detail)
            if (requestId != null) put("instance", "urn:orbel:request:$requestId")
        }
    val headers = Headers("Content-Type" to "application/problem+json").with(problem.headers)
    return Response(problem.kind.status, headers, document.toString().encodeToByteArray())
}
