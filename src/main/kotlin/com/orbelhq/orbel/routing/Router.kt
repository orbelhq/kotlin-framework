package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.ProblemType
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.versionedPath
import kotlin.reflect.KType

/** Answers a request that found its route: the middlewares of the route, then the route itself. */
internal typealias Chain = suspend (Exchange, Map<String, String>) -> Response

/** The checked routes of an API, that nothing changes any more. */
public class Router internal constructor(
    /** The routes in their order. */
    internal val endpoints: List<Endpoint<*>>,
    private val tree: PathTree<Pair<Endpoint<*>, Chain>>,
) {
    /** The name of the first idempotent route, whose answers need a table. */
    public val idempotentRoute: String? = endpoints.map { it.route }.find { it.contract.lease != null }?.name

    /** Gives the request to its route. Throws a `404` for a path that no route has, and a `405` for another method. */
    public suspend fun answer(exchange: Exchange): Response {
        val request = exchange.request
        val match = tree.find(versionedPath(request)) ?: throw noRoute(request)
        val method = Method.entries.find { it.name == request.method || (it == Method.GET && request.isRead) }
        val (_, chain) = match.targets[method] ?: return unrouted(request, match.targets.keys)
        return chain(exchange, match.params)
    }

    /** The type of the resource that a `GET` of a path shows. */
    internal fun shownAt(path: String): KType? {
        val (endpoint) = tree.find(path)?.targets?.get(Method.GET) ?: return null
        return endpoint.output.shown
    }

    /** The routes for a person: `GET /v1/users`. */
    override fun toString(): String = endpoints.joinToString("\n") { it.route.name }
}

internal fun noRoute(request: Request): HttpProblem = HttpProblem(404, "No route matches \"${request.path}\".")

/**
 * The answer to a method that a path does not have: `OPTIONS` lists the ones that it has, and a `405` does to any other.
 * A path with a `PATCH` also names the type that it takes (RFC 5789 §3.1).
 */
public fun unrouted(
    request: Request,
    methods: Set<Method>,
): Response {
    val head = if (Method.GET in methods) listOf("HEAD") else emptyList()
    val allowed = (methods.map { it.name } + head + "OPTIONS").sorted().joinToString(", ")
    val patch = if (Method.PATCH in methods) arrayOf("Accept-Patch" to "application/json") else emptyArray()
    val headers = Headers("Allow" to allowed, *patch)
    if (request.method == "OPTIONS") return Response(204, headers)
    throw HttpProblem(ProblemType(405), "The path does not answer ${request.method}.", headers)
}
