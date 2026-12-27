package com.orbelhq.orbel.console

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.CreatePost
import com.orbelhq.orbel.routing.Created
import com.orbelhq.orbel.routing.ListPosts
import com.orbelhq.orbel.routing.PostId
import com.orbelhq.orbel.routing.PostResponse
import com.orbelhq.orbel.routing.post
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val ROUTES = """package shop.bootstrap

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.OrbelApp

fun api(config: Config): OrbelApp {
    val app = createApp(config)
    app.version(1)
    return app
}
"""

class ConsoleTest {
    private val root = Files.createTempDirectory("orbel").toRealPath()
    private val printed = mutableListOf<String>()
    private val errors = mutableListOf<String>()
    private var declare: OrbelApp.() -> Unit = {}

    private val config by lazy {
        Config(database = DatabaseConfig("sqlite:$root/shop.sqlite"), cachePath = "$root/cache", logger = Journal())
    }

    private val workspace by lazy { Workspace(root, { config }) { OrbelApp(it).apply(declare) } }

    private suspend fun run(line: String): Int =
        Console(workspace, commands, Terminal(printed::add, errors::add)).run(line.split(' ').filter(String::isNotEmpty))

    private suspend fun json(line: String): JsonElement {
        assertEquals(0, run("$line --json"), "$errors")
        return Json.parseToJsonElement(printed.last())
    }

    private suspend fun assertRefused(
        code: Int,
        message: String,
        line: String,
    ) {
        assertEquals(code, run(line))
        assertEquals(message, errors.last())
    }

    @Test
    fun `lists its commands`() =
        waiting {
            assertEquals(0, run("list"))
            assertContains(printed.last(), "  make resource               Create a flat domain")
            assertEquals("\"about\"", "${json("list").at("commands.0.name")}")
        }

    @Test
    fun `says what is wrong in a line`() =
        waiting {
            assertRefused(2, "Unknown command \"fly away\": run orbel list.", "fly away")
            assertRefused(2, "{\"error\":\"Unknown command \\\"fly\\\": run orbel list.\"}", "fly --json")
            assertRefused(2, "Name one migration: make migration create_posts.", "make migration")
            assertRefused(2, "Name one file: openapi openapi.json.", "openapi a.json b.json")
            assertRefused(2, "orbel migrate takes nothing more, not \"statsu\".", "migrate statsu")
        }

    @Test
    fun `lets a cancellation go on, and names an error without a message`() =
        waiting {
            val stops = Command("stop", "") { throw CancellationException("stop") }
            val fails = Command("fail", "") { throw IllegalStateException() }
            val console = Console(workspace, listOf(stops, fails), Terminal(printed::add, errors::add))
            assertFailsWith<CancellationException> { console.run(listOf("stop")) }
            assertEquals(1, console.run(listOf("fail")))
            assertEquals("java.lang.IllegalStateException", errors.last())
        }

    @Test
    fun `describes the project`() =
        waiting {
            declare = {
                version(
                    2,
                    routes {
                        get("/posts") {
                            summary = "List the posts"
                            handle { _: ListPosts -> listOf(post) }
                        }
                        post("/posts/{id:int}/copy") { handle { _: PostId, sent: CreatePost -> Created(PostResponse(8, sent.title)) } }
                    },
                )
                routes(routes { post("/webhooks") { handle { _: Call -> } } })
            }
            assertEquals("sqlite" to "3", json("about").let { it.at("database").toString().trim('"') to "${it.at("routes")}" })
            assertEquals(0, run("routes"))
            assertContains(printed.last(), "GET     /v2/posts                List the posts")
            val described = json("routes").at("routes")
            assertEquals(listOf("2", "2", "null"), described.jsonArray.map { "${it.at("version")}" })
            assertEquals("""["id","title"]""", "${described.at("1.input.required")}")
            assertEquals("""["id","-id"]""", "${described.at("0.input.properties.sort.enum")}")
        }

    @Test
    fun `prints the document of the routes, or writes it`() =
        waiting {
            assertEquals("\"3.1.0\"", "${json("openapi").at("openapi")}")
            assertEquals(0, run("openapi api.json"))
            assertEquals(json("openapi"), Json.parseToJsonElement(root.resolve("api.json").readText()))
        }

    @Test
    fun `applies the migrations, once`() =
        waiting {
            assertEquals(0, run("make migration create_posts"))
            assertEquals("Created: database/migrations/0001_create_posts.sql", printed.last())
            assertEquals(0, run("make migration idempotency"))
            assertRefused(
                1,
                "database/migrations/0002_create_idempotency_keys.sql exists already: nothing was written.",
                "make migration idempotency",
            )
            assertEquals("null", "${json("migrate status").at("migrations.0.applied_at")}")
            assertEquals(0, run("migrate status"))
            assertContains(printed.last(), "0001_create_posts.sql             pending")
            assertEquals(0, run("migrate"))
            assertEquals("Applied: 0001_create_posts.sql\nApplied: 0002_create_idempotency_keys.sql", printed.last())
            assertEquals(0, run("migrate"))
            assertEquals("Nothing to migrate.", printed.last())
        }

    @Test
    fun `fills the tables, all the rows or none`() =
        waiting {
            assertEquals(0, run("db seed"))
            assertContains(printed.last(), "Nothing to seed")
            declare = {
                seeds({ seeder ->
                    seeder.add("posts", 2) { fake, number ->
                        seeder.app.database.execute("INSERT INTO posts VALUES (?, ?)", number, fake.word())
                    }
                })
            }
            config.database.let { database ->
                com.orbelhq.orbel.database.Database(database).use {
                    it.execute("CREATE TABLE posts (id INTEGER PRIMARY KEY, word TEXT)")
                }
            }
            assertEquals("""{"seeded":{"posts":2}}""", "${json("db seed")}")
            assertEquals(1, run("db seed"))
        }

