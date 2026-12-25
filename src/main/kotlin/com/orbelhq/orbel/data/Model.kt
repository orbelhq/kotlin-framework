package com.orbelhq.orbel.data

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.codec.instantOf
import com.orbelhq.orbel.codec.toMilliseconds
import com.orbelhq.orbel.database.Dialect
import com.orbelhq.orbel.database.Row
import com.orbelhq.orbel.database.booleanOf
import com.orbelhq.orbel.validation.Form
import com.orbelhq.orbel.validation.Format
import com.orbelhq.orbel.validation.Shape
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.time.Instant

/** The values of a row by column, as the JSON of its class. */
internal typealias Fields = Map<String, JsonElement>

/** The class of the rows of a table, and that of their ids. */
@PublishedApi
internal class Model<T, I>(
    val table: String,
    private val row: KSerializer<T>,
    private val id: KSerializer<I>,
) {
    private val shape = Shape(row.descriptor)
    private val fields = shape.fields

    /** The names that a class has in Kotlin, by the one of their column. */
    private val columns = fields.keys.withIndex().associate { (index, column) -> row.descriptor.getElementName(index) to column }

    /** What a query reads of a row: a migration may add columns meanwhile. */
    val names: Set<String> get() = fields.keys

    /** What no request could make right. */
    val mistakes: List<String> by lazy {
        val own = fields["id"]?.shape
        listOfNotNull(
            "its class has no property id".takeIf { own == null },
            "its id is an integer or a text".takeIf { own != null && own.form !in setOf(Form.INTEGER, Form.TEXT) },
            "its id has another type than the one of the table".takeIf { own != null && own.form != Shape(id.descriptor).form },
        )
    }

    /** The column of a property, by the name of one or of the other. */
    fun columnOf(property: String): String {
        val column = columns[property] ?: property
        require(column in fields) { "The class of the table $table has no property $property." }
        return column
    }

    fun fieldsOf(value: T): Fields = OrbelJson.encodeToJsonElement(row, value).jsonObject

    fun idOf(value: I): JsonElement = OrbelJson.encodeToJsonElement(id, value)

    fun readId(value: JsonElement): I = OrbelJson.decodeFromJsonElement(id, value)

    /** The class of a row, and its id. */
    fun read(found: Row): Pair<I, T> {
        val known =
            JsonObject(
                buildMap {
                    fields.forEach { (column, field) ->
                        valueOf(field.shape, found.textOrNull(column))?.let { put(column, it) }
                    }
                },
            )
        try {
            val stored = OrbelJson.decodeFromJsonElement(row, known)
            return readId(known.getValue("id")) to stored
        } catch (error: SerializationException) {
            throw IllegalStateException("The row ${known["id"]} of $table does not fit its class: ${error.message}", error)
        }
    }

    /** What a query holds for a value. */
    fun write(
        column: String,
        value: JsonElement,
        dialect: Dialect,
    ): Any? = if (value == JsonNull) null else write(fields.getValue(column).shape, value, dialect)
}

private fun write(
    shape: Shape,
    value: JsonElement,
    dialect: Dialect,
): Any =
    when (shape.form) {
        Form.INTEGER -> value.jsonPrimitive.long
        Form.NUMBER -> value.jsonPrimitive.content.toDouble()
        Form.BOOLEAN -> value.jsonPrimitive.content == "true"
        Form.TEXT, Form.CHOICE -> writeText(shape, value.jsonPrimitive.content, dialect)
        else -> "$value"
    }

private fun writeText(
    shape: Shape,
    text: String,
    dialect: Dialect,
): String = if (shape.format == Format.MOMENT) dialect.time(Instant.parse(text).toMilliseconds()) else text

/** A column without a value is `null` when its property may be, and else has the default value of its property. */
private fun valueOf(
    shape: Shape,
    text: String?,
): JsonElement? = if (text == null) JsonNull.takeIf { shape.isNullable } else read(shape, text)

private fun read(
    shape: Shape,
    text: String,
): JsonElement =
    when (shape.form) {
        Form.INTEGER, Form.NUMBER -> JsonUnquotedLiteral(text)
        Form.BOOLEAN -> JsonPrimitive(booleanOf(text))
        Form.TEXT, Form.CHOICE -> JsonPrimitive(if (shape.format == Format.MOMENT) "${instantOf(text)}" else text)
        else -> Json.parseToJsonElement(text)
    }
