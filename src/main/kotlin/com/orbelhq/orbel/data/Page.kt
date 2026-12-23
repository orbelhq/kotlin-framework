package com.orbelhq.orbel.data

import com.orbelhq.orbel.codec.OrbelJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonElement

/** The page that a client asks for, from 1, and how many rows it holds: `?page=2&per_page=20`. */
public data class PageRequest(
    val number: Int = 1,
    val size: Int = 20,
) {
    /** How many rows come before the page. */
    public val offset: Long = (number - 1L) * size
}

/** Where a page stands in its list. An empty list has one page, empty. */
@Serializable
public data class PageMeta(
    val page: Int,
    val perPage: Int,
    val total: Long,
    val lastPage: Long,
)

/** One page of a list, answered in `data`, with its position in `meta`. */
@Serializable(with = PageSerializer::class)
public class Page<out T>(
    public val rows: List<T>,
    public val meta: PageMeta,
) {
    public constructor(rows: List<T>, request: PageRequest, total: Long) :
        this(rows, PageMeta(request.number, request.size, total, maxOf(1, (total + request.size - 1) / request.size)))

    /** The same page with each row converted, such as a model into its response. */
    public fun <U> map(convert: (T) -> U): Page<U> = Page(rows.map(convert), meta)

    /** The `meta` of the response. */
    public fun metaJson(): JsonElement = OrbelJson.encodeToJsonElement(PageMeta.serializer(), meta)
}

/** Writes the rows of a page. Nothing reads one. */
public class PageSerializer<T>(
    row: KSerializer<T>,
) : KSerializer<Page<T>> {
    private val rows = ListSerializer(row)

    override val descriptor: SerialDescriptor = rows.descriptor

    override fun serialize(
        encoder: Encoder,
        value: Page<T>,
    ): Unit = rows.serialize(encoder, value.rows)

    override fun deserialize(decoder: Decoder): Page<T> = throw SerializationException("A page is only written.")
}
