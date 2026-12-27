package com.orbelhq.orbel.check

import org.jetbrains.kotlin.psi.KtClassOrObject

/** What a name comes from: a domain, and a role there. */
internal data class Origin(
    val domain: String,
    val role: Role,
)

/** The role of each file of the project, and of what it declares. */
internal class Domains(
    sources: List<Source>,
) {
    val names: Names = Names(sources)

    private val beside = sources.groupBy({ it.packageName }, { it.name }).mapValues { it.value.toSet() }
    private val said = sources.associateWith(::saidRole)

    val stores: Stores = Stores(names) { said[it] in setOf(Role.OTHER, Role.INFRASTRUCTURE) }

    /** The modules that serve something: a folder of tools is none. */
    private val served =
        said
            .filterValues {
                it in
                    setOf(
                        Role.ROUTES,
                        Role.SERVICE,
                        Role.MODULE,
                        Role.WEBHOOKS,
                    )
            }.keys
            .mapNotNull { it.place.firstOrNull() }

    fun isServed(domain: String): Boolean = domain in served

    fun role(source: Source): Role = said.getValue(source)

    /** What a declaration is of its domain, none for one of `bootstrap/` or of `database/`. */
    fun originOf(declared: Declared): Origin? {
        val role = if (declared in stores && role(declared.source) == Role.OTHER) Role.STORE else role(declared.source)
        return declared.source.place
            .firstOrNull()
            ?.takeIf { it !in outside }
            ?.let { Origin(it, role) }
    }

    /** Where a whole name comes from, none for what is not in a domain. One that no file declares says it by itself. */
    fun originOf(
        source: Source,
        name: String,
    ): Origin? {
        val path = pathOf(name)
        val place = source.placeOf(path).orEmpty()
        val domain = place.firstOrNull()?.takeIf { it !in outside && place.size > 1 }
        return domain?.let { names.whole(path)?.let(::originOf) ?: Origin(it, writtenRole(place)) }
    }

    /** What a name says of a file that the check does not read. */
    private fun writtenRole(place: List<String>): Role = layerRoleOf(place) ?: Role.of(place.last()) ?: Role.OTHER

    private fun saidRole(source: Source): Role =
        layerRoleOf(source.place)
            ?: Role.MODEL.takeIf { Role.isModel(source.name, beside.getValue(source.packageName)) }
            ?: Role.of(source.name)
            ?: actingRole(source)
            ?: ownRole(source)

    private fun ownRole(source: Source): Role = if (source.knowsHttp()) Role.MIDDLEWARE else Role.OTHER

    /** That of the first class that acts for a domain, in a file whose name does not say it. */
    private fun actingRole(source: Source): Role? = classesOf(source).mapNotNull { Role.of(it.name.orEmpty()) }.find { it in Role.acting }

    /** The classes of another role than that of their file, which would hide them. */
    fun misplacedIn(source: Source): List<KtClassOrObject> {
        val role = role(source)
        val hidden = if (role in setOf(Role.OTHER, Role.MIDDLEWARE)) Role.acting else Role.entries.toSet()
        val isLayer = layerRoleOf(source.place) != null
        return classesOf(source).filter { !isLayer && it.name != source.name && Role.of(it.name.orEmpty()) in hidden - role }
    }

    private fun classesOf(source: Source) = source.file.declarations.filterIsInstance<KtClassOrObject>()

    private companion object {
        /** What starts the API and what fills its database are no domain. */
        val outside = setOf("bootstrap", "database")
    }
}

/** The layer that a folder of a domain says, for the files and the folders inside it. */
internal fun layerRoleOf(place: List<String>): Role? =
    place.drop(1).firstNotNullOfOrNull { part ->
        listOf(Role.DOMAIN, Role.APPLICATION, Role.INFRASTRUCTURE, Role.INTERFACES).find { it.name.lowercase() == part }
    }
