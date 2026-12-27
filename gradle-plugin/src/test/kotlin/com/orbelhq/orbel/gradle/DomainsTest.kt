package com.orbelhq.orbel.gradle

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val API = """package shop.bootstrap

import shop.orders.orderModule as orders_orderModule
import shop.orders.orderRoutesV2 as orders_orderRoutesV2
import shop.users.userRoutes as users_userRoutes
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.Domain
import com.orbelhq.orbel.foundation.Entry
import com.orbelhq.orbel.foundation.OrbelApp

/** The API: what `configure` of bootstrap/App.kt adds, then the domains. The build writes this file. */
fun api(config: Config): OrbelApp {
    val app = OrbelApp(config)
    configure(app)
    app.domains(
        Domain(Entry(1, "orders.orderModule", ::orders_orderModule), Entry(2, "orders.orderRoutesV2", ::orders_orderRoutesV2)),
        Domain(Entry(1, "users.userRoutes", ::users_userRoutes)),
    )
    return app
}
"""

class DomainsTest {
    @TempDir
    lateinit var folder: File

    /** Runs the task of a project that has these files, and gives what it writes. */
    private fun write(
        sources: String,
        files: List<String>,
    ): String {
        val home = folder.resolve(sources)
        files.forEach { path -> home.resolve("src/main/kotlin/$path.kt").apply { parentFile.mkdirs() }.writeText("") }
        val project = ProjectBuilder.builder().withProjectDir(home.apply { mkdirs() }).build()
        project.group = "shop"
        project.pluginManager.apply("com.orbelhq.orbel")
        val written = home.resolve("build/generated/orbel").apply { mkdirs() }
        (project.tasks.getByName("orbelDomains") as ListDomains).write()
        return written.resolve("Api.kt").readText()
    }

    private fun assertRefused(
        message: String,
        vararg files: String,
    ) {
        assertEquals(message, assertFailsWith<GradleException> { write("${message.hashCode()}", files.toList()) }.message)
    }

    @Test
    fun `serves the module of a domain in place of its routes, and leaves a folder that answers nobody`() {
        val orders = listOf("orders/OrderRoutes", "orders/OrderModule", "orders/OrderRoutesV2", "orders/interfaces/OrderRoutes")
        val others = listOf("Main", "users/UserRoutes", "users/UserController", "money/Money", "payments/PaymentWebhooks")
        val files = orders + others + "payments/PaymentController"
        assertEquals(API, write("short", files))
        assertEquals(API, write("whole", files.map { "shop/$it" }))
        assertEquals(API, write("mixed", files.map { if ("Routes" in it) it else "shop/$it" }))
    }

    @Test
    fun `serves a project that has no domain yet`() {
        assertContains(write("empty", emptyList()), "    app.domains(\n    )\n")
    }

    @Test
    fun `says which file to write`() {
        listOf("UserRoutesV1", "UserRoutesv2", "UserRoutes2", "UserRoutesV", "UserV2Routes").forEach { name ->
            val message = "users/$name.kt names no version: write UserRoutes.kt for version 1, UserRoutesV2.kt for version 2."
            assertRefused(message, "users/UserRoutes", "users/$name")
        }
        assertRefused("UserRoutes.kt is in no domain: move it to a folder of its own.", "UserRoutes")
        assertRefused(
            "users/AccountRoutes.kt and users/UserRoutes.kt answer in the same version: keep one.",
            "users/UserRoutes",
            "users/AccountRoutes",
        )
        val entry = "write its routes in UserRoutes.kt or its module in OrderModule.kt, right in this folder."
        assertRefused("orders/ has a controller and answers nobody: $entry", "orders/interfaces/OrderController")
    }

    @Test
    fun `refuses what every language refuses`() {
        val text = javaClass.getResource("/domains.json")?.readText()
        val cases = (JsonSlurper().parseText(text) as Map<*, *>)["cases"] as List<*>
        val refused = cases.map { it as Map<*, *> }.filter { it["refused"] == true }
        assertEquals(6, refused.size)
        refused.forEachIndexed { index, case ->
            val files = (case["domains"] as Map<*, *>).flatMap { (domain, written) -> filesOf("$domain", written as List<*>) }
            assertFailsWith<GradleException>("${case["name"]}") { write("$index", files) }
        }
    }

    /** `routes:1` is `UserRoutes.kt`, `routes:V02` is `UserRoutesV02.kt`, and the second file of a role has another name. */
    private fun filesOf(
        domain: String,
        written: List<*>,
    ): List<String> =
        written.mapIndexed { index, said ->
            val (place, version) = "$said:1".split(':')
            val role = place.substringAfterLast('/').replaceFirstChar(Char::uppercase)
            val name =
                (if (index == written.indexOf(said)) "User" else "Other") + role +
                    if (version == "1") "" else "V${version.removePrefix("V")}"
            "$domain/${place.substringBeforeLast('/', "")}/$name"
        }
}
