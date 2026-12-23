package com.orbelhq.orbel.validation

import java.util.regex.PatternSyntaxException

private val texts = setOf(Form.TEXT)
private val sized = texts + Form.INTEGER + Form.NUMBER + Form.LIST + Form.MAP

/**
 * What is wrong in a type that a route reads, before any request: a rule on a field that it cannot check, or a regular
 * expression that is none.
 */
public fun misusedRules(shape: Shape): List<String> = misused(shape, "", emptySet())

private fun misused(
    shape: Shape,
    path: String,
    seen: Set<String>,
): List<String> {
    // A type that holds itself is checked once.
    if (nameOf(shape) in seen) return emptyList()
    val own = shape.rules.mapNotNull { rule -> misuse(shape, rule)?.let { "$path: $it" } }
    return own + partsOf(shape).flatMap { (part, inside) -> misused(inside, "$path.$part".trim('.'), seen + listOfNotNull(nameOf(shape))) }
}

private fun partsOf(shape: Shape): List<Pair<String, Shape>> =
    when (shape.form) {
        Form.LIST, Form.MAP -> listOf("*" to shape.elements)
        else -> shape.fields.map { (name, field) -> name to field.shape }
    }

private fun misuse(
    shape: Shape,
    rule: Annotation,
): String? {
    val name = "@${rule.annotationClass.simpleName}"
    val fits = shape.form in formsOf(rule)
    return if (fits) brokenPattern(rule) else "$name does not check a field of this type"
}

private fun formsOf(rule: Annotation): Set<Form> =
    when (rule) {
        is Min, is Max -> sized
        is MultipleOf -> setOf(Form.INTEGER)
        is Email, is Url, is Pattern, is OneOf -> texts
        else -> Form.entries.toSet()
    }

private fun brokenPattern(rule: Annotation): String? =
    try {
        (rule as? Pattern)?.let { Regex(it.regex) }.run { null }
    } catch (error: PatternSyntaxException) {
        "@Pattern is no regular expression: ${error.description}"
    }
