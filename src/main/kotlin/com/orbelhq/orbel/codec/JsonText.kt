package com.orbelhq.orbel.codec

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** The most arrays and objects inside one another that a client may send. */
private const val MOST_LEVELS = 32

private val number = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")

/** A text that is not the JSON of RFC 8259, or that nests too deeply. */
public class MalformedJson(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Whether a text is a number as JSON writes it: `7`, `-1.5` or `1e3`, not `+1`, `01` nor `.5`. */
public fun isJsonNumber(text: String): Boolean = number.matches(text)

/** The JSON of these bytes in UTF-8, `null` when there is nothing but spaces. Throws a [MalformedJson]. */
public fun parseJson(bytes: ByteArray): JsonElement? {
    val text = decodeUtf8(bytes)
    return if (text.isBlank()) null else parseText(text).also(::refuseForeign)
}

private fun decodeUtf8(bytes: ByteArray): String =
    try {
        Charsets.UTF_8
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (error: CharacterCodingException) {
        throw MalformedJson("The text is not UTF-8.", error)
    }

private fun parseText(text: String): JsonElement {
    refuseDeep(text)
    return try {
        Json.parseToJsonElement(text)
    } catch (error: SerializationException) {
        throw MalformedJson("The text is not valid JSON.", error)
    }
}

/** Counts the levels before the parser runs, so that a hostile text costs one pass and no stack. */
private fun refuseDeep(text: String) {
    val levels = Levels()
    text.forEach(levels::read)
    if (levels.deepest > MOST_LEVELS) {
        throw MalformedJson("The JSON nests more than $MOST_LEVELS arrays or objects.")
    }
}

/** Follows the brackets of a JSON text that are out of its strings. */
private class Levels {
    private var level = 0
    private var inString = false
    private var isEscaped = false
    var deepest = 0
        private set

    fun read(sign: Char) {
        when {
            isEscaped -> isEscaped = false
            inString -> readString(sign)
            else -> readCode(sign)
        }
    }

    private fun readString(sign: Char) {
        isEscaped = sign == '\\'
        inString = sign != '"'
    }

    private fun readCode(sign: Char) {
        when (sign) {
            '"' -> inString = true
            '[', '{' -> level += 1
            ']', '}' -> level -= 1
        }
        deepest = maxOf(deepest, level)
    }
}

/** Refuses what the parser lets through: a bare word, `01`, and half a character (RFC 8259 §8.2). */
private fun refuseForeign(element: JsonElement) {
    when (element) {
        is JsonObject -> element.forEach { (name, value) -> refuseEntry(name, value) }
        is JsonArray -> element.forEach(::refuseForeign)
        is JsonPrimitive -> if (!isValid(element)) throw MalformedJson("The text is not valid JSON.")
    }
}

private fun refuseEntry(
    name: String,
    value: JsonElement,
) {
    refuseForeign(JsonPrimitive(name))
    refuseForeign(value)
}

private fun isValid(value: JsonPrimitive): Boolean =
    when {
        value is JsonNull -> true
        value.isString -> isWellFormed(value.content)
        else -> value.content == "true" || value.content == "false" || isJsonNumber(value.content)
    }

private fun isWellFormed(text: String): Boolean = Charsets.UTF_8.newEncoder().canEncode(text)
