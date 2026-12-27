package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.http.Deprecation
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.Routes
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.waiting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

/** A case that the core of every language proves. The Gradle plugin proves those that are refused. */
@Serializable
private data class Case(
    val name: String,
    val opened: Int,
    val domains: Map<String, List<String>>,
    val served: Map<String, List<String>> = emptyMap(),
    val pending: List<String> = emptyList(),
    val refused: Boolean = false,
)

@Serializable
private data class Contract(
    val about: String,
    val cases: List<Case>,
)

class DomainsTest {
    private fun answering(path: String): Routes = routes { get("/$path") { handle { _: Call -> path } } }

    /** The entries of a domain of a case, whose path names each one. */
    private fun domainOf(
        name: String,
        written: List<String>,
    ): Domain {
        val roles = written.filter { Regex("(routes|module):[12]").matches(it) }
        val kept = roles.filterNot { it.startsWith("routes") && it.replace("routes", "module") in roles }
        return Domain(*kept.map { entryOf("$name $it") }.toTypedArray())
    }

    private fun entryOf(said: String) = Entry(said.last().digitToInt(), said) { answering(pathOf(said)) }

    private fun pathOf(entry: String) = entry.replace(' ', '-').replace(':', '-')

    @Test
    fun `serves the domains as every language does`() {
        val written = File("src/test/resources/domains.json").readText()
        val cases = Json.decodeFromString<Contract>(written).cases.filterNot { it.refused }
        assertEquals(8, cases.size)
        cases.forEach { case ->
            val app = OrbelApp().apply { versions(case.opened) }
            app.domains(
                *case.domains
                    .toSortedMap()
                    .map { (name, entries) -> domainOf(name, entries) }
                    .toTypedArray(),
            )
            val api = app.build()
            val expected = case.served.flatMap { (version, entries) -> entries.map { "GET /v$version/${pathOf(it)}" } }
            assertEquals(expected, api.routes.lines().filter(String::isNotEmpty), case.name)
            assertEquals(case.pending, api.pending, case.name)
        }
    }

    @Test
    fun `calls each entry once, after what the project adds`() =
        waiting {
            var calls = 0
            val app = OrbelApp()
            app.versions(2)
            app.version(1, answering("health-check"))
            app.deprecate(1, Deprecation(Instant.parse("2026-12-20T00:00:00Z")))
            app.domains(Domain(Entry(1, "users") { answering("users").also { calls++ } }))
            val api = app.build()
            assertEquals("GET /v1/health-check\nGET /v1/users\nGET /v2/users" to 1, api.routes to calls)
            val deprecated = listOf("/v1/users", "/v2/users").map { "Deprecation" in TestClient(api).get(it).headers }
            assertEquals(listOf(true, false), deprecated)
        }

    @Test
    fun `refuses a version that the domains do not answer in`() {
        val named = OrbelApp().apply { version(3) }
        named.domains()
        val message = "app.version: the domains do not answer in the version 3: open it with app.versions(3)."
        assertEquals(message, assertFailsWith<WrongApp> { named.build() }.message)
        val none = OrbelApp().apply { versions(0) }
        none.domains()
        assertEquals("app.versions: the last version is a whole number from 1, not 0.", assertFailsWith<WrongApp> { none.build() }.message)
    }
}
