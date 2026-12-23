package com.orbelhq.orbel.routing

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.InvalidInput
import com.orbelhq.orbel.http.readJson
import com.orbelhq.orbel.validation.Max
import com.orbelhq.orbel.validation.Min
import com.orbelhq.orbel.validation.Shape
import com.orbelhq.orbel.validation.mistakesOf
import com.orbelhq.orbel.validation.queryOf
import com.orbelhq.orbel.validation.textAs
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement

/** Reads one argument of a handler from a request. */
internal class Argument(
    /** The type of an argument that is the query or the body. */
    val input: Shape? = null,
    val read: suspend (Call) -> Any?,
)

/** The query of a page. Its bounds keep the offset an integer that the database holds. */
@Serializable
internal data class PageQuery(
    @Min(1) @Max(1_000_000_000) val page: Int = 1,
    @Min(1) @Max(100) val perPage: Int = 20,
)

internal val pageShape = Shape(PageQuery.serializer().descriptor)

/** The page that a request asks for. A wrong position is no field of the resource: it answers `400`. */
internal val pageArgument =
    Argument { call ->
        val sent = queryOf(pageShape, valuesIn(call))
        val mistakes = mistakesOf(pageShape, sent)
        if (mistakes.isNotEmpty()) throw HttpProblem(400, mistakes.values.flatten().joinToString(" "))
        val asked = OrbelJson.decodeFromJsonElement(PageQuery.serializer(), sent)
        PageRequest(asked.page, asked.perPage)
    }

/** A parameter of the path. A value that its class refuses is that of no resource: `404`. */
internal fun pathArgument(
    name: String,
    serializer: KSerializer<*>,
): Argument {
    val shape = Shape(serializer.descriptor)
    return Argument { call ->
        val value = textAs(shape, call.params.getValue(name))
        if (mistakesOf(shape, value).isNotEmpty()) throw missing(call)
        try {
            OrbelJson.decodeFromJsonElement(serializer, value)
        } catch (_: IllegalArgumentException) {
            throw missing(call)
        }
    }
}

private fun missing(call: Call) = noRoute(call.request)

internal fun queryArgument(serializer: KSerializer<*>): Argument {
    val shape = Shape(serializer.descriptor)
    return Argument(shape) { call -> accept(shape, serializer, queryOf(shape, valuesIn(call))) }
}

internal fun bodyArgument(
    serializer: KSerializer<*>,
    maxBody: Int,
): Argument {
    val shape = Shape(serializer.descriptor)
    return Argument(shape) { call -> accept(shape, serializer, readJson(call.request, maxBody)) }
}

private fun valuesIn(call: Call): (String) -> List<String> {
    val fields = fieldsOf(call.request.query) ?: throw HttpProblem(400, "The query string is not valid.")
    return { fields[it].orEmpty() }
}

private fun accept(
    shape: Shape,
    serializer: KSerializer<*>,
    sent: JsonElement,
): Any? {
    val mistakes = mistakesOf(shape, sent)
    // The input itself has the wrong shape: a list in place of an object, which no field can explain.
    mistakes[""]?.let { throw HttpProblem(400, it.joinToString(" ")) }
    if (mistakes.isNotEmpty()) throw InvalidInput(mistakes)
    return decode(serializer, sent)
}

/** A class says no to its own values: `init { require(start < end) { "The end comes after the start." } }`. */
private fun decode(
    serializer: KSerializer<*>,
    sent: JsonElement,
): Any? =
    try {
        OrbelJson.decodeFromJsonElement(serializer, sent)
    } catch (error: SerializationException) {
        throw HttpProblem(422, "The request does not have the expected shape.").apply { initCause(error) }
    } catch (error: IllegalArgumentException) {
        throw HttpProblem(422, error.message.orEmpty()).apply { initCause(error) }
    }
