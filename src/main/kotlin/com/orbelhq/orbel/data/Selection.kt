package com.orbelhq.orbel.data

import com.orbelhq.orbel.codec.OrbelJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import kotlin.reflect.KProperty1

/**
 * Which rows of a table are read, and in which order, the one of their ids by default:
 *
 * ```kotlin
 * users.paginate(page) {
 *     User::isActive eq true
 *     User::role eqIfSent params.role
 *     sort(params.sort)
 * }
 * ```
 */
public class Selection<T> internal constructor() {
    internal val where = mutableListOf<Pair<String, JsonElement>>()

    /** The property that orders the rows, and whether the highest comes first. */
    internal var order: Pair<String, Boolean> = "id" to false
        private set

    /** Keeps the rows whose field has this value, `null` for those that have none. */
    public inline infix fun <reified V> KProperty1<T, V>.eq(value: V): Unit =
        match(name, OrbelJson.encodeToJsonElement(serializer<V>(), value))

    /** Keeps every row when the value is `null`, as a filter that the client did not send. */
    public inline infix fun <reified V> KProperty1<T, V>.eqIfSent(value: V?) {
        if (value != null) match(name, OrbelJson.encodeToJsonElement(serializer<V>(), value))
    }

    /** Orders the rows by a field, `name`, or `-name` for the highest first. The type of the query lists those it takes. */
    public fun sort(field: String?) {
        if (field != null) order = field.removePrefix("-") to field.startsWith("-")
    }

    @PublishedApi
    internal fun match(
        property: String,
        value: JsonElement,
    ) {
        where += property to value
    }

    internal companion object {
        /** The rows whose field holds a value. */
        fun <T> of(
            field: String,
            value: JsonElement,
        ): Selection<T> = Selection<T>().apply { match(field, value) }
    }
}
