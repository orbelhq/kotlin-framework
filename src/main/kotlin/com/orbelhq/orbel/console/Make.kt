package com.orbelhq.orbel.console

import com.orbelhq.orbel.database.Dialect
import com.orbelhq.orbel.database.Migrations
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText

private const val LAYERED = "--layered"

/** The commands that write the code of a domain. */
internal val makeCommands: List<Command> =
    listOf(
        Command(
            "make resource <Model> <field:type>",
            "Create a flat domain and its table: make resource Product name:string price:number",
        ) {
            make(it.workspace, it.words, flat)
        },
        Command(
            "make domain <Model> <field:type>",
            "Create a domain in layers and its table: make domain Order customer:string --layered",
        ) {
            if (LAYERED !in it.words) throw WrongUsage("Add $LAYERED, or write a flat domain with make resource.")
            make(it.workspace, it.words - LAYERED, layered)
        },
    )

private fun make(
    workspace: Workspace,
    words: List<String>,
    form: Form,
): Output {
    val given = namesOf(words.firstOrNull().orEmpty())
    val fields = fieldsOf(words.drop(1))
    if (form == layered && fields.any { it.name == "version" }) {
        throw WrongUsage("A domain in layers has a version, for its ETag: give the field \"version\" another name.")
    }
    val domain = Domain(given, fields)
    val routes = RoutesFile.read(workspace.root)
    val names = domain.names
    val files = form.render(domain.words(routes)) + (ROUTES_FILE to routes.with(names.folder, "${names.variable}${form.entry}"))
    val present = (files.keys - ROUTES_FILE).find { workspace.root.resolve(it).exists() }
    check(present == null) { "$present exists already: nothing was written." }
    val dialect = Dialect.of(workspace.config.database.url)
    val table = domain.table(dialect, if (form == flat) numbered(dialect) else versioned)
    val migration = Migrations(workspace.config.database, workspace.migrations).write("create_${names.table}", table)
    files.forEach { (path, code) -> write(workspace.root.resolve(path), code) }
    val created = files.keys - ROUTES_FILE + workspace.root.relativize(migration).joinToString("/")
    return Written(created.toList(), listOf(ROUTES_FILE), MIGRATE_NEXT).output()
}

private fun numbered(dialect: Dialect) = listOf("id ${dialect.idType()}")

private val versioned = listOf("id VARCHAR(36) PRIMARY KEY", "version BIGINT NOT NULL")

private fun write(
    file: Path,
    code: String,
) {
    file.parent.createDirectories()
    file.writeText(code)
}
