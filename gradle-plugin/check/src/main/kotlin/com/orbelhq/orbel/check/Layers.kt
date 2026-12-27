package com.orbelhq.orbel.check

/** What each layer of a domain may use, by the name of its package and of those inside it. */
internal val layers =
    Rule { source ->
        val layer = layerOf(source.place)?.takeIf { !source.project.isOrbel && !source.folder.isTest }
        source.references
            .filter { layer != null && !allows(source, layer, it.name) }
            .map { source.finding(it.element, "${layer?.folder} may not use ${it.name}: ${layer?.reason}") }
    }

/** The name that `interfaces/` had: its files would leave the rules of the layers without a word. Inside a layer, it is free. */
internal val renamedLayer =
    Rule { source ->
        val outermost = source.place.drop(1).find { it == OLD_INTERFACES || layerOf(listOf(it)) != null }
        if (outermost == OLD_INTERFACES && !source.project.isOrbel && !source.folder.isTest) {
            listOf(source.finding(source.file.packageDirective ?: source.file, "rename this folder to interfaces/, as the layer."))
        } else {
            emptyList()
        }
    }

private const val OLD_INTERFACES = "http"

private enum class Layer(
    val reason: String,
) {
    DOMAIN("the rules of a domain know the values of the language and themselves, nothing of Orbel, a library or a file."),
    APPLICATION("a use case knows the domain and its ports, nothing of Orbel, a library or the storage."),
    INFRASTRUCTURE("an adapter knows nothing of what faces the client of its domain."),
    INTERFACES("a controller calls the use cases: the module gives them their storage."),
    ;

    val folder: String = name.lowercase()
}

/** The values of the language. */
private val pure = listOf("kotlin", "java.math", "java.time", "java.util")

/** What reaches out of a process, or runs beside the caller. */
private val impure = listOf("kotlin.io", "kotlin.concurrent", "kotlin.system", "kotlin.reflect.full", "java.util.concurrent")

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
        Layer.INTERFACES -> !isIn(name, storage + APPLICATION)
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
        Layer.INFRASTRUCTURE -> used != Layer.INTERFACES
        Layer.INTERFACES -> used != Layer.INFRASTRUCTURE
    }
}

internal fun isIn(
    name: String,
    packages: List<String>,
): Boolean = packages.any { "$name.".startsWith("$it.") }
