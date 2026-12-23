package com.orbelhq.orbel.validation

import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The JSON Schema (draft 2020-12) of a type, as OpenAPI 3.1 embeds it. A type that holds itself is any object there. */
public fun jsonSchemaOf(shape: Shape): JsonObject = schemaOf(shape, emptySet())

private fun schemaOf(
    shape: Shape,
    seen: Set<String>,
): JsonObject {
    val name = nameOf(shape)
    return buildJsonObject {
        typeOf(shape.form)?.let { put("type", nullable(it, shape.isNullable)) }
        shape.format?.let { put("format", it.schema) }
        if (name !in seen) putInside(shape, seen + listOfNotNull(name))
        shape.rules.forEach { putRule(it, shape.form) }
    }
}

private fun JsonArrayBuilder.addChoices(shape: Shape) {
    shape.choices.forEach { add(it) }
    if (shape.isNullable) add(JsonNull)
}

private fun nullable(
    type: String,
    isNullable: Boolean,
): JsonElement = if (isNullable) JsonArray(listOf(JsonPrimitive(type), JsonPrimitive("null"))) else JsonPrimitive(type)

private fun typeOf(form: Form): String? =
    when (form) {
        Form.TEXT, Form.CHOICE -> "string"
        Form.LIST -> "array"
        Form.MAP, Form.FIELDS -> "object"
        Form.OTHER -> null
        else -> form.name.lowercase()
    }

private fun JsonObjectBuilder.putInside(
    shape: Shape,
    seen: Set<String>,
) {
    when (shape.form) {
        Form.LIST -> put("items", schemaOf(shape.elements, seen))
        Form.MAP -> put("additionalProperties", schemaOf(shape.elements, seen))
        Form.FIELDS -> putFields(shape, seen)
        Form.CHOICE -> putJsonArray("enum") { addChoices(shape) }
        Form.INTEGER -> if (shape.descriptor.kind == PrimitiveKind.LONG) put("format", "int64")
        else -> Unit
    }
}

private fun JsonObjectBuilder.putFields(
    shape: Shape,
    seen: Set<String>,
) {
    putJsonObject("properties") {
        shape.fields.forEach { (name, field) -> put(name, schemaOf(field.shape, seen)) }
    }
    val required = shape.fields.filterValues { !it.isOptional }.keys
    if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
}

private fun JsonObjectBuilder.putRule(
    rule: Annotation,
    form: Form,
) {
    when (rule) {
        is Min -> put("min${suffixOf(form)}", rule.value)
        is Max -> put("max${suffixOf(form)}", rule.value)
        is MultipleOf -> put("multipleOf", rule.value)
        else -> putTextRule(rule)
    }
}

private fun JsonObjectBuilder.putTextRule(rule: Annotation) {
    when (rule) {
        is Email -> put("format", "email")
        is Url -> put("format", "uri")
        is Pattern -> put("pattern", "^(?:${rule.regex})$")
        is OneOf -> putJsonArray("enum") { rule.values.forEach { add(it) } }
    }
}

private fun suffixOf(form: Form): String =
    when (form) {
        Form.TEXT -> "Length"
        Form.LIST -> "Items"
        Form.MAP -> "Properties"
        else -> "imum"
    }
