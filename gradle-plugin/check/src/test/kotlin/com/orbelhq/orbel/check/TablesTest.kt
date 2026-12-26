package com.orbelhq.orbel.check

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test

class TablesTest {
    @TempDir
    lateinit var folder: Path

    private val shop by lazy { Shop(folder) }

    /** The lines of the routes of the posts, after their package, that open a table. */
    private fun assertOpened(
        code: String,
        vararg lines: Int,
    ) {
        shop.write("posts/PostRoutes.kt", code)
        shop.assertRefused(*lines.map { "PostRoutes.kt:$it" to "the tables are opened here" }.toTypedArray())
    }

    @Test
    fun `refuses a table to the routes, whatever holds the application`() {
        assertOpened("fun a(app: App) = app.table<Post, Long>(\"posts\")", 2)
        assertOpened("fun a(config: App) = with(config) {\ntable<Post, Long>(\"posts\")\n}", 3)
        assertOpened("fun table(name: String) = name\nfun App.a() = table<Post, Long>(\"posts\")", 3)
        assertOpened("fun a(app: App) = app.replica.table<Post, Long>(\"posts\")", 2)
    }

    @Test
    fun `refuses the database to the routes, however they write it`() {
        assertOpened("suspend fun a(app: App) = app.database.query(\"SELECT 1\")", 2)
        assertOpened("suspend fun a(config: App) = config.database.query(\"SELECT 1\")", 2)
        assertOpened("fun a(app: App) {\nval kept = app.database\nval read = app.replica\n}", 3, 4)
        assertOpened("suspend fun App.a() = database.query(\"SELECT 1\")", 2)
        assertOpened("val a = App::database", 2)
        assertOpened("fun a(app: App?) = app?.database?.query(\"SELECT 1\")", 2)
    }

    @Test
    fun `refuses to give the database to what gives it back`() {
        assertOpened("fun a(app: App) = with(app.database) { query(\"SELECT 1\") }", 2)
        assertOpened("fun a(app: App) = listOf(app.database).first()", 2)
        assertOpened("fun a(app: App) = run { b(app.database) }\nprivate fun <T> b(value: T) = value", 2)
        assertOpened("import kotlin.collections.listOf as Posts\nfun a(app: App) = Posts(app.database)", 3)
        assertOpened("fun a(app: App) = java.util.List.of(app.database)", 2)
    }

    @Test
    fun `lets the routes give the application, its database and the settings`() {
        shop.write("posts/PostService.kt", "import $ORBEL.foundation.Replica\nclass PostService(replica: Replica)")
        assertOpened(
            "import $ORBEL.session.DatabaseSessions\nimport shop.tools.Tools\nfun a(app: App, database: String, replica: Boolean) {\n" +
                "PostService(app.replica)\nDatabaseSessions(app.database)\nlog(app.config.database.url)\n" +
                "log(database, replica)\nlog(database = 1)\nval b = shop.database.Name\n}",
        )
    }

    @Test
    fun `reads the whole name of a class as its import`() {
        shop.write(
            "posts/PostService.kt",
            "import $ORBEL.foundation.Replica\nclass PostService(replica: Replica) {\nclass Rows(replica: Replica)\n}",
        )
        assertOpened(
            "import shop.posts.PostService.Rows\nfun a(app: App) {\n$ORBEL.session.DatabaseSessions(app.database)\n" +
                "shop.posts.PostService(app.replica)\nshop.posts.PostService.Rows(app.replica)\nRows(app.replica)\n" +
                "PostService.Rows(app.replica)\n$ORBEL.session\n.DatabaseSessions(app.database)\n}",
        )
    }

    @Test
    fun `refuses to give the database to a whole name that gives it back`() {
        shop.write(
            "posts/PostService.kt",
            "import $ORBEL.data.Database\nclass PostService(base: Database) {\ncompanion object { fun of(base: Database) = base }\n}",
        )
        assertOpened("fun a(app: App) = shop.posts.PostService.of(app.database)", 2)
        assertOpened("import shop.posts.PostService.Companion.of\nfun a(app: App) = of(app.database)", 3)
        assertOpened("fun a(app: App) = $ORBEL.routing.Created(app.database).body", 2)
        assertOpened("import $ORBEL.routing.Created\nfun a(app: App) = Created(app.database).body", 3)
        assertOpened("fun a(app: App) = $ORBEL.session.DatabaseSessions(app.database).with(app.database)", 2)
        assertOpened("fun a(app: App, com: Shop) = com.orbelhq.orbel.session.DatabaseSessions(app.database)", 2)
    }

    @Test
    fun `refuses the storage to the controller, by any library`() {
        shop.write("posts/PostController.kt", "import $ORBEL.foundation.OrbelApp\nimport org.jooq.DSLContext\nimport $ORBEL.data.Table")
        shop.write("orders/interfaces/OrderController.kt", "import org.postgresql.Driver")
        shop.assertRefused(
            "OrderController.kt:2" to "interfaces may not use org.postgresql.Driver",
            "PostController.kt:2" to "OrbelApp is refused here: only the service",
            "PostController.kt:3" to "org.jooq.DSLContext is refused here",
            "PostController.kt:4" to "data.Table is refused here",
        )
    }

    @Test
    fun `refuses to show the storage of a service`() {
        shop.write(
            "posts/PostService.kt",
            "import $ORBEL.data.Table\nimport $ORBEL.foundation.OrbelApp",
            "class PostService(val app: OrbelApp, private val own: OrbelApp) {",
            "val rows = app.table<Post, Long>(\"posts\")\nval base = app.database\nprivate val kept = app.table<Post, Long>(\"posts\")",
            "fun all(): Table<Post, Long>? = kept\nfun more(): $ORBEL.data.Table<Post, Long> = kept",
            "fun count(): Int { val local = app.database; return 1 }\n}",
        )
        shop.write("orders/domain/Seat.kt", "class Table\nclass Seat(val table: Table)")
        shop.assertRefused(
            "PostService.kt:4" to "make this private",
            "PostService.kt:5" to "write the type of this",
            "PostService.kt:6" to "write the type of this",
            "PostService.kt:8" to "make this private",
            "PostService.kt:9" to "make this private",
        )
    }

    @Test
    fun `refuses to the controller a file that opens tables, which the service uses`() {
        shop.writeUsers()
        shop.write("users/UserSearch.kt", "import $ORBEL.foundation.OrbelApp\nclass UserSearch(app: OrbelApp)")
        shop.write("users/UserController.kt", "class UserController(val search: UserSearch)")
        shop.write("users/UserService.kt", "class UserService(app: Any, private val search: UserSearch)")
        shop.write("posts/PostService.kt", "import shop.users.UserSearch")
        shop.assertRefused(
            "PostService.kt:2" to "it belongs to users",
            "UserController.kt:2" to "a file of the role Controller does not know the store of its domain.",
        )
    }
}
