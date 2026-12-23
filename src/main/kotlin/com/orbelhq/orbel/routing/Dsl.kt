package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Authenticator
import com.orbelhq.orbel.http.Identity
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.Middleware
import kotlinx.serialization.serializer
import kotlin.reflect.typeOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@DslMarker
internal annotation class RouteDsl

/**
 * The routes of a domain:
 *
 * ```kotlin
 * fun userRoutes(users: UserController) = routes {
 *     get("/users") { handle(users::list) }
 *     get("/users/{id:int}") { handle(users::show) }
 * }
 * ```
 */
public fun routes(declare: RouteList.() -> Unit): Routes = RouteList().apply(declare).toRoutes()

/** A list of routes, or a group of them under a prefix. */
@RouteDsl
public class RouteList internal constructor() {
    private val declared = mutableListOf<Route>()
    private val middlewares = mutableListOf<Middleware>()
    private var guard: Authenticator<Identity>? = null

    /** Reads one or more resources. */
    public fun get(
        path: String,
        declare: RouteBuilder.() -> Unit,
    ): Unit = add(Method.GET, path, declare)

    /** Creates a resource, or runs an action on one. */
    public fun post(
        path: String,
        declare: RouteBuilder.() -> Unit,
    ): Unit = add(Method.POST, path, declare)

    /** Replaces a resource. */
    public fun put(
        path: String,
        declare: RouteBuilder.() -> Unit,
    ): Unit = add(Method.PUT, path, declare)

    /** Changes the fields sent. */
    public fun patch(
        path: String,
        declare: RouteBuilder.() -> Unit,
    ): Unit = add(Method.PATCH, path, declare)

    /** Removes a resource. */
    public fun delete(
        path: String,
        declare: RouteBuilder.() -> Unit,
    ): Unit = add(Method.DELETE, path, declare)

    /** Routes under a longer prefix, that share what the group says: `group("/admin") { requireSession(admins) ... }`. */
    public fun group(
        prefix: String,
        declare: RouteList.() -> Unit,
    ) {
        val group = RouteList().apply(declare)
        declared += group.toRoutes().inside(prefix, emptyList()).list
    }

    /** Runs middlewares around every route of the list, the first one outermost. */
    public fun use(vararg middlewares: Middleware) {
        this.middlewares += middlewares
    }

    /** Answers `401` on every route of the list to a request that does not say who sends it. */
    public fun requireSession(guard: Authenticator<Identity>) {
        this.guard = guard
    }

    internal fun toRoutes(): Routes = Routes(declared.toList()).inside("", middlewares.toList(), guard)

    private fun add(
        method: Method,
        path: String,
        declare: RouteBuilder.() -> Unit,
    ) {
        declared += RouteBuilder().apply(declare).toRoute(method, path)
    }
}

/** What a route says of itself, and the function that answers it. */
@RouteDsl
public class RouteBuilder internal constructor() {
    private var contract = Contract()
    private val handlers = mutableListOf<Handler<*>>()

    /** Names the operation in the OpenAPI document. */
    public var summary: String? by ContractValue({ it.summary }, { contract, value -> contract.copy(summary = value) })

    /** The most bytes of the body, 128 KiB by default. */
    public var maxBody: Int by ContractValue({ it.maxBody }, { contract, value -> contract.copy(maxBody = value) })

    /** Answers `401` to a request that does not say who sends it. The handler takes the session, if it reads it. */
    public fun requireSession(guard: Authenticator<Identity>) {
        contract = contract.copy(guard = guard)
    }

    /** Says that the handler compares `call.precondition`. One that takes a `Precondition` says it by its type. */
    public fun precondition() {
        contract = contract.copy(condition = Condition.OPTIONAL)
    }

    /** Answers `428` to a request without `If-Match` (RFC 6585 §3). The handler compares the precondition. */
    public fun requirePrecondition() {
        contract = contract.copy(condition = Condition.REQUIRED)
    }

    /**
     * Runs a `POST` or a `PATCH` once, however many times its client sends it with the same `Idempotency-Key`: the
     * others get the answer of the first, that `IDEMPOTENCY_LIFETIME` keeps. The handler runs in a transaction, which
     * also keeps its answer: do not answer a secret, and call no slow service.
     *
     * The table is one of your migrations, that `orbel make migration idempotency` writes. After a crash, the key is
     * free again at the end of the `lease`.
     */
    public fun idempotent(lease: Duration = 60.seconds) {
        contract = contract.copy(lease = lease)
    }

    /** Lets a client, and the caches between, use the `200` of a `GET` for this time without asking again. */
    public fun cache(lifetime: Duration) {
        contract = contract.copy(cache = lifetime)
    }

    /** Describes a header of the success in the OpenAPI document, where those of Orbel are already. */
    public fun header(
        name: String,
        description: String,
    ) {
        contract = contract.copy(headers = contract.headers + (name to description))
    }

    /** Runs middlewares around this route, inside those of its groups, the first one outermost. */
    public fun use(vararg middlewares: Middleware) {
        contract = contract.copy(middlewares = contract.middlewares + middlewares)
    }

    /** Answers with a function that reads nothing of the request. */
    public inline fun <reified R> handle(noinline handler: suspend () -> R): Unit = add(emptyList(), typed<R>()) { handler() }

    /**
     * Answers with a function. The type of each argument says what it reads: a value class or a primitive is the next
     * parameter of the path, a `@Serializable` class is the query of a `GET` or a `DELETE` and the body of the others,
     * and `PageRequest`, `Precondition`, `Call` and the session are what they say.
     *
     * A lambda names its arguments, `handle { id: UserId -> ... }`, and takes a `Call` when it reads none.
     *
     * The type that it returns says the answer: a `@Serializable` class, a `Page`, `Created`, `Accepted`, `Reply`, a
     * `Response` as it is, or nothing for a `204`.
     */
    public inline fun <reified A, reified R> handle(noinline handler: suspend (A) -> R): Unit =
        add(listOf(typed<A>()), typed<R>()) { (a) -> handler(a as A) }

    public inline fun <reified A, reified B, reified R> handle(noinline handler: suspend (A, B) -> R): Unit =
        add(listOf(typed<A>(), typed<B>()), typed<R>()) { (a, b) -> handler(a as A, b as B) }

    public inline fun <reified A, reified B, reified C, reified R> handle(noinline handler: suspend (A, B, C) -> R): Unit =
        add(listOf(typed<A>(), typed<B>(), typed<C>()), typed<R>()) { (a, b, c) -> handler(a as A, b as B, c as C) }

    @PublishedApi
    internal inline fun <reified T> typed(): TypedValue<T> = TypedValue(typeOf<T>()) { serializer<T>() }

    @PublishedApi
    internal fun <R> add(
        arguments: List<TypedValue<*>>,
        output: TypedValue<R>,
        run: suspend (List<Any?>) -> R,
    ) {
        handlers += Handler(arguments, output, run)
    }

    internal fun toRoute(
        method: Method,
        path: String,
    ): Route = Route(method, path, contract, handlers.toList())

    /** A part of the contract that is written `name = value`. */
    private class ContractValue<T>(
        private val read: (Contract) -> T,
        private val write: (Contract, T) -> Contract,
    ) {
        operator fun getValue(
            builder: RouteBuilder,
            property: Any?,
        ): T = read(builder.contract)

        operator fun setValue(
            builder: RouteBuilder,
            property: Any?,
            value: T,
        ) {
            builder.contract = write(builder.contract, value)
        }
    }
}
