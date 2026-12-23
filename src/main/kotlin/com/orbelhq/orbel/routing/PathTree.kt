package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Method

/** What answers the methods of a path, and the parts of the request that its parameters matched. */
internal class Match<T>(
    val targets: Map<Method, T>,
    val params: Map<String, String>,
)

/** A place in the tree: the segments that may follow, and what ends there. */
private class Branch<T> {
    val targets = mutableMapOf<Method, T>()
    private val fixed = mutableMapOf<String, Branch<T>>()
    private var parameter: Pair<Segment.Parameter, Branch<T>>? = null

    fun grow(segment: Segment): Branch<T>? =
        when (segment) {
            is Segment.Fixed -> fixed.getOrPut(segment.text) { Branch() }
            is Segment.Parameter -> growParameter(segment)
        }

    /** Of two parameters at one place, one would never be reached, or by surprise. */
    private fun growParameter(segment: Segment.Parameter): Branch<T>? {
        val (held, next) = parameter ?: (segment to Branch<T>()).also { parameter = it }
        return next.takeIf { held == segment }
    }

    /** The first branch with a target that these parts lead to. A fixed segment goes before a parameter. */
    fun find(
        parts: List<String>,
        params: Map<String, String>,
    ): Match<T>? {
        val part = parts.firstOrNull() ?: return Match(targets, params).takeIf { targets.isNotEmpty() }
        return fixed[part]?.find(parts.drop(1), params) ?: findParameter(parts, params)
    }

    private fun findParameter(
        parts: List<String>,
        params: Map<String, String>,
    ): Match<T>? {
        val (segment, next) = parameter?.takeIf { (held) -> held.kind.accepts(parts.first()) } ?: return null
        return next.find(parts.drop(1), params + (segment.name to parts.first()))
    }
}

/** The routes by path. A fixed segment wins over a parameter, whatever the order of declaration. */
internal class PathTree<T> {
    private val root = Branch<T>()

    /** Adds what answers a method of a path, and says what is wrong when it cannot. */
    fun add(
        method: Method,
        path: String,
        target: T,
    ): String? {
        val end = segmentsOf(path).fold(root as Branch<T>?) { branch, segment -> branch?.grow(segment) }
        return when {
            end == null -> "a parameter has another name or another type at the same place of another path"
            end.targets.putIfAbsent(method, target) != null -> "the route is declared twice"
            else -> null
        }
    }

    fun find(path: String): Match<T>? = partsOf(path)?.let { root.find(it, emptyMap()) }
}
