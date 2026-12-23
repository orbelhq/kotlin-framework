package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Response

/** Runs a part of the way of a request, and answers the error of that part: what is around it always gets a response. */
public typealias Recover = suspend (Exchange, suspend () -> Response) -> Response

/** Checks routes, and gives the router of those that are right. */
public class RouterBuilder(
    repeats: Repeats,
    private val recover: Recover,
) {
    private val endpoints = mutableListOf<Endpoint<*>>()
    private val tree = PathTree<Pair<Endpoint<*>, Chain>>()
    private val router = Router(endpoints, tree)
    private val surroundings = Surroundings(repeats, router::shownAt)

    /** Everything that is wrong in the routes, each with the route that it is about. */
    public val mistakes: MutableList<String> = mutableListOf()

    /** Adds routes under a prefix, inside these middlewares. */
    public fun add(
        routes: Routes,
        prefix: String = "",
        middlewares: List<Middleware> = emptyList(),
    ) {
        routes.inside(prefix, middlewares).list.forEach(::add)
    }

    private fun add(route: Route) {
        val mount = Mount(route, surroundings)
        val endpoint = mount.endpoint()
        val refusal = endpoint?.let { tree.add(route.method, route.path, it to chainOf(it)) }
        mistakes += (mount.mistakes + listOfNotNull(refusal)).map { "${route.name}: $it." }
        if (endpoint != null) endpoints += endpoint
    }

    private fun chainOf(endpoint: Endpoint<*>): Chain {
        val around = Around(endpoint.route.contract.middlewares, recover)
        return { exchange, params -> around.answer(exchange) { endpoint.answer(exchange, params) } }
    }

    public fun build(): Router = Router(endpoints.toList(), tree)
}

/** What runs around the routes: the middlewares, the first one outermost, each with its own errors answered. */
public class Around(
    private val middlewares: List<Middleware>,
    private val recover: Recover,
) {
    /** Answers with `last`, inside every middleware. */
    public suspend fun answer(
        exchange: Exchange,
        last: suspend () -> Response,
    ): Response = through(0, exchange, last)

    private suspend fun through(
        index: Int,
        exchange: Exchange,
        last: suspend () -> Response,
    ): Response {
        val middleware = middlewares.getOrNull(index) ?: return recover(exchange, last)
        return recover(exchange) { middleware.answer(exchange) { through(index + 1, exchange, last) } }
    }
}
