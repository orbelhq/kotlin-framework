package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.http.Deprecation
import com.orbelhq.orbel.routing.Routes

/** What answers for a domain from a version on: `Entry(1, "users.userRoutes", ::userRoutes)`. */
public class Entry(
    internal val version: Int,
    /** As `orbel routes` names it while its version is not open. */
    internal val name: String,
    internal val routes: (OrbelApp) -> Routes,
)

/** A domain of an API, with its entries. The Gradle plugin of Orbel writes those of a project. */
public class Domain(
    vararg entries: Entry,
) {
    internal val entries: List<Entry> = entries.sortedBy { it.version }
}

/** The versions of an API, with what answers in each one. */
internal class Versions {
    /** The last one that the domains answer in. */
    var last: Int = 1
    private val named = mutableListOf<Int>()
    private val deprecated = mutableMapOf<Int, Deprecation>()
    private val routes = sortedMapOf<Int, List<Routes>>()
    private val waiting = mutableListOf<Entry>()
    private var hasDomains = false

    /** The names of the entries whose version is not open. */
    val pending: List<String> get() = waiting.map { it.name }

    /** Adds the routes that a line of the project gives to a version. */
    fun name(
        number: Int,
        given: List<Routes>,
    ) {
        named += number
        add(number, given)
    }

    fun deprecate(
        number: Int,
        deprecation: Deprecation,
    ) {
        deprecated[number] = deprecation
    }

    /** Each entry is called once, whatever the number of versions that it answers in. */
    fun serve(
        domains: List<Domain>,
        app: OrbelApp,
    ) {
        hasDomains = true
        val opened = domains.map { domain -> domain.entries.filter { it.version <= last }.map { it.version to it.routes(app) } }
        for (number in 1..last) {
            add(number, opened.mapNotNull { entries -> entries.lastOrNull { it.first <= number }?.second })
        }
        waiting += domains.flatMap { it.entries }.filter { it.version > last }
    }

    /** Gives each version, with its routes and its end. */
    fun forEach(work: (Int, List<Routes>, Deprecation?) -> Unit) {
        routes.forEach { (number, given) -> work(number, given, deprecated[number]) }
    }

    fun mistakes(): List<String> {
        val twice = named.groupBy { it }.filter { it.value.size > 1 }.keys
        val closed = if (hasDomains) named.filter { it > last } else emptyList()
        return listOfNotNull("app.versions: the last version is a whole number from 1, not $last.".takeIf { last < 1 }) +
            named.filter { it < 1 }.map { "app.version: a version is a whole number from 1, not $it." } +
            twice.map { "app.version: the version $it is declared twice." } +
            closed.map { "app.version: the domains do not answer in the version $it: open it with app.versions($it)." } +
            (deprecated.keys - routes.keys).map { "app.deprecate: the version $it is not open." }
    }

    private fun add(
        number: Int,
        given: List<Routes>,
    ) {
        routes[number] = routes[number].orEmpty() + given
    }
}
