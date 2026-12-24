package com.orbelhq.orbel.validation

import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.DateTimeException
import java.time.LocalDate
import java.time.OffsetDateTime

private val integer = Regex("""-?(0|[1-9]\d*)""")

private val uuid = Regex("""[\da-fA-F]{8}(-[\da-fA-F]{4}){3}-[\da-fA-F]{12}""")

/** RFC 5321 §4.5.3.1.3. A longer text would also cost the regular expression a deep stack. */
private const val LONGEST_EMAIL = 254

private val emailAddress =
    Regex("""[^\s@<>"(),:;\[\]\\]{1,64}@([A-Za-z\d]([A-Za-z\d-]{0,61}[A-Za-z\d])?\.)+[A-Za-z][A-Za-z\d-]{0,61}[A-Za-z\d]""")

private val webAddress = Regex("""https?://[\w.-]+(:\d{1,5})?([/?#]\S*)?""", RegexOption.IGNORE_CASE)

private val ranges: Map<SerialKind, LongRange> =
    mapOf(
        PrimitiveKind.BYTE to Byte.MIN_VALUE.toLong()..Byte.MAX_VALUE,
        PrimitiveKind.SHORT to Short.MIN_VALUE.toLong()..Short.MAX_VALUE,
        PrimitiveKind.INT to Int.MIN_VALUE.toLong()..Int.MAX_VALUE,
    )

/** Why a number is no integer that its type holds. */
internal fun wrongInteger(
    kind: SerialKind,
    value: JsonPrimitive?,
): String? {
    val range = ranges[kind] ?: Long.MIN_VALUE..Long.MAX_VALUE
    val text = value?.takeIf { !it.isString && integer.matches(it.content) }?.content
    return when {
        text == null -> "must be an integer"
        text.toLongOrNull() in range -> null
        text.startsWith('-') -> "must be at least ${range.first}"
        else -> "must be at most ${range.last}"
    }
}

/** Whether a text is written as its format says. */
internal fun isWritten(
    format: Format,
    text: String,
): Boolean =
    try {
        when (format) {
            Format.UUID -> uuid.matches(text)
            Format.MOMENT -> OffsetDateTime.parse(text).year in 0..9999
            Format.DATE -> LocalDate.parse(text).year in 0..9999
        }
    } catch (_: DateTimeException) {
        false
    }

/** What a value breaks of the rules of its field, in their order. */
internal fun brokenRules(
    shape: Shape,
    value: JsonElement,
): List<String> =
    shape.rules.mapNotNull { brokenRule(it, value) } +
        shape.patterns.filterNot { it.matches(textOf(value)) }.map { "does not have the expected format" }

private fun brokenRule(
    rule: Annotation,
    value: JsonElement,
): String? =
    when (rule) {
        is Min -> if (compare(value, rule.value) < 0) tooSmall(rule, value) else null
        is Max -> if (compare(value, rule.value) > 0) "must be at most ${rule.value}${unitOf(value)}" else null
        is MultipleOf -> multipleOf(rule, value)
        else -> brokenText(rule, textOf(value))
    }

private fun textOf(value: JsonElement): String = (value as? JsonPrimitive)?.content.orEmpty()

private fun brokenText(
    rule: Annotation,
    text: String,
): String? =
    when (rule) {
        is Email -> "must be a valid email address".takeUnless { text.length <= LONGEST_EMAIL && emailAddress.matches(text) }
        is Url -> "must be a valid URL".takeUnless { webAddress.matches(text) }
        is OneOf -> "must be one of: ${rule.values.joinToString()}".takeUnless { text in rule.values }
        else -> null
    }

private fun multipleOf(
    rule: MultipleOf,
    value: JsonElement,
): String? {
    val number = (value as? JsonPrimitive)?.content?.toLongOrNull() ?: 0
    return if (number % rule.value == 0L) null else "must be a multiple of ${rule.value}"
}

/** An empty text is a field that was not filled: `@Min(1)` requires it. */
private fun tooSmall(
    rule: Min,
    value: JsonElement,
): String = if (isText(value) && rule.value == 1L) "is required" else "must be at least ${rule.value}${unitOf(value)}"

/** Compares the characters of a text as a person counts them, the elements of a list, or the number itself. */
private fun compare(
    value: JsonElement,
    bound: Long,
): Int =
    when (value) {
        is JsonArray -> value.size.compareTo(bound)
        is JsonObject -> value.size.compareTo(bound)
        is JsonPrimitive -> if (value.isString) lengthOf(value.content).compareTo(bound) else compareNumber(value.content, bound)
    }

private fun lengthOf(text: String): Int = text.codePointCount(0, text.length)

private fun compareNumber(
    number: String,
    bound: Long,
): Int = number.toLongOrNull()?.compareTo(bound) ?: number.toDouble().compareTo(bound)

private fun isText(value: JsonElement): Boolean = value is JsonPrimitive && value.isString

private fun unitOf(value: JsonElement): String =
    when {
        isText(value) -> " characters"
        value is JsonPrimitive -> ""
        else -> " items"
    }