    @Test
    fun `empties the cache`() =
        waiting {
            assertEquals(0, run("cache clear"))
            assertEquals(0, run("cache prune"))
            assertEquals(listOf("Cache cleared.", "Expired entries deleted."), printed)
        }

    @Test
    fun `checks the project with its Gradle, in its folder`() =
        waiting {
            val gradle = root.resolve("gradlew")
            gradle.writeText("#!/bin/sh\n[ ! -e broken ]\n")
            gradle.toFile().setExecutable(true)
            assertEquals("""{"passed":true}""", "${json("check")}")
            root.resolve("broken").writeText("")
            assertEquals(1, run("check"))
            assertEquals("The check failed.", printed.last())
        }

    private fun writeRoutes() {
        root.resolve("bootstrap").createDirectories()
        root.resolve(ROUTES_FILE).writeText(ROUTES)
    }

    @Test
    fun `writes a domain, and lists it in the last version`() =
        waiting {
            writeRoutes()
            val written = json("make resource OrderLine name:string in_stock:boolean sold_at:datetime code:uuid")
            assertEquals("\"Create its table: ./orbel migrate\"", "${written.at("next")}")
            assertEquals(9, written.at("files").jsonArray.size)
            assertEquals(0, run("make domain Buddy email:email --layered"), "$errors")
            val routes = root.resolve(ROUTES_FILE).readText()
            assertContains(routes, "    app.version(\n        1,\n        orderLineRoutes(app),\n        buddyModule(app),\n    )\n")
            assertContains(routes, "import com.orbelhq.orbel.foundation.OrbelApp\nimport shop.buddies.buddyModule\n")
            val params = root.resolve("src/main/kotlin/orderlines/OrderLineParams.kt").readText()
            assertContains(params, "val inStock: Boolean? = null,")
            assertContains(params, "serialization.Serializable\nimport kotlin.time.Instant\nimport kotlin.uuid.Uuid\n\n/** What")
            val layer = root.resolve("src/main/kotlin/buddies/interfaces/BuddyRoutes.kt").readText()
            assertContains(layer, "package shop.buddies.interfaces\n")
            val table = root.resolve("database/migrations/0002_create_buddies.sql").readText()
            assertContains(table, "CREATE TABLE \"buddies\" (\n    id VARCHAR(36) PRIMARY KEY")
        }

    @Test
    fun `leaves a domain that exists as it is`() =
        waiting {
            writeRoutes()
            assertEquals(0, run("make resource OrderLine name:string"))
            assertRefused(
                1,
                "src/main/kotlin/orderlines/OrderLineService.kt exists already: nothing was written.",
                "make resource OrderLine name:string",
            )
        }

    @Test
    fun `refuses a domain that it cannot write, and writes nothing`() =
        waiting {
            val name = "is no name of a model: write it as Product or ProductLine, in 20 characters at most."
            assertRefused(2, "\"product\" $name", "make resource product")
            assertRefused(2, "\"CustomerSubscriptions\" $name", "make resource CustomerSubscriptions")
            assertRefused(2, "The name List is taken by Kotlin or by Orbel: say what it is in your domain.", "make resource List")
            assertRefused(2, "Add --layered, or write a flat domain with make resource.", "make domain Box a:url")
            assertEquals(false, root.resolve("src").exists())
        }

    @Test
    fun `refuses a field that it cannot write, and writes nothing`() =
        waiting {
            assertRefused(2, "Give one field or more, such as name:string.", "make resource Box")
            assertRefused(2, "Two fields have the same name.", "make resource Box a:url a:uuid")
            val types = "string, email, url, uuid, datetime, integer, number, boolean"
            assertRefused(2, "Write the field \"a:text\" as name:type, with $types.", "make resource Box a:text")
            val field = "is no name of a field: write it as price or in_stock. The id is given."
            assertRefused(2, "\"id\" $field", "make resource Box id:string")
            assertRefused(2, "\"inStock\" $field", "make resource Box inStock:string")
            val version = "A domain in layers has a version, for its ETag: give the field \"version\" another name."
            assertRefused(2, version, "make domain Box version:integer --layered")
            assertEquals(false, root.resolve("src").exists())
        }

    @Test
    fun `refuses a list of routes that it cannot read`() {
        assertContains(assertFailsWith<IllegalStateException> { RoutesFile("fun api() {}") }.message.orEmpty(), "package app.bootstrap")
        listOf("", "app.version(1)\n    app.version(NEXT, users(app))").forEach { calls ->
            val unread = ROUTES.replace("app.version(1)", calls)
            assertContains(
                assertFailsWith<IllegalStateException> { RoutesFile(unread) }.message.orEmpty(),
                "app.version(1, userRoutes(app))",
            )
        }
    }

    @Test
    fun `adds a domain to the version that has the highest number, on one line or not`() {
        val written = "app.version(2, users(app, sessions), orders(app))\n    app.version(\n        1,\n        users(app),\n    )"
        val file = RoutesFile(ROUTES.replace("app.version(1)", written))
        assertEquals(2, file.version)
        val lines = listOf("2", "users(app, sessions)", "orders(app)", "books(app)").joinToString("") { "        $it,\n" }
        assertContains(file.with("books", "books"), "    app.version(\n$lines    )\n    app.version(\n        1,\n")
    }
}
