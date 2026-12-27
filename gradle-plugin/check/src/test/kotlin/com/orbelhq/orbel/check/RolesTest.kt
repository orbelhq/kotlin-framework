package com.orbelhq.orbel.check

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class RolesTest {
    @TempDir
    lateinit var folder: Path

    private val shop by lazy { Shop(folder) }

    @Test
    fun `accepts a flat domain, what starts it and what fills it`() {
        shop.writeUsers()
        shop.write(
            "bootstrap/App.kt",
            "import shop.database.seeds.seedUsers\nimport shop.payments.paymentWebhooks\nimport $ORBEL.foundation.OrbelApp",
            "fun configure(app: OrbelApp) {\napp.seeds(::seedUsers)\napp.routes(paymentWebhooks(app))\n}",
        )
        shop.write(
            "payments/PaymentWebhooks.kt",
            "import $ORBEL.foundation.OrbelApp\nimport $ORBEL.routing.routes",
            "fun paymentWebhooks(app: OrbelApp) = routes { post(\"/webhooks/payments\") { handle(PaymentService(app)::note) } }",
        )
        shop.write("payments/PaymentService.kt", "class PaymentService(private val app: OrbelApp)")
        shop.write(
            "database/seeds/Users.kt",
            "import shop.users.CreateUserParams\nimport shop.users.UserService",
            "suspend fun seedUsers(seeder: Seeder) = UserService(seeder.app).create(CreateUserParams(\"Ada\"))",
        )
        shop.assertRefused()
    }

    @Test
    fun `refuses the files that a role does not know, which it sees without an import`() {
        shop.writeUsers()
        shop.write(
            "users/User.kt",
            "class UserId(val value: Long)",
            "class User(val id: UserId, val name: String, val shown: UserResponse?)",
        )
        shop.write("users/UserParams.kt", "class CreateUserParams(val name: String, val service: UserService)")
        shop.write("users/UserStats.kt", "class UserStats(val controller: UserController)")
        shop.write("users/UserService.kt", "class UserService {", "fun a(user: User) = user.toResponse()", "val b = User::toResponse", "}")
        shop.write("users/UserController.kt", "class UserController(val service: shop.users.UserService) {", "val a = userRoutes(app)", "}")
        shop.assertRefused(
            "User.kt:3" to "UserResponse is refused here: a file of the role Model does not know the response of its domain.",
            "UserController.kt:3" to "userRoutes is refused here: a file of the role Controller does not know the routes",
            "UserParams.kt:2" to "UserService is refused here: a file of the role Params does not know the service",
            "UserService.kt:3" to "toResponse is refused here: a file of the role Service does not know the response",
            "UserService.kt:4" to "toResponse is refused here",
            "UserStats.kt:2" to "UserController is refused here: only the entry of a domain knows its controller.",
        )
    }

    @Test
    fun `reads the role of an entry whose name says its version`() {
        shop.writeUsers()
        shop.write("users/UserRoutesV2.kt", "import $ORBEL.data.Table\nfun userRoutesV2(app: OrbelApp) = routes { }")
        shop.write("users/UserService.kt", "class UserService {\nval a = userRoutesV2(app)\n}")
        shop.write("users/UserWebhooks.kt", "fun userWebhooks(app: OrbelApp) = routes { }")
        shop.write("users/UserController.kt", "class UserController {\nval a = userWebhooks(app)\n}")
        shop.assertRefused(
            "UserController.kt:3" to "userWebhooks is refused here: a file of the role Controller does not know the webhooks",
            "UserRoutesV2.kt:2" to "data.Table is refused here",
            "UserService.kt:3" to "userRoutesV2 is refused here: a file of the role Service does not know the routes",
        )
    }

    @Test
    fun `reads the names that the file gives another meaning`() {
        shop.writeUsers()
        shop.write(
            "users/UserService.kt",
            "class UserService(val UserController: Int, val shown: Shown) {",
            "val a = UserController + shown.UserResponse",
            "}",
        )
        shop.write(
            "users/UserNotes.kt",
            "import shop.tools.Shown as UserController\nval a: UserController? = null\nval b: Shown.UserResponse? = null",
        )
        shop.write(
            "users/UserView.kt",
            "class UserView {\nprivate class UserResponse\nprivate fun userRoutes() = 1\nval a = userRoutes()\nval b = UserResponse()\n}",
        )
        shop.assertRefused()
    }

    @Test
    fun `does not let a value hide the function of a type`() {
        shop.writeUsers()
        shop.write("users/UserService.kt", "class UserService(val toResponse: () -> Unit) {", "fun a(user: User) = user.toResponse()", "}")
        shop.assertRefused("UserService.kt:3" to "toResponse is refused here")
    }

    @Test
    fun `refuses HTTP to what the controller calls`() {
        shop.writeUsers()
        shop.write(
            "users/User.kt",
            "import $ORBEL.http.HttpProblem\nclass UserId(val value: Long)\nclass User(val id: UserId, val name: String)",
        )
        shop.write("users/UserParams.kt", "import io.ktor.server.application.Application\nclass CreateUserParams(val name: String)")
        shop.write("users/UserJobs.kt", "import $ORBEL.routing.Created\nfun userJobs(app: OrbelApp) = app.table<User, UserId>(\"users\")")
        shop.write("posts/PostResponse.kt", "import $ORBEL.http.Versioned\nimport $ORBEL.http.Request")
        shop.write("posts/PostService.kt", "import $ORBEL.http.Precondition")
        shop.assertRefused(
            "PostResponse.kt:3" to "http.Request is refused here: only the routes, the controller and the module know HTTP.",
            "PostService.kt:2" to "http.Precondition is refused here",
            "User.kt:2" to "http.HttpProblem is refused here",
            "UserJobs.kt:2" to "routing.Created is refused here",
            "UserJobs.kt:3" to "the tables are opened here",
            "UserParams.kt:2" to "io.ktor.server.application.Application is refused here",
        )
    }

    @Test
    fun `refuses a file of any name that knows both HTTP and the tables`() {
        shop.write("posts/OwnerOnly.kt", "import $ORBEL.http.Middleware\nimport $ORBEL.foundation.OrbelApp\nclass OwnerOnly(app: OrbelApp)")
        shop.write(
            "posts/Everything.kt",
            "import $ORBEL.routing.routes\nimport $ORBEL.data.Table\nfun all(app: App) = app.table<Post, Long>(\"posts\")",
        )
        shop.assertRefused("Everything.kt:3" to "data.Table is refused here", "Everything.kt:4" to "the tables are opened here")
    }

    @Test
    fun `reads the role of a file in its name, then in its classes`() {
        shop.write("services/Service.kt", "import $ORBEL.data.Table\nclass Service")
        shop.write(
            "services/ServiceService.kt",
            "import $ORBEL.data.Table\nclass ServiceService\nclass ServiceController\nclass ServiceResponse",
        )
        shop.write("services/Shown.kt", "import $ORBEL.data.Table\nclass Name\nclass ShownController")
        shop.write("services/Stripe.kt", "import $ORBEL.data.Table\nclass Stripe\nclass StripeResponse")
        shop.write("Main.kt", "import $ORBEL.database.Migrations")
        shop.assertRefused(
            "Service.kt:2" to "data.Table is refused here",
            "ServiceService.kt:4" to "ServiceController goes in ServiceController.kt",
            "ServiceService.kt:5" to "ServiceResponse goes in ServiceResponse.kt",
            "Shown.kt:2" to "data.Table is refused here",
        )
    }

    @Test
    fun `leaves the tests and Orbel itself`() {
        shop.write("users/UserController.kt", "import $ORBEL.data.Table")
        assertEquals(emptyList(), check(Project("shop", listOf(Folder(folder, isTest = true)))))
    }
}
