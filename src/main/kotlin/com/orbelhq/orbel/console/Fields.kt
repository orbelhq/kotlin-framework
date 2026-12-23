package com.orbelhq.orbel.console

import com.orbelhq.orbel.database.Dialect

private const val RULES = "com.orbelhq.orbel.validation"

/** What the code of a field needs to know of its type. */
internal data class FieldType(
    /** Its type in Kotlin. */
    val kotlin: String,
    /** The type of its column. */
    val column: (Dialect) -> String,
    /** Two valid values in JSON, for the tests. */
    val samples: Pair<String, String>,
    /** The rules of the input, and what they and the type import. */
    val rules: List<String> = emptyList(),
    val import: String? = null,
)

/** A field of a domain. */
internal class Field(
    /** Its name in JSON and in SQL: `in_stock`. */
    val name: String,
    val type: FieldType,
) {
    /** Its name in Kotlin: `inStock`. */
    val property: String = name.replace(Regex("_([a-z0-9])")) { it.groupValues[1].uppercase() }

    /** What the parameters of a request import for it. */
    val ruleImports: List<String> = type.rules.map { "$RULES.${it.substringBefore('(').removePrefix("@")}" }
}

private fun text(
    length: Int,
    first: String,
    vararg rules: String,
) = FieldType("String", { "VARCHAR($length)" }, "\"$first\"" to "\"${first.replace("first", "second")}\"", rules.toList() + "@Max($length)")

private fun plain(
    kotlin: String,
    column: String,
    vararg samples: String,
) = FieldType(kotlin, { column }, samples[0] to samples[1])

/** The types of a field, by the word that names them in a command. */
private val types =
    mapOf(
        "string" to text(255, "The first", "@Min(1)"),
        "email" to text(254, "first@example.com", "@Email"),
        "url" to text(2000, "https://example.com/first", "@Url"),
        "uuid" to
            FieldType(
                "Uuid",
                { "VARCHAR(36)" },
                "\"0b0e7c1e-52b1-4a50-9d0e-0c5d5c9f0a01\"" to "\"0b0e7c1e-52b1-4a50-9d0e-0c5d5c9f0a02\"",
                import = "kotlin.uuid.Uuid",
            ),
        "datetime" to
            FieldType(
                "Instant",
                Dialect::timeType,
                "\"2026-01-01T00:00:00Z\"" to "\"2026-01-02T00:00:00Z\"",
                import = "kotlin.time.Instant",
            ),
        "integer" to plain("Long", "BIGINT", "1", "2"),
        "number" to plain("Double", "DOUBLE PRECISION", "1.5", "2.5"),
        "boolean" to plain("Boolean", "BOOLEAN", "true", "false"),
    )

private val written = Regex("[a-z][a-z0-9]*(_[a-z0-9]+)*")

/** The words that Kotlin keeps, and the id, which every row has. */
private val kept =
    (
        "as break class continue do else false for fun if in interface is null object package return super this throw true try " +
            "typealias typeof val var when while id"
    ).split(' ')

private const val LONGEST = 40

/** The fields of a command, such as `name:string price:number`. */
internal fun fieldsOf(written: List<String>): List<Field> {
    val fields = written.map(::fieldOf)
    if (fields.isEmpty()) throw WrongUsage("Give one field or more, such as name:string.")
    if (fields.distinctBy { it.name }.size < fields.size) throw WrongUsage("Two fields have the same name.")
    return fields
}

private fun fieldOf(sent: String): Field {
    val name = sent.substringBefore(':')
    val type = types[sent.substringAfter(':', "")]
    if (type == null) throw WrongUsage("Write the field \"$sent\" as name:type, with ${types.keys.joinToString()}.")
    if (!written.matches(name) || name in kept || name.length > LONGEST) {
        throw WrongUsage("\"$name\" is no name of a field: write it as price or in_stock. The id is given.")
    }
    return Field(name, type)
}
