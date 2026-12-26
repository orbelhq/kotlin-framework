package com.orbelhq.orbel.console

/** The files of a domain: the template of each one, and its path from the root of the project. */
internal class Form(
    private val folder: String,
    /** The function that `bootstrap/Routes.kt` calls. */
    val entry: String,
    private val files: Map<String, String>,
) {
    /** The code of the domain, by path. */
    fun render(words: Map<String, String>): Map<String, String> =
        files.entries.associate { (template, path) -> render(path, words) to arranged(render(read(template), words)) }

    private fun read(template: String): String = resourceText("templates/$folder/$template.kt.txt")
}

private const val DOMAIN = "src/main/kotlin/{{folder}}"

private const val TESTS = "tests/feature/{{folder}}"

/** One folder, with a file per role: `examples/flat` shows it. */
internal val flat =
    Form(
        "flat",
        "Routes",
        listOf("Service", "Params", "Response", "Controller", "Routes").associateWith { "$DOMAIN/{{model}}$it.kt" } +
            mapOf("Model" to "$DOMAIN/{{model}}.kt", "Test" to "$TESTS/{{model}}Test.kt"),
    )

/** A folder per layer: `examples/layered` shows it. */
internal val layered =
    Form(
        "layered",
        "Module",
        mapOf(
            "Model" to "$DOMAIN/domain/{{model}}.kt",
            "Errors" to "$DOMAIN/domain/{{model}}Errors.kt",
            "Port" to "$DOMAIN/domain/{{models}}.kt",
            "Create" to "$DOMAIN/application/Create{{model}}.kt",
            "Show" to "$DOMAIN/application/Show{{model}}.kt",
            "Sql" to "$DOMAIN/infrastructure/Sql{{models}}.kt",
            "Params" to "$DOMAIN/interfaces/Create{{model}}Params.kt",
            "Response" to "$DOMAIN/interfaces/{{model}}Response.kt",
            "Controller" to "$DOMAIN/interfaces/{{model}}Controller.kt",
            "Routes" to "$DOMAIN/interfaces/{{model}}Routes.kt",
            "Module" to "$DOMAIN/{{model}}Module.kt",
            // `{{model}}Test` is the name of the unit test of its rules.
            "Test" to "$TESTS/{{model}}ApiTest.kt",
        ),
    )

internal fun resourceText(name: String): String = Form::class.java.getResourceAsStream(name).use { it.reader().readText() }

private val word = Regex("""\{\{(\w+)\}\}""")

private fun render(
    template: String,
    words: Map<String, String>,
): String = word.replace(template) { words.getValue(it.groupValues[1]) }

/** The order that ktlint asks for: every library, then those of the language. */
internal val importOrder: Comparator<String> = compareBy({ Regex("import (java|javax|kotlin)\\..*").matches(it) }, { it })

/** Sorts the imports, whose order depends on the package of the project, and writes each one once. */
private fun arranged(code: String): String {
    val (imports, others) = code.lines().partition { it.startsWith("import ") }
    val header = others.first()
    val body = others.drop(1).joinToString("\n").trim('\n')
    val sorted = imports.distinct().sortedWith(importOrder).joinToString("\n")
    return listOf(header, sorted, body).filter(String::isNotEmpty).joinToString("\n\n", postfix = "\n")
}
