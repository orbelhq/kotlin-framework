package com.orbelhq.orbel.routing

import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.http.Identity
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.http.Precondition
import com.orbelhq.orbel.validation.Form
import com.orbelhq.orbel.validation.Format
import com.orbelhq.orbel.validation.Shape
import com.orbelhq.orbel.validation.misusedRules
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What an argument of a handler reads. */
private enum class Role {
    CALL,
    PAGE,
    PRECONDITION,
    IDENTITY,
    PATH,
    INPUT,
}

/** An argument, with what its type says. */
private class Taken(
    val typed: TypedValue<*>,
    val role: Role,
    /** The type in JSON of what comes from the path, the query or the body. */
    val shape: Shape?,
)

/** Makes the endpoint of a route, or says everything that is wrong in it. */
internal class Mount(
    declared: Route,
    private val surroundings: Surroundings,
) {
    val mistakes: MutableList<String> = mutableListOf()
    private val handler = declared.handlers.firstOrNull()
    private val taken = handler?.arguments.orEmpty().mapNotNull(::take)
    private val route = withCondition(declared)

    /** The endpoint, `null` when there are [mistakes]. */
    fun endpoint(): Endpoint<*>? {
        mistakes += listOfNotNull(wrongPath(route.path), wrongHandlers()) + contradictionsOf(route)
        if (mistakes.isEmpty()) checkInput()
        val output = handler?.let { unwritten(it.output) }
        if (output != null) mistakes += output
        return handler?.takeIf { mistakes.isEmpty() }?.let { Endpoint(route, Bound(it, arguments()), surroundings) }
    }

    private fun withCondition(route: Route): Route {
        val isTaken = taken.any { it.role == Role.PRECONDITION } && route.contract.condition == Condition.NONE
        return if (isTaken) route.copy(contract = route.contract.copy(condition = Condition.OPTIONAL)) else route
    }

    private fun wrongHandlers(): String? =
        when (route.handlers.size) {
            0 -> "no handle(...) answers it"
            1 -> null
            else -> "handle(...) is there twice"
        }

    private fun take(typed: TypedValue<*>): Taken? {
        val given = roleOf(typed)
        if (given != null) return Taken(typed, given, null)
        val shape = shapeOf(typed) ?: return null
        val isObject = shape.form == Form.FIELDS || shape.form == Form.OTHER
        return Taken(typed, if (isObject) Role.INPUT else Role.PATH, shape)
    }

    private fun shapeOf(typed: TypedValue<*>): Shape? =
        try {
            Shape(typed.serializer.descriptor)
        } catch (_: IllegalArgumentException) {
            mistakes += "its handler takes ${typed.name}, that nothing reads: give the class @Serializable"
            null
        }

    private fun unwritten(typed: TypedValue<*>): String? =
        try {
            Output(typed)
            null
        } catch (_: IllegalArgumentException) {
            "its handler returns ${typed.name}, that nothing writes: give the class @Serializable"
        }

    private fun checkInput() {
        val inputs = taken.filter { it.role == Role.INPUT }
        if (inputs.size > 1) mistakes += "its handler takes two inputs, ${inputs.joinToString(" and ") { it.typed.name }}"
        inputs.forEach(::checkRules)
        checkPath()
        checkIdentity()
    }

    private fun checkRules(input: Taken) {
        val shape = input.shape ?: return
        mistakes += misusedRules(shape).map { "${input.typed.name}.$it" }
        if (takesQuery(route.method) && shape.form != Form.FIELDS) mistakes += "a query is a class with fields"
    }

    /** Two parameters of one type could be given in the wrong order: a value class tells an id from another. */
    private fun checkPath() {
        val values = taken.filter { it.role == Role.PATH }
        val parameters = parametersOf(route.path)
        val twins = values.groupBy { it.typed.type }.values.find { it.size > 1 }
        val isRead = values.size == parameters.size || (values.isEmpty() && taken.any { it.role == Role.CALL })
        if (twins != null) mistakes += "two parameters are ${twins.first().typed.name}: give each one a value class"
        if (!isRead) mistakes += "its path and its handler do not have as many parameters: ${parameters.size} and ${values.size}"
        mistakes += values.zip(parameters).mapNotNull { (value, parameter) -> misplaced(value, parameter) }
    }

    private fun misplaced(
        value: Taken,
        parameter: Segment.Parameter,
    ): String? {
        val fits =
            when (parameter.kind) {
                ParameterKind.INT -> value.shape?.form == Form.INTEGER
                ParameterKind.UUID -> value.shape?.format == Format.UUID || value.shape?.form == Form.TEXT
                ParameterKind.TEXT -> value.shape?.form == Form.TEXT && value.shape.format == null
            }
        return if (fits) null else "${value.typed.name} does not read $parameter"
    }

    private fun checkIdentity() {
        val asked = taken.find { it.role == Role.IDENTITY }?.typed ?: return
        val guard = route.contract.guard
        when {
            guard == null -> mistakes += "its handler takes ${asked.name}: add requireSession(...)"
            guard.type != asked.type -> mistakes += "its handler takes ${asked.name}, and its session is another one"
        }
    }

    private fun arguments(): List<Argument> {
        val names = parametersOf(route.path).map { it.name }.iterator()
        return taken.map { value ->
            when (value.role) {
                Role.CALL -> Argument { it }
                Role.PAGE -> pageArgument
                Role.PRECONDITION -> Argument { it.precondition }
                Role.IDENTITY -> Argument { it.identity }
                Role.PATH -> pathArgument(names.next(), value.typed.serializer)
                Role.INPUT -> inputArgument(value.typed)
            }
        }
    }

    private fun inputArgument(typed: TypedValue<*>): Argument =
        if (takesQuery(route.method)) queryArgument(typed.serializer) else bodyArgument(typed.serializer, route.contract.maxBody)
}

/** Whether the input of a method is in its query: HTTP gives no meaning to the body of these. */
internal fun takesQuery(method: Method): Boolean = method == Method.GET || method == Method.DELETE

private val given =
    mapOf<KClass<*>, Role>(Call::class to Role.CALL, PageRequest::class to Role.PAGE, Precondition::class to Role.PRECONDITION)

private fun roleOf(typed: TypedValue<*>): Role? {
    val type = typed.type.classifier as? KClass<*> ?: return null
    return given[type] ?: Role.IDENTITY.takeIf { Identity::class.java.isAssignableFrom(type.java) }
}

/** What the parts of a contract say against each other. */
private fun contradictionsOf(route: Route): List<String> {
    val contract = route.contract
    val isRead = route.method == Method.GET
    return listOfNotNull(
        "only a write checks If-Match".takeIf { isRead && contract.condition != Condition.NONE },
        "maxBody is a number of bytes from 1".takeIf { contract.maxBody < 1 },
        contract.lease?.let { wrongLease(route.method, it) },
        contract.cache?.let { wrongCache(isRead, it) },
    )
}

private fun wrongLease(
    method: Method,
    lease: Duration,
): String? =
    when {
        method != Method.POST && method != Method.PATCH -> "only a POST or a PATCH is idempotent by a key: HTTP says so of the others"
        lease < 1.seconds -> "the lease of an idempotent route is one second or more"
        else -> null
    }

private fun wrongCache(
    isRead: Boolean,
    lifetime: Duration,
): String? =
    when {
        !isRead -> "only the answer of a GET is kept by its client"
        lifetime < 1.seconds -> "an answer is kept for one second or more"
        else -> null
    }
