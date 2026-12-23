package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.ProblemType

/** Classes that anything may throw: a status for them would show a bug as an answer to the client. */
private val tooBroad =
    setOf<Class<*>>(
        Throwable::class.java,
        Error::class.java,
        Exception::class.java,
        RuntimeException::class.java,
        IllegalStateException::class.java,
        IllegalArgumentException::class.java,
    )

/** How the errors of the domains, which import nothing of Orbel, are answered. */
internal class Problems {
    private val rules = mutableMapOf<Class<*>, (Throwable) -> ProblemType?>()

    /** Adds the answer to a class of errors, and says what is wrong when it cannot. */
    fun <E : Throwable> add(
        type: Class<E>,
        answer: (E) -> ProblemType,
    ): String? {
        val other = rules.keys.find { it.isAssignableFrom(type) || type.isAssignableFrom(it) }
        val mistake =
            when {
                type in tooBroad -> "app.problems: ${type.simpleName} is too broad, name the errors of a domain."
                other == type -> "app.problems: ${type.simpleName} is declared twice."
                other != null -> "app.problems: ${type.simpleName} and ${other.simpleName} answer the same errors."
                else -> null
            }
        if (mistake == null) rules[type] = { error -> if (type.isInstance(error)) answer(type.cast(error)) else null }
        return mistake
    }

    /** The problem that the client reads for an error, with its message; the error itself when no rule is about it. */
    fun of(error: Throwable): Throwable {
        val kind = rules.values.firstNotNullOfOrNull { it(error) } ?: return error
        val problem = error as? HttpProblem
        return if (problem == null) HttpProblem(kind, error.message.orEmpty()) else HttpProblem(kind, problem.detail, problem.headers)
    }
}
