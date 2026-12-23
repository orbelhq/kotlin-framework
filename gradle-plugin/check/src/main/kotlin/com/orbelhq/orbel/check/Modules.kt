package com.orbelhq.orbel.check

/** The first use of a module by another one. */
private data class Use(
    val from: String,
    val to: String,
    val finding: Finding,
)

/**
 * The modules are the packages right under the one of the project. Two that use each other, even through others, are
 * one module in two folders.
 */
internal fun cyclesOf(sources: List<Source>): List<Finding> {
    val uses = sources.filter { !it.folder.isTest }.flatMap(::usesOf).distinctBy { it.from to it.to }
    val graph = uses.groupBy(Use::from, Use::to)
    return uses.filter { it.from in reached(graph, it.to) }.map { it.finding }
}

private fun usesOf(source: Source): List<Use> {
    val from = source.place.firstOrNull() ?: return emptyList()
    return source.references.mapNotNull { reference ->
        val to = source.placeOf(reference.name)?.firstOrNull()?.takeIf { isModule(it) && it != from }
        to?.let { Use(from, it, source.finding(reference.element, "$from and $it use each other: the modules have no cycle.")) }
    }
}

/** What is right in the package of the project is no module: `shop.main`. */
private fun isModule(part: String): Boolean = part.first().isLowerCase()

private fun reached(
    graph: Map<String, List<String>>,
    start: String,
): Set<String> {
    val seen = mutableSetOf<String>()
    val waiting = ArrayDeque(listOf(start))
    while (waiting.isNotEmpty()) {
        val module = waiting.removeFirst()
        if (seen.add(module)) waiting += graph[module].orEmpty()
    }
    return seen
}
