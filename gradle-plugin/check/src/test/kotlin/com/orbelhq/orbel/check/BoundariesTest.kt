package com.orbelhq.orbel.check

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test

class BoundariesTest {
    @TempDir
    lateinit var folder: Path

    private val shop by lazy { Shop(folder) }

    @Test
    fun `refuses what a domain keeps for itself to the infrastructure and to the interfaces of another one`() {
        shop.writeUsers()
        shop.write("orders/infrastructure/SqlOrders.kt", "import shop.users.UserService", "class SqlOrders")
        shop.write("orders/interfaces/OrderRoutes.kt", "import shop.orders.infrastructure.SqlOrders", "import shop.users.toResponse")
        shop.write(
            "bills/infrastructure/SqlBills.kt",
            "import shop.orders.infrastructure.SqlOrders",
            "import shop.orders.interfaces.OrderRoutes",
        )
        shop.write("bills/application/Pay.kt", "import shop.users.UserResponse")
        shop.assertRefused(
            "Pay.kt:2" to "application may not use shop.users.UserResponse",
            "SqlBills.kt:2" to "SqlOrders is refused here: it belongs to orders, whose service another domain calls.",
            "SqlBills.kt:3" to "infrastructure may not use shop.orders.interfaces.OrderRoutes",
            "OrderRoutes.kt:2" to "interfaces may not use shop.orders.infrastructure.SqlOrders",
            "OrderRoutes.kt:3" to "it belongs to users",
        )
    }

    @Test
    fun `refuses what a domain keeps for itself to a service and to a seed`() {
        shop.writeUsers()
        shop.write("orders/domain/Order.kt", "class Order {\nenum class Status\n}")
        shop.write(
            "posts/PostService.kt",
            "import shop.users.User\nimport shop.orders.infrastructure.SqlOrders\nimport shop.orders.domain.Order.Status",
        )
        shop.write("database/seeds/Orders.kt", "import shop.orders.infrastructure.SqlOrders\nimport shop.users.UserController")
        shop.assertRefused(
            "Orders.kt:2" to "it belongs to orders",
            "Orders.kt:3" to "it belongs to users",
            "PostService.kt:3" to "it belongs to orders",
        )
    }

    @Test
    fun `lets a module bind every layer, and open no table`() {
        shop.write(
            "orders/infrastructure/SqlOrders.kt",
            "import $ORBEL.database.Database\nclass SqlOrders(database: Database) {",
            "private val table = app.table<Row, Long>(\"orders\")",
            "}",
        )
        shop.write("orders/interfaces/OrderController.kt", "class OrderController")
        shop.write(
            "orders/OrderModule.kt",
            "import shop.orders.interfaces.OrderController\nimport shop.orders.infrastructure.SqlOrders\nimport $ORBEL.http.ProblemType",
            "fun orderModule(app: App) {\nSqlOrders(app.database)\napp.table<Row, Long>(\"orders\")\n}",
        )
        shop.write("orders/OrderService.kt", "import shop.orders.interfaces.OrderController\nimport shop.orders.infrastructure.SqlOrders")
        shop.assertRefused(
            "OrderModule.kt:7" to "the tables are opened here",
            "OrderService.kt:2" to "a file of the role Service does not know the interfaces of its domain.",
        )
    }

    @Test
    fun `lets bootstrap serve the webhooks of a domain, and neither its entry nor a table`() {
        shop.writeUsers()
        shop.write("orders/domain/OrderError.kt", "class OrderError")
        shop.write(
            "bootstrap/App.kt",
            "import shop.orders.domain.OrderError\nimport shop.users.UserService\nimport shop.users.userRoutes",
            "class SharedService\nfun configure(app: OrbelApp) {\napp.checks { database.query(\"SELECT 1\") }\n}",
        )
        shop.assertRefused(
            "App.kt:3" to "UserService is refused here: Orbel serves the entry of each domain",
            "App.kt:4" to "userRoutes is refused here",
            "App.kt:7" to "the tables are opened here",
        )
    }

    @Test
    fun `keeps the domains out of a middleware of all of them`() {
        shop.writeUsers()
        shop.write("tools/Clock.kt", "class Clock")
        shop.write(
            "bootstrap/middleware/Known.kt",
            "import shop.tools.Clock\nimport shop.users.User\nimport shop.users.userRoutes\nimport $ORBEL.data.Table",
        )
        shop.assertRefused(
            "Known.kt:3" to "User is refused here: a middleware of bootstrap/ is for every domain",
            "Known.kt:5" to "data.Table is refused here",
        )
    }
}
