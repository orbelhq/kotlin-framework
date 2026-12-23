package com.orbelhq.orbel.validation

import com.orbelhq.orbel.codec.isJsonNumber
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/**
 * The fields of a type that a query string holds, as JSON that nothing checked yet: `?rank=2` gives the number 2 to an
 * integer. `?name=` is what a form sends for a field left empty: nothing. A key sent several times is a list; anywhere
 * else, the last value counts.
 */
public fun queryOf(
    shape: Shape,
    valuesOf: (String) -> List<String>,
): JsonObject {
    val sent = shape.fields.mapValues { (name, field) -> read(field.shape, valuesOf(name).filter(String::isNotEmpty)) }
    return JsonObject(sent.filterValues { it != JsonNull })
}

private fun read(
    shape: Shape,
    values: List<String>,
): JsonElement =
    when {
        values.isEmpty() -> JsonNull
        shape.form == Form.LIST -> JsonArray(values.map { textAs(shape.elements, it) })
        else -> textAs(shape, values.last())
    }

/** A text as JSON writes its type. One that is not written so stays a text, and the check refuses it. */
public fun textAs(
    shape: Shape,
    text: String,
): JsonPrimitive {
    val isLiteral =
        when (shape.form) {
            Form.INTEGER, Form.NUMBER -> isJsonNumber(text)
            Form.BOOLEAN -> text.toBooleanStrictOrNull() != null
            else -> false
        }
    return if (isLiteral) JsonUnquotedLiteral(text) else JsonPrimitive(text)
}
