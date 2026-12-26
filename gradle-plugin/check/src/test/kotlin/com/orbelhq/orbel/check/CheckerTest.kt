package com.orbelhq.orbel.check

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class CheckerTest {
    @TempDir
    lateinit var folder: Path

    private fun write(
        path: String,
        code: String,
    ) {
        val file = folder.resolve(path)
        file.parent.createDirectories()
        file.writeText(code.trimIndent() + "\n")
    }

    private fun messages(isTest: Boolean = false) = check(Project("shop", listOf(Folder(folder, isTest = isTest)))).map { it.message }

    private fun assertRefused(vararg parts: String) {
        val found = messages()
        assertEquals(parts.size, found.size, found.toString())
        parts.zip(found).forEach { (part, message) -> assertContains(message, part) }
    }

    @Test
    fun `accepts a pure domain`() {
        write(
            "orders/domain/Order.kt",
            """
            package shop.orders.domain
            import java.time.Instant
            import shop.orders.domain.values.Amount
            data class Order(val at: Instant, val amount: Amount)
            """,
        )
        assertRefused()
    }

    @Test
    fun `refuses a library, a file and Orbel in a domain and in the packages inside it`() {
        write("orders/domain/Order.kt", "package shop.orders.domain\nimport java.net.URI\nval a: URI? = null")
        write(
            "orders/domain/values/A.kt",
            "package shop.orders.domain.values\nimport com.orbelhq.orbel.domain.Refusal\nval b: Refusal? = null",
        )
        write("orders/domain/values/B.kt", "package shop.orders.domain.values\nval c = java.io.File(\"a\")")
        write("orders/domain/values/C.kt", "package shop.orders.domain.values\nval d: `java`.net.URI? = null")
        write(
            "orders/domain/values/D.kt",
            "package shop.orders.domain.values\nimport kotlinx.serialization.Serializable\nimport kotlin.io.println",
        )
        assertRefused(
            "domain may not use java.net.URI",
            "domain may not use com.orbelhq.orbel.domain.Refusal",
            "domain may not use java.io.File",
            "domain may not use java.net.URI",
            "domain may not use kotlinx.serialization.Serializable",
            "domain may not use kotlin.io.println",
        )
    }

    @Test
    fun `refuses what a domain reaches without an import`() {
        write(
            "orders/domain/values/E.kt",
            "package shop.orders.domain.values\nfun e() {\nprintln(1)\nSystem.getenv()\nClass.forName(\"A\")\nokhttp3.OkHttpClient()\n}",
        )
        write("orders/domain/values/F.kt", "package shop.orders.domain.values\nimport java.util.concurrent.ConcurrentHashMap")
        assertRefused(
            "domain may not use kotlin.io.println",
            "domain may not use java.lang.System.getenv",
            "domain may not use java.lang.Class.forName",
            "domain may not use okhttp3.OkHttpClient()",
            "domain may not use java.util.concurrent.ConcurrentHashMap",
        )
    }

    @Test
    fun `lets each layer use only those inside it`() {
        write("orders/domain/A.kt", "package shop.orders.domain\nimport shop.orders.application.Pay\nimport shop.users.domain.User")
        write(
            "orders/application/A.kt",
            "package shop.orders.application\nimport shop.orders.infrastructure.Sql\nimport java.sql.Connection",
        )
        write("orders/interfaces/A.kt", "package shop.orders.interfaces\nimport shop.orders.infrastructure.Sql\nimport java.sql.Connection")
        write(
            "orders/infrastructure/A.kt",
            "package shop.orders.infrastructure\nimport shop.orders.interfaces.Routes\nimport java.sql.Connection",
        )
        write("orders/OrderModule.kt", "package shop.orders\nimport shop.orders.infrastructure.Sql")
        assertRefused(
            "application may not use shop.orders.infrastructure.Sql",
            "application may not use java.sql.Connection",
            "domain may not use shop.orders.application.Pay",
            "domain may not use shop.users.domain.User",
            "infrastructure may not use shop.orders.interfaces.Routes",
            "interfaces may not use shop.orders.infrastructure.Sql",
            "interfaces may not use java.sql.Connection",
        )
    }

    @Test
    fun `refuses the old name of the interfaces beside the layers, and leaves it free elsewhere`() {
        write("orders/http/A.kt", "package shop.orders.http")
        write("orders/http/infrastructure/A.kt", "package shop.orders.http.infrastructure")
        write("orders/infrastructure/http/A.kt", "package shop.orders.infrastructure.http\nimport java.net.http.HttpClient")
        write("http/A.kt", "package shop.http")
        assertRefused(
            "rename this folder to interfaces/, as the layer.",
            "rename this folder to interfaces/, as the layer.",
        )
    }

    @Test
    fun `lets a use case suspend, and keeps it and the controller from the libraries of the storage`() {
        write(
            "orders/application/A.kt",
            "package shop.orders.application\nimport kotlinx.coroutines.async\nimport kotlin.uuid.Uuid\nimport org.sqlite.SQLiteDataSource",
        )
        write(
            "orders/interfaces/A.kt",
            "package shop.orders.interfaces\nimport com.orbelhq.orbel.routing.Routes\nimport com.orbelhq.orbel.foundation.OrbelApp",
        )
        assertRefused("application may not use org.sqlite.SQLiteDataSource", "interfaces may not use com.orbelhq.orbel.foundation.OrbelApp")
    }

    @Test
    fun `tells a value from a package of the same name`() {
        write("database/Seeds.kt", "package shop.database\nimport shop.users.UserService")
        write(
            "users/UserService.kt",
            """
            package shop.users
            class UserService(private val shop: App) {
                fun a() = shop.database.query("SELECT 1")
                fun b(io: Ports) = io.serial.first.name
                fun c() { val com = Ports(); com.serial.first.close() }
            }
            val d = listOf(1).map { shop: App -> shop.database.query("SELECT 1") }
            fun e() { for (shop in apps) shop.database.close() }
            """,
        )
        assertRefused()
        write("users/UserStore.kt", "package shop.users\nfun find(shop: App): shop.database.Row = shop.database.row()")
        assertRefused("database and users use each other", "users and database use each other")
    }

    @Test
    fun `refuses Java, which no rule reads`() {
        write("orders/domain/Hidden.java", "class Hidden {}")
        assertRefused("write this file in Kotlin")
    }

    @Test
    fun `leaves the layers to a test`() {
        write("orders/domain/OrderTest.kt", "package shop.orders.domain\nimport java.net.URI\nval a: URI? = null")
        assertEquals(emptyList(), messages(isTest = true))
    }

    @Test
    fun `refuses what turns a check off, and a missing value that is hidden`() {
        write("A.kt", "@file:Suppress(\"all\")\npackage shop\nimport kotlin.Suppress as Quiet\n// ktlint-disable\nfun a(b: String?) = b!!")
        assertRefused("not turned off", "not turned off", "not turned off", "`!!` hides")
    }

    @Test
    fun `refuses a cancellation that is caught`() {
        write(
            "A.kt",
            """
            package shop
            suspend fun a() { try { b() } catch (error: Exception) { log(error) } }
            suspend fun c() { runCatching { b() } }
            suspend fun d() { retry { try { b() } catch (error: kotlin.Throwable) { log(error) } } }
            suspend fun e() { try { b() } catch (error: Exception) { throw Failed(error) } }
            suspend fun f() { try { b() } catch (error: Exception) { /* ensureActive() */ } }
            fun g() = routes { get("/") { handle { try { b() } catch (error: Exception) { log(error) } } } }
            """,
        )
        assertRefused(*Array(6) { "a cancellation is caught" })
    }

    @Test
    fun `accepts a cancellation that goes on`() {
        write(
            "A.kt",
            """
            package shop
            suspend fun a() { try { b() } catch (error: Exception) { log(error); throw error } }
            suspend fun c() { try { b() } catch (error: CancellationException) { throw error } catch (error: Exception) { log(error) } }
            suspend fun d() { try { b() } catch (error: Exception) { currentCoroutineContext().ensureActive() } }
            suspend fun e() { try { b() } catch (error: SQLException) { log(error) } }
            fun f() { try { b() } catch (error: Exception) { log(error) } }
            fun g() = listOf(1).map { runCatching { it } }
            """,
        )
        assertRefused()
    }

    @Test
    fun `counts the lines of a function, without those of its routes`() {
        val lines = (1..21).joinToString("\n") { "    get(\"/$it\")\n\n    // a comment\n" }
        write("Routes.kt", "package shop\nimport com.orbelhq.orbel.routing.routes\nfun list() = routes {\n$lines}")
        val domains = (1..21).joinToString("\n") { "    users$it(app)," }
        write("Api.kt", "package shop\nfun api() {\napp.version(\n1,\n$domains\n)\n}")
        write("Service.kt", "package shop\nfun work() {\n$lines}")
        write(
            "Handler.kt",
            "package shop\nimport com.orbelhq.orbel.routing.routes\nfun list() = routes {\nget(\"/\") {\nhandle {\n$lines}\n}\n}",
        )
        assertRefused("20 lines at most, not 21", "20 lines at most, not 21")
    }

    @Test
    fun `counts the lines of the code that is in no function`() {
        val lines = (1..21).joinToString("\n") { "    println($it)" }
        write("A.kt", "package shop\nval a = { b: Int ->\n$lines\n}\nval c: Int\nget() {\n$lines\nreturn 1\n}")
        write("B.kt", "package shop\nclass B {\ninit {\n$lines\n}\n}")
        write("C.kt", "package shop\nfun routes(work: () -> Unit) = work()\nfun long() = routes {\n$lines\n}")
        write("D.kt", "package shop\nimport com.orbelhq.orbel.routing.routes\nval list = routes {\n$lines\n}")
        write("E.kt", "package shop\nfun long(app: App) = app.version(1, {\n$lines\n})")
        assertRefused(*Array(5) { "20 lines at most, not" })
    }

    @Test
    fun `counts the lines of a file`() {
        write("A.kt", "package shop\n" + "// line\n".repeat(300))
        write("B.kt", "package shop\n" + "// line\n".repeat(298))
        assertRefused("a file has 300 lines at most, not")
    }

    @Test
    fun `asks for the package of the folder`() {
        write("users/User.kt", "package shop.user\nclass User")
        write("NoPackage.kt", "class User")
        write("shopping/Cart.kt", "package shop.shopping\nclass Cart")
        write("shop/carts/Cart.kt", "package shop.carts\nclass Cart")
        assertRefused("the package of this folder is shop.", "the package of this folder is shop.users")
    }

    @Test
    fun `refuses modules that use each other, even through a third one`() {
        write("a/A.kt", "package shop.a\nimport shop.b.B\nimport shop.d.D\nimport shop.Name")
        write("b/B.kt", "package shop.b\nval c = shop.c.C()")
        write("c/C.kt", "package shop.c\nimport shop.a.A")
        write("d/D.kt", "package shop.d\nclass D")
        assertRefused("a and b use each other", "b and c use each other", "c and a use each other")
    }

    @Test
    fun `refuses a setting that changes the style`() {
        write(".editorconfig", "[*.kt]\nindent_size = 4\nKTLINT_standard_import-ordering = disabled\n# a comment\n\nindent_style = unset")
        write("a/.editorconfig", "[*.kt]\nmax_line_length = 400")
        assertRefused(*Array(3) { "the style is that of Orbel" })
        val source = Project("shop", listOf(Folder(folder.resolve("src"))))
        assertEquals(listOf(3, 6).map { folder.resolve(".editorconfig") to it }, check(source).map { it.file to it.line })
    }

    @Test
    fun `refuses what it cannot read`() {
        write("A.kt", "package shop\nfun (")
        assertContains(messages().first(), "the check does not read this")
    }

    @Test
    fun `reads its arguments, and skips a folder that does not exist`() {
        val project = projectOf(listOf("shop", "main:database.seeds:/tmp/orbel-none", "test::/tmp/orbel-none"))
        assertEquals(listOf("database.seeds" to false, "" to true), project.folders.map { it.prefix to it.isTest })
        assertEquals(emptyList(), check(project))
        assertEquals("a.kt:3: no", Finding(Path.of("a.kt"), 3, "no").toString())
    }
}
