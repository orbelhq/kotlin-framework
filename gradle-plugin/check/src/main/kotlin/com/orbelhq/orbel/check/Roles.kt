package com.orbelhq.orbel.check

import org.jetbrains.kotlin.psi.KtNameReferenceExpression

/** A name that a file uses from the project, and where it is declared. */
private data class Used(
    val reference: Reference,
    val origin: Origin,
)

/** What each file uses of the domains, against its role: the files of a package see each other without an import. */
internal fun rolesOf(sources: List<Source>): List<Finding> {
    val own = sources.filter { !it.folder.isTest && !it.project.isOrbel }
    val domains = Domains(own)
    return own.flatMap { usesOf(it, domains) } + own.filter(::hasRole).flatMap { concernsOf(it, domains) + misplacedIn(it, domains) }
}

/** What starts a program and what fills its database use what they want. */
private fun hasRole(source: Source) = source.place.isNotEmpty() && source.place.first() != "database"

private fun usesOf(
    source: Source,
    domains: Domains,
): List<Finding> {
    val refusal = refusalOf(source, domains)
    val used = imported(source, domains) + beside(source, domains)
    return used.mapNotNull { use -> refusal(use.origin)?.let { source.refusal(use.reference, it) } }.distinctBy { it.line to it.message }
}

private fun misplacedIn(
    source: Source,
    domains: Domains,
): List<Finding> =
    if (source.place.first() == "bootstrap") {
        emptyList()
    } else {
        domains.misplacedIn(source).map { source.finding(it, "${it.name} goes in ${it.name}.kt: the name of a file says its role.") }
    }

private fun refusalOf(
    source: Source,
    domains: Domains,
): (Origin) -> String? {
    val domain = source.place.firstOrNull()
    return { to ->
        when {
            domain == null -> null
            domain != "bootstrap" -> inDomain(domain, domains.role(source), to)
            "middleware" !in source.place -> STARTED.takeIf { to.role in Role.started }
            else -> SHARED.takeIf { domains.isServed(to.domain) && to.role in Role.shared }
        }
    }
}

private fun inDomain(
    domain: String,
    role: Role,
    to: Origin,
): String? =
    when {
        to.domain == domain -> unknown(role, to.role).takeIf { to.role in role.refused }
        isSaidByLayer(role, to.role) -> null
        else -> "it belongs to ${to.domain}, whose service another domain calls.".takeIf { to.role in Role.private }
    }

private fun unknown(
    role: Role,
    other: Role,
): String =
    when (role) {
        Role.OTHER -> "only the entry of a domain knows its ${other.name.lowercase()}."
        else -> "a file of the role ${role.suffix} does not know the ${other.name.lowercase()} of its domain."
    }

/** The rule of the layers refuses it already. */
private fun isSaidByLayer(
    from: Role,
    to: Role,
): Boolean =
    when (from) {
        Role.DOMAIN, Role.APPLICATION -> true
        Role.INFRASTRUCTURE -> to == Role.INTERFACES
        Role.INTERFACES -> to == Role.INFRASTRUCTURE
        else -> false
    }

private fun imported(
    source: Source,
    domains: Domains,
): List<Used> = source.references.mapNotNull { use -> domains.originOf(source, use.name)?.let { Used(use, it) } }

/** The names of the other files of the package, which need no import. */
private fun beside(
    source: Source,
    domains: Domains,
): List<Used> =
    source.all<KtNameReferenceExpression>().mapNotNull { name ->
        val origin = domains.names.beside(source, name)?.let(domains::originOf)
        origin?.let { Used(Reference(name.getReferencedName(), name), it) }
    }

private const val STARTED = "Orbel serves the entry of each domain, which builds the rest. bootstrap/ gives app.routes its webhooks."

private const val SHARED = "a middleware of bootstrap/ is for every domain. One of a domain goes in its folder."
