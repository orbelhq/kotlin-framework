package com.orbelhq.orbel.validation

import com.orbelhq.orbel.codec.isJsonNumber
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The sentences of what is wrong in an input, by field: `lines.0.quantity`. */
public typealias Mistakes = Map<String, List<String>>

/**
 * Checks a JSON value against a type and its rules before anything decodes it, so that a client reads every mistake at
 * once. An empty text is a value: it goes through every rule.
 */
public fun mistakesOf(
    shape: Shape,
    value: JsonElement,
): Mistakes {
    val walk = Walk()
    walk.check(shape, value, "")
    return walk.mistakes
}

/** Goes through a value, and gathers what is wrong in it. */
private class Walk {
    val mistakes = mutableMapOf<String, MutableList<String>>()

    private fun refuse(
        path: String,
        reason: String,
    ) {
        val subject = if (path.isEmpty()) "request body" else "$path field"
        mistakes.getOrPut(path, ::mutableListOf) += "The $subject $reason."
    }

    fun check(
        shape: Shape,
        value: JsonElement,
        path: String,
    ) {
        if (value is JsonNull) {
            if (!shape.isNullable) refuse(path, "must not be null")
            return
        }
        val reason = wrongType(shape, value)
        if (reason == null) checkInside(shape, value, path) else refuse(path, reason)
    }

    private fun checkInside(
        shape: Shape,
        value: JsonElement,
        path: String,
    ) {
        brokenRules(shape, value).forEach { refuse(path, it) }
        when (value) {
            is JsonObject -> checkObject(shape, value, path)
            is JsonArray -> value.forEachIndexed { index, element -> check(shape.elements, element, join(path, "$index")) }
            is JsonPrimitive -> Unit
        }
    }

    private fun checkObject(
        shape: Shape,
        value: JsonObject,
        path: String,
    ) {
        if (shape.form == Form.MAP) {
            value.forEach { (name, element) -> check(shape.elements, element, join(path, name)) }
        }
        shape.fields.forEach { (name, field) -> checkField(field, value[name], join(path, name)) }
    }

    private fun checkField(
        field: Field,
        value: JsonElement?,
        path: String,
    ) {
        when {
            value != null -> check(field.shape, value, path)
            !field.isOptional -> refuse(path, "is required")
        }
    }
}

private fun join(
    path: String,
    name: String,
): String = if (path.isEmpty()) name else "$path.$name"

/** Why a value has not the type of its field, `null` when it has. */
private fun wrongType(
    shape: Shape,
    value: JsonElement,
): String? =
    when (shape.form) {
        Form.LIST -> if (value is JsonArray) null else "must be an array"
        Form.MAP, Form.FIELDS -> if (value is JsonObject) null else "must be an object"
        Form.OTHER -> null
        else -> wrongPrimitive(shape, value as? JsonPrimitive)
    }

private fun wrongPrimitive(
    shape: Shape,
    value: JsonPrimitive?,
): String? =
    when (shape.form) {
        Form.BOOLEAN -> if (isBoolean(value)) null else "must be a boolean"
        Form.INTEGER -> wrongInteger(shape.descriptor.kind, value)
        Form.NUMBER -> if (numberOf(value) == null) "must be a number" else null
        else -> wrongText(shape, value?.takeIf { it.isString }?.content)
    }

private fun isBoolean(value: JsonPrimitive?): Boolean = value != null && !value.isString && value.content.toBooleanStrictOrNull() != null

private fun numberOf(value: JsonPrimitive?): Double? =
    value
        ?.takeIf { !it.isString && isJsonNumber(it.content) }
        ?.content
        ?.toDouble()
        ?.takeIf(Double::isFinite)

private fun wrongText(
    shape: Shape,
    text: String?,
): String? =
    when {
        shape.form == Form.CHOICE -> if (text in shape.choices) null else "must be one of: ${shape.choices.joinToString()}"

        text == null -> "must be a string"

        // No database keeps this character the same.
        '\u0000' in text -> "must not contain the NUL character"

        else -> shape.format?.takeIf { !isWritten(it, text) }?.sentence
    }
