package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Authenticator
import com.orbelhq.orbel.http.Identity
import com.orbelhq.orbel.http.LARGEST_BODY
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.Middleware
import kotlin.time.Duration

/** Whether a write compares `If-Match`, and whether its client must send it. */
internal enum class Condition {
    NONE,
    OPTIONAL,
    REQUIRED,
}

/** What a route says of itself, besides the types of its handler. */
internal data class Contract(
    val summary: String? = null,
    val maxBody: Int = LARGEST_BODY,
    val guard: Authenticator<Identity>? = null,
    val condition: Condition = Condition.NONE,
    /** How long the key of an idempotent request that never ended stays taken. */
    val lease: Duration? = null,
    val cache: Duration? = null,
    /** What each header of a success says, by name, in the OpenAPI document. */
    val headers: Map<String, String> = emptyMap(),
    val middlewares: List<Middleware> = emptyList(),
)

/** A route as it is written: nothing checked it yet. */
internal data class Route(
    val method: Method,
    val path: String,
    val contract: Contract,
    val handlers: List<Handler<*>>,
) {
    /** As the errors and the log name it. */
    val name: String = "$method $path"
}

/** The routes of a domain, that `bootstrap/Routes.kt` lists: `fun userRoutes(app: OrbelApp) = routes { ... }`. */
public class Routes internal constructor(
    internal val list: List<Route>,
) {
    /** These routes under a prefix, inside these middlewares. */
    internal fun inside(
        prefix: String,
        middlewares: List<Middleware>,
        guard: Authenticator<Identity>? = null,
    ): Routes = Routes(list.map { it.inside(prefix, middlewares, guard) })
}

private fun Route.inside(
    prefix: String,
    middlewares: List<Middleware>,
    guard: Authenticator<Identity>?,
): Route =
    copy(
        path = prefix + path,
        contract = contract.copy(guard = contract.guard ?: guard, middlewares = middlewares + contract.middlewares),
    )
