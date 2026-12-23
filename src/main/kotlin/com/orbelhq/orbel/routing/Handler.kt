package com.orbelhq.orbel.routing

import kotlinx.serialization.KSerializer
import kotlin.reflect.KClass
import kotlin.reflect.KType

/** A type that a handler takes or returns, as the compiler knows it. Its serializer is looked for when it is needed. */
public class TypedValue<T>
    @PublishedApi
    internal constructor(
        internal val type: KType,
        private val find: () -> KSerializer<T>,
    ) {
        internal val serializer: KSerializer<T> by lazy(find)

        internal val name: String = (type.classifier as? KClass<*>)?.simpleName ?: "$type"
    }

/** The function that answers a route, with the types that the compiler checked. */
public class Handler<R>
    @PublishedApi
    internal constructor(
        internal val arguments: List<TypedValue<*>>,
        internal val output: TypedValue<R>,
        internal val run: suspend (List<Any?>) -> R,
    )
