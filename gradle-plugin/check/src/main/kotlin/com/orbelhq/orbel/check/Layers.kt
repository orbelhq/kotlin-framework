package com.orbelhq.orbel.check

/** What each layer of a domain may use, by the name of its package and of those inside it. */
internal val layers =
    Rule { source ->
        val layer = layerOf(source.place)?.takeIf { !source.project.isOrbel && !source.folder.isTest }
        source.references
            .filter { layer != null && !allows(source, layer, it.name) }
            .map { source.finding(it.element, "${layer?.folder} may not use ${it.name}: ${layer?.reason}") }
    }

private enum class Layer(
    val reason: String,
) {
    DOMAIN("the rules of a domain know the values of the language and themselves, nothing of Orbel, a library or a file."),
    APPLICATION("a use case knows the domain and its ports, nothing of Orbel, a library or the storage."),
    INFRASTRUCTURE("an adapter knows nothing of the HTTP of its domain."),
    HTTP("a controller calls the use cases: the module gives them their storage."),
    ;

    val folder: String = name.lowercase()
}

/** The values of the language. */
private val pure = listOf("kotlin", "java.math", "java.time", "java.util")

/** What reaches out of a process, or runs beside the caller. */
private val impure = listOf("kotlin.io", "kotlin.concurrent", "kotlin.system", "kotlin.reflect.full", "java.util.concurrent")

/** An application gives any table to who holds it. */
private val storage =
    listOf("com.orbelhq.orbel.database", "com.orbelhq.orbel.data.Table", "com.orbelhq.orbel.foundation", "java.sql", "javax.sql")

private fun layerOf(place: List<String>): Layer? = place.firstNotNullOfOrNull { part -> Layer.entries.find { it.folder == part } }

private fun allows(
    source: Source,
    layer: Layer,
    name: String,
): Boolean {
    val place = source.placeOf(name)
    return if (place == null) allowsOutside(layer, name) else allowsInside(source, layer, place)
}

private fun allowsOutside(
    layer: Layer,
    name: String,
): Boolean =
    when (layer) {
        Layer.DOMAIN -> isPure(name)
        Layer.APPLICATION -> isPure(name) || isIn(name, listOf("kotlinx.coroutines"))
        Layer.INFRASTRUCTURE -> true
        Layer.HTTP -> !isIn(name, storage)
    }

private fun isPure(name: String): Boolean = isIn(name, pure) && !isIn(name, impure)

private fun allowsInside(
    source: Source,
    layer: Layer,
    place: List<String>,
): Boolean {
    val used = layerOf(place)
    return when (layer) {
        Layer.DOMAIN -> used == Layer.DOMAIN && place.first() == source.place.first()
        Layer.APPLICATION -> used == Layer.DOMAIN || used == Layer.APPLICATION
        Layer.INFRASTRUCTURE -> used != Layer.HTTP
        Layer.HTTP -> used != Layer.INFRASTRUCTURE
    }
}

private fun isIn(
    name: String,
    packages: List<String>,
): Boolean = packages.any { "$name.".startsWith("$it.") }
