package com.orbelhq.orbel.console

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.testing.waiting
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

private const val ROUTES = """package app.bootstrap

import app.users.userRoutes
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.OrbelApp
import kotlin.time.Instant

/** The users, whose errors [app.users.userProblems] names. */
fun api(config: Config): OrbelApp {
    val app = OrbelApp(config)
    app.version(1, userRoutes(app))
    app.database.query("app.users.created", 'a', "\"", app.users.User(1))
    return app
}
"""

private const val USER = "package app.users\n\nclass User(val id: Int)\n"

class RootPackageTest {
    private val root = Files.createTempDirectory("orbel").toRealPath()
    private val printed = mutableListOf<String>()
    private val errors = mutableListOf<String>()

    private suspend fun run(line: String): Int {
        val workspace = Workspace(root, ::Config, ::OrbelApp)
        return Console(workspace, commands, Terminal(printed::add, errors::add)).run(line.split(' '))
    }

    private fun write(
        path: String,
        code: String,
    ) {
        val file = root.resolve(path)
        file.parent.createDirectories()
        file.writeText(code)
    }

    private fun writeProject() {
        write("build.gradle.kts", "// The package of every source.\ngroup = \"app\"\n")
        write("bootstrap/Routes.kt", ROUTES)
        write("src/main/kotlin/users/User.kt", USER)
    }

    private fun code(path: String) = root.resolve(path).readText()

    private suspend fun assertRefused(
        code: Int,
        message: String,
        name: String,
    ) {
        assertEquals(code, run("package $name"))
        assertEquals(message, errors.last())
        assertContains(code("build.gradle.kts"), "group = \"app\"")
        assertContains(code("src/main/kotlin/users/User.kt"), "package app.users")
    }

    @Test
    fun `renames the package, and neither the variable nor a text`() =
        waiting {
            writeProject()
            assertEquals(0, run("package shop"), "$errors")
            val renamed = listOf("package app." to "package shop.", "[app." to "[shop.", " app.users.User" to " shop.users.User")
            val written = renamed.fold(ROUTES) { code, (old, new) -> code.replace(old, new) }
            val moved =
                written
                    .replace("import app.users.userRoutes\n", "")
                    .replace("import kotlin", "import shop.users.userRoutes\nimport kotlin")
            assertEquals(moved, code("bootstrap/Routes.kt"))
            assertEquals(USER.replace("app", "shop"), code("src/main/kotlin/users/User.kt"))
            assertEquals("// The package of every source.\ngroup = \"shop\"\n", code("build.gradle.kts"))
        }

    @Test
    fun `renames the examples, and nothing that is built or hidden`() =
        waiting {
            writeProject()
            listOf("build/User.kt", ".hidden/User.kt", "examples/flat/src/main/kotlin/users/User.kt").forEach { write(it, USER) }
            write("tests/unit/Other.kt", "package other\n\nimport kotlin.test.Test\n")
            assertEquals(0, run("package com.acme.shop"), "$errors")
            val updated = listOf("build.gradle.kts", "bootstrap/Routes.kt", "examples/flat/src/main/kotlin/users/User.kt")
            val lines = (updated + "src/main/kotlin/users/User.kt").map { "Updated: $it" }
            assertEquals((lines + "Check the project: ./orbel check").joinToString("\n"), printed.last())
            assertEquals(0, run("package com.acme"), "$errors")
            assertContains(code("src/main/kotlin/users/User.kt"), "package com.acme.users")
        }

    @Test
    fun `refuses a name that the project could not carry, and writes nothing`() =
        waiting {
            writeProject()
            assertRefused(2, "Name one package: package com.acme.shop.", "a b")
            listOf("com.acme.Shop", "com.my_shop", "com..shop", "com.acme.in").forEach {
                assertRefused(2, "\"$it\" is no name of a package: write it as com.acme.shop, without a word that Kotlin reserves.", it)
            }
            assertRefused(2, "The package kotlin is not one of your project: write yours as com.acme.shop.", "kotlin.shop")
            val imported = "The project imports com.orbelhq.orbel.config.Config, that is not its own: the package com would hold it"
            assertRefused(1, "$imported: nothing was written.", "com")
            assertRefused(1, "users is a domain of the project, which needs another name: nothing was written.", "users")
            assertRefused(1, "The package is app already: nothing was written.", "app")
        }

    @Test
    fun `refuses a project that it cannot read, and writes nothing`() =
        waiting {
            writeProject()
            write("src/main/kotlin/app/posts/Post.kt", "package app.posts\n")
            val repeated = "The folder of src/main/kotlin/app/posts/Post.kt repeats the package app, move its files out first"
            assertRefused(1, "$repeated: nothing was written.", "shop")
            write("build.gradle.kts", "group = \"other\"\n")
            assertEquals(1, run("package shop"))
            assertEquals("No source is in the package other, the group of build.gradle.kts: nothing was written.", errors.last())
            write("build.gradle.kts", "")
            assertEquals(1, run("package shop"))
            assertEquals("build.gradle.kts has no line group = \"app\": nothing was written.", errors.last())
        }
}
