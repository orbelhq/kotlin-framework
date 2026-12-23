package com.orbelhq.orbel.codec

import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

/**
 * The JSON of the API and of the columns that hold one: `unitPrice` is written `unit_price`, and a field that the
 * type does not know is ignored.
 */
public val OrbelJson: Json =
    Json {
        namingStrategy = JsonNamingStrategy.SnakeCase
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

/** The name of an element of a type in JSON and in SQL: `unit_price` for `unitPrice`. */
public fun SerialDescriptor.wireName(index: Int): String =
    JsonNamingStrategy.SnakeCase.serialNameForJson(this, index, getElementName(index))
