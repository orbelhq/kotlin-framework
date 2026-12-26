package com.orbelhq.orbel.check

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test

class StoresTest {
    @TempDir
    lateinit var folder: Path

    private val shop by lazy { Shop(folder) }

    /** The lines of a service that show what it holds. */
    private fun assertShown(
        code: String,
        vararg lines: Pair<Int, String>,
    ) {
        shop.write("posts/PostService.kt", "import $ORBEL.data.Table", "import $ORBEL.foundation.OrbelApp", code)
        shop.assertRefused(*lines.map { (line, part) -> "PostService.kt:$line" to part }.toTypedArray())
    }

    @Test
    fun `asks a service to write the type of what it gives`() {
        assertShown(
            "class PostService(app: OrbelApp) {\nprivate val kept = app.table<Post, Long>(\"posts\")\nfun rows() = kept\n}",
            6 to "write the type",
        )
        assertShown("class PostService(app: OrbelApp) {\nval rows by lazy { app.table<Post, Long>(\"posts\") }\n}", 5 to "write the type")
        assertShown(
            "class PostService(app: OrbelApp) {\nval rows get() = app\nval size = 20\nval name = \"posts\"\n}",
            5 to "write the type",
        )
        assertShown("class PostService(app: OrbelApp) {\nfun all() {\nval kept = app\nfun inner() = kept\n}\nprivate fun rows() = app\n}")
        assertShown("class PostService(app: OrbelApp)\nprivate class Row {\nfun toPost() = Post()\n}")
    }

    @Test
    fun `refuses a type that gives the tables inside another one`() {
        val given = "make this private"
        assertShown("class PostService {\nfun rows(): List<Table<Post, Long>> = kept\n}", 5 to given)
        assertShown("class PostService {\nfun rows(): () -> OrbelApp = { app }\n}", 5 to given)
        assertShown("class PostService {\nsuspend fun <R> read(work: suspend (Table<Post, Long>) -> R): R = work(kept)\n}", 5 to given)
        assertShown("class PostService {\nsuspend fun <R> read(work: OrbelApp.() -> R): R = work(app)\n}", 5 to given)
        assertShown("typealias Rows = Table<Post, Long>", 4 to given)
        assertShown("class PostService {\nfun copy(app: OrbelApp): Int = 1\n}")
    }

    @Test
    fun `follows the files that lead to the tables, however many`() {
        shop.write("posts/PostRows.kt", "import $ORBEL.foundation.OrbelApp", "class PostRows(app: OrbelApp)")
        shop.write("posts/PostSearch.kt", "class PostSearch(private val rows: PostRows)")
        shop.write("posts/PostFacade.kt", "import shop.posts.PostSearch as Search", "class PostFacade(private val search: Search)")
        shop.write("posts/PostLast.kt", "class PostLast(private val facade: shop.posts.PostFacade)")
        shop.write("posts/PostController.kt", "class PostController(private val last: PostLast)")
        shop.assertRefused("PostController.kt:2" to "does not know the store of its domain")
    }

    @Test
    fun `follows what a file keeps to itself`() {
        shop.write(
            "posts/PostRows.kt",
            "import $ORBEL.foundation.OrbelApp",
            "private class Hidden(app: OrbelApp)",
            "fun postRows(): Any = Hidden(app)",
        )
        shop.write("posts/PostController.kt", "class PostController {", "val rows: Any = postRows()", "}")
        shop.assertRefused("PostController.kt:3" to "postRows is refused here")
    }

    @Test
    fun `stops at the service, and leaves the values that stand beside a table`() {
        shop.write(
            "posts/PostRows.kt",
            "import $ORBEL.foundation.OrbelApp",
            "class PostRows(app: OrbelApp)",
            "data class Found(val id: Long)",
            "fun postRows(app: OrbelApp): PostRows = PostRows(app)",
        )
        shop.write("posts/PostService.kt", "class PostService(private val rows: PostRows) {", "fun find(): Found = Found(1)", "}")
        shop.write("posts/PostTeller.kt", "class PostTeller(private val service: PostService)")
        shop.write("posts/PostController.kt", "class PostController(private val teller: PostTeller) {", "fun show(): Found = Found(1)", "}")
        shop.assertRefused()
    }

    /** A domain in layers, with files beside the layers. */
    private fun writeOrders() {
        shop.write("orders/OrderRows.kt", "import $ORBEL.foundation.OrbelApp", "class OrderRows(app: OrbelApp)")
        shop.write(
            "orders/infrastructure/SqlOrders.kt",
            "import $ORBEL.foundation.OrbelApp",
            "class SqlOrders(app: OrbelApp)\nclass LineRow\nfun toRow(): LineRow = LineRow()",
        )
        shop.write("orders/OrderLinks.kt", "import shop.orders.infrastructure.SqlOrders", "class OrderLinks(private val orders: SqlOrders)")
        shop.write("orders/OrderLines.kt", "import shop.orders.infrastructure.LineRow", "class OrderLines(val row: LineRow)")
    }

    @Test
    fun `follows the tables from every file that a request goes through`() {
        writeOrders()
        shop.write("orders/OwnerOnly.kt", "import $ORBEL.http.Middleware", "class OwnerOnly(private val rows: OrderRows)")
        shop.write("orders/interfaces/OrderPage.kt", "import shop.orders.OrderRows")
        shop.write("orders/OrderController.kt", "class OrderController(private val lines: OrderLines, private val links: OrderLinks)")
        shop.write("orders/OrderRoutes.kt", "fun orderRoutes(app: Any): Any = OrderRows(app)")
        shop.write("orders/OrderService.kt", "class OrderService(val rows: OrderRows)")
        shop.assertRefused(
            "OrderController.kt:2" to "OrderLinks is refused here",
            "OrderRoutes.kt:2" to "OrderRows is refused here",
            "OrderService.kt:2" to "make this private",
            "OwnerOnly.kt:3" to "OrderRows is refused here",
            "OrderPage.kt:2" to "does not know the store of its domain",
        )
    }

    @Test
    fun `gives the database only to a class that asks for it`() {
        shop.write("posts/Tools.kt", "class Box<T>(val value: T)", "fun <T> same(value: T): T = value")
        shop.write("posts/PostRows.kt", "import $ORBEL.database.Database", "class PostRows(database: Database)")
        shop.write(
            "posts/PostModule.kt",
            "val a = Box(app.database)",
            "val b = same(app.database)",
            "val c = Tools.same(app.database)",
            "val d = PostRows(app.database)",
        )
        shop.assertRefused(*listOf(2, 3, 4).map { "PostModule.kt:$it" to "the tables are opened here" }.toTypedArray())
    }
}
