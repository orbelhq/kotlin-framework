package com.orbelhq.orbel.console

import com.orbelhq.orbel.database.Dialect

/** A domain to write. */
internal class Domain(
    val names: Names,
    private val fields: List<Field>,
) {
    /** The words that stand for the names in the templates. */
    fun words(routes: RoutesFile): Map<String, String> =
        mapOf("root" to routes.root, "version" to "${routes.version}") + nameWords() + codeWords() + testWords()

    private fun nameWords() =
        mapOf(
            "model" to names.model,
            "models" to names.models,
            "one" to names.one,
            "many" to names.many,
            "variable" to names.variable,
            "variables" to names.variables,
            "folder" to names.folder,
            "path" to names.path,
            "table" to names.table,
            "article" to names.article,
            "Article" to names.article.replaceFirstChar(Char::uppercase),
        )

    private fun codeWords() =
        mapOf(
            "typeImports" to imports(fields.mapNotNull { it.type.import }),
            "ruleImports" to imports(fields.flatMap(Field::ruleImports)),
            "properties" to lines(4) { "val ${it.property}: ${it.type.kotlin}," },
            "inputs" to lines(4) { "${rulesOf(it)}val ${it.property}: ${it.type.kotlin}," },
            "changes" to lines(4) { "${rulesOf(it)}val ${it.property}: ${it.type.kotlin}? = null," },
            "shown" to lines(8) { "${it.property} = ${it.property}," },
            "taken" to lines(12) { "${it.property} = ${it.property}," },
            "given" to lines(16) { "${it.property} = params.${it.property}," },
            "changed" to lines(16) { "${it.property} = params.${it.property}.or(it.${it.property})," },
        )

    private fun testWords() =
        mapOf(
            "first" to json { it.type.samples.first },
            "second" to json { it.type.samples.second },
            "change" to "{\"${fields.first().name}\": ${fields.first().type.samples.second}}",
            "changedProperty" to fields.first().property,
            "changedName" to fields.first().name,
        )

    private fun imports(names: List<String>) = names.joinToString("\n") { "import $it" }

    private fun lines(
        indent: Int,
        line: (Field) -> String,
    ) = fields.joinToString("\n") { " ".repeat(indent) + line(it) }

    private fun rulesOf(field: Field) = field.type.rules.joinToString("") { "$it " }

    private fun json(sample: (Field) -> String) = fields.joinToString(",\n") { "      \"${it.name}\": ${sample(it)}" }

    /** The statement that creates the table. */
    fun table(
        dialect: Dialect,
        own: List<String>,
    ): String {
        val columns = own + fields.map { "${dialect.quote(it.name)} ${it.type.column(dialect)} NOT NULL" }
        return "CREATE TABLE ${dialect.quote(names.table)} (\n${columns.joinToString(",\n") { "    $it" }}\n);\n"
    }
}
