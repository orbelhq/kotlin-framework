package com.orbelhq.orbel.console

/** The names that the code of a domain gives it, from the name of its model: `ProductLine`. */
internal data class Names(
    /** The type of one: `ProductLine`. */
    val model: String,
    /** The type of several: `ProductLines`. */
    val models: String,
    /** The words of one: `product line`. */
    val one: String,
    /** The words of several: `product lines`. */
    val many: String,
) {
    /** `productLine`. */
    val variable: String = model.replaceFirstChar(Char::lowercase)

    /** `productLines`. */
    val variables: String = models.replaceFirstChar(Char::lowercase)

    /** The folder and the package of the domain: `productlines`. */
    val folder: String = models.lowercase()

    /** Its path in a URL: `product-lines`. */
    val path: String = many.replace(' ', '-')

    /** Its table: `product_lines`. */
    val table: String = many.replace(' ', '_')

    /** One, in a sentence: `an order line`. */
    val article: String = if (one.first() in "aeio") "an $one" else "a $one"
}

private val written = Regex("([A-Z][a-z0-9]+)+")

/** A longer name would push the lines of the code past their limit. */
private const val LONGEST = 20

/** The names that the code of a domain, or the language, already holds. */
private val taken =
    setOf(
        *(
            "Any Array Boolean Byte Char Class Double Enum Error Exception Float Function Int Interface List Long Map Nothing Number " +
                "Object Package Set Short String Throwable Unit"
        ).split(' ').toTypedArray(),
        *"Call Changed Config Controller Created Min Max Email Url Page Precondition Response Route Service Table Uuid Instant"
            .split(' ')
            .toTypedArray(),
    )

private val plurals =
    listOf(
        Regex("([^aeiou])y$") to "$1ies",
        Regex("(s|x|z|ch|sh)$") to "$1es",
        Regex("$") to "s",
    )

/** The names of a domain. Throws when its model has a name that the code could not carry. */
internal fun namesOf(model: String): Names {
    if (!written.matches(model) || model.length > LONGEST) {
        throw WrongUsage("\"$model\" is no name of a model: write it as Product or ProductLine, in $LONGEST characters at most.")
    }
    if (model in taken) throw WrongUsage("The name $model is taken by Kotlin or by Orbel: say what it is in your domain.")
    val words = model.split(Regex("(?=[A-Z])")).filter(String::isNotEmpty).map(String::lowercase)
    val several = words.dropLast(1) + pluralOf(words.last())
    val models = several.joinToString("") { it.replaceFirstChar(Char::uppercase) }
    return Names(model, models, words.joinToString(" "), several.joinToString(" "))
}

private fun pluralOf(word: String): String {
    val (ending, plural) = plurals.first { (ending, _) -> ending.containsMatchIn(word) }
    return ending.replaceFirst(word, plural)
}
