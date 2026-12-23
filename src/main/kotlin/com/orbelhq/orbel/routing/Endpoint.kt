package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.jsonResponse
import com.orbelhq.orbel.http.refuseUnchecked
import com.orbelhq.orbel.http.requireIfMatch
import com.orbelhq.orbel.http.revalidated
import com.orbelhq.orbel.http.versionedPath
import com.orbelhq.orbel.http.withCache
import com.orbelhq.orbel.validation.Shape
import kotlin.reflect.KType
import kotlin.time.Duration

/** Answers a request once for all those that have its key. The routes know nothing of where the answers are kept. */
public interface Repeats {
    /** Throws the `400` of a request without a valid key, before its input is read. */
    public fun checkKey(request: Request)

    /** The answer that the key of the call already got, or else that of `work`, which is then kept. */
    public suspend fun once(
        call: Call,
        lease: Duration,
        work: suspend () -> Response,
    ): Response
}

/** What a route needs of the API around it. */
internal class Surroundings(
    val repeats: Repeats,
    /** The type of the resource that a `GET` of a path shows. */
    val shownAt: (String) -> KType?,
)

/** A handler, with what reads each of its arguments. */
internal class Bound<R>(
    val handler: Handler<R>,
    val arguments: List<Argument>,
)

/** A checked route, which answers its requests. */
internal class Endpoint<R>(
    val route: Route,
    private val bound: Bound<R>,
    private val surroundings: Surroundings,
) {
    private val contract = route.contract
    val output: Output<R> = Output(bound.handler.output)

    /** The type of the query or of the body. */
    val input: Shape? = bound.arguments.firstNotNullOfOrNull { it.input }

    val takesPage: Boolean = pageArgument in bound.arguments

    suspend fun answer(
        exchange: Exchange,
        params: Map<String, String>,
    ): Response {
        val call = Call(exchange, params, contract.guard?.authenticate(exchange.request))
        refuse(call)
        val values = bound.arguments.map { it.read(call) }
        val lease = contract.lease ?: return run(call, values)
        return surroundings.repeats.once(call, lease) { run(call, values) }
    }

    /** What a request is refused for before its input is read. */
    private fun refuse(call: Call) {
        val headers = call.request.headers
        when (contract.condition) {
            Condition.NONE -> if (!call.request.isRead) refuseUnchecked(headers)
            Condition.OPTIONAL -> Unit
            Condition.REQUIRED -> requireIfMatch(headers)
        }
        if (contract.lease != null) surroundings.repeats.checkKey(call.request)
    }

    private suspend fun run(
        call: Call,
        values: List<Any?>,
    ): Response {
        val answer = bound.handler.run(values)
        if (contract.condition != Condition.NONE) call.precondition.requireChecked()
        val response = answer as? Response ?: write(call.request, answer)
        val kept = contract.cache?.let { withCache(call.request, response, it) } ?: response
        return revalidated(call.request, kept)
    }

    private fun write(
        request: Request,
        answer: R,
    ): Response {
        val serializer = output.json ?: return Response(output.status, headersOf(answer, "", ""))
        val json = envelopeOf(serializer, answer)
        val path = versionedPath(request)
        val headers = headersOf(answer, json, path)
        val tag = tagOf(resourceOf(answer), json)
        return jsonResponse(output.status, json, if (showsRead(path, headers)) Headers("ETag" to tag).with(headers) else headers)
    }

    /**
     * Whether a success shows what a `GET` does, so that the next `If-Match` can name its tag. The answer of a `DELETE`
     * is no representation of its path, that of an action is one when it names its version, and a resource of another
     * site has no tag here.
     */
    private fun showsRead(
        path: String,
        headers: Headers,
    ): Boolean =
        when (route.method) {
            Method.GET -> true
            Method.DELETE -> false
            Method.POST -> if (output.status == 201) showsRead(headers["Location"]) else output.status == 200 && output.isVersioned
            else -> output.status == 200 && showsRead(path)
        }

    private fun showsRead(place: String?): Boolean = surroundings.shownAt(place.orEmpty().substringBefore('?')) == output.shown
}

private fun resourceOf(answer: Any?): Any? = if (answer is Answer<*>) answer.value else answer
