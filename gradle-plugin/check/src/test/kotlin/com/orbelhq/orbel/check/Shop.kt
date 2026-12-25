package com.orbelhq.orbel.check

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

internal const val ORBEL: String = "com.orbelhq.orbel"

/** A project of the package `shop`, whose files are in the package of their folder: `users/User.kt` is in `shop.users`. */
internal class Shop(
    private val folder: Path,
) {
    fun write(
        path: String,
        vararg code: String,
    ) {
        val file = folder.resolve(path)
        file.parent.createDirectories()
        val place = listOf("shop") + path.split('/').dropLast(1)
        file.writeText("package ${place.joinToString(".")}\n${code.joinToString("\n")}\n")
    }

    /** A flat domain that keeps every rule. */
    fun writeUsers() {
        write("users/User.kt", "class UserId(val value: Long)", "data class User(val id: UserId, val name: String)")
        write("users/UserParams.kt", "class CreateUserParams(val name: String)")
        write("users/UserResponse.kt", "class UserResponse(val id: Long)", "fun User.toResponse() = UserResponse(id.value)")
        write(
            "users/UserService.kt",
            "import $ORBEL.foundation.OrbelApp",
            "class UserService(private val app: OrbelApp) {\nprivate val table = app.table<User, UserId>(\"users\")",
            "suspend fun create(params: CreateUserParams): User = table.create(User(UserId(0), params.name))\n}",
        )
        writeEntry()
    }

    private fun writeEntry() {
        write(
            "users/UserController.kt",
            "import $ORBEL.routing.Created",
            "class UserController(private val service: UserService) {",
            "suspend fun create(params: CreateUserParams) = Created(service.create(params).toResponse())\n}",
        )
        write(
            "users/UserRoutes.kt",
            "import $ORBEL.foundation.OrbelApp\nimport $ORBEL.routing.routes",
            "fun userRoutes(app: OrbelApp) = routes { post(\"/users\") { handle(UserController(UserService(app))::create) } }",
        )
    }

    /** What the check finds, as `UserService.kt:3` and a part of the message. */
    fun assertRefused(vararg expected: Pair<String, String>) {
        val found = check(Project("shop", listOf(Folder(folder))))
        assertEquals(expected.map { it.first }, found.map { "${it.file.name}:${it.line}" }, found.joinToString("\n"))
        expected.zip(found).forEach { (part, finding) -> assertContains(finding.message, part.second) }
    }
}
