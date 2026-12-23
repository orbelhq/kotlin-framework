package com.orbelhq.orbel.log

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** The levels of the log, from the most detailed. */
public enum class Level {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

/** Where an API writes its log. Fields say what the message is about, such as `"order" to 3`: never a secret. */
public fun interface Logger {
    /** Writes a line. */
    public fun log(
        level: Level,
        message: String,
        fields: Map<String, Any?>,
    )

    public fun debug(
        message: String,
        vararg fields: Pair<String, Any?>,
    ): Unit = log(Level.DEBUG, message, mapOf(*fields))

    public fun info(
        message: String,
        vararg fields: Pair<String, Any?>,
    ): Unit = log(Level.INFO, message, mapOf(*fields))

    public fun warn(
        message: String,
        vararg fields: Pair<String, Any?>,
    ): Unit = log(Level.WARN, message, mapOf(*fields))

    public fun error(
        message: String,
        vararg fields: Pair<String, Any?>,
    ): Unit = log(Level.ERROR, message, mapOf(*fields))
}

/**
 * Writes one line of JSON for each record of this level or above, on the standard error unless `write` says otherwise.
 * A line written while a request is answered carries its `request_id`, and its `trace_id` when it has one.
 */
public class JsonLogger(
    private val lowest: Level,
    private val write: (String) -> Unit = System.err::println,
) : Logger {
    override fun log(
        level: Level,
        message: String,
        fields: Map<String, Any?>,
    ) {
        if (level >= lowest) {
            write(lineOf(level, message, LogContext.current() + fields).toString())
        }
    }
}

private fun lineOf(
    level: Level,
    message: String,
    fields: Map<String, Any?>,
): JsonObject =
    buildJsonObject {
        put("time", Clock.System.now().toString())
        put("level", level.name.lowercase())
        put("message", message)
        fields.forEach { (name, value) -> put(name, describe(value)) }
    }

private fun describe(value: Any?): JsonElement =
    when (value) {
        null -> JsonNull
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Throwable -> JsonPrimitive(value.stackTraceToString())
        else -> JsonPrimitive(value.toString())
    }
