package com.orbelhq.orbel.validation

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A field of a change that `null` clears, and that a client may leave out: `val note: Sent<String?> = Sent.Nothing`.
 * A field that cannot be cleared needs none of this: `val name: String? = null`, where `null` changes nothing.
 */
@Serializable(with = SentSerializer::class)
public sealed interface Sent<out T> {
    /** The value sent, or the one that the field keeps: `note = params.note.or(post.note)`. */
    public fun or(kept: @UnsafeVariance T): T =
        when (this) {
            is Value -> value
            Nothing -> kept
        }

    /** The client left the field out: it stays as it is. */
    public data object Nothing : Sent<kotlin.Nothing>

    /** The client sent this value, or `null` to clear the field. */
    public data class Value<out T>(
        val value: T,
    ) : Sent<T>
}

/** The value sent, or the one that a field that nothing clears keeps: `title = params.title.or(post.title)`. */
public fun <T : Any> T?.or(kept: T): T = this ?: kept

internal const val SENT_NAME = "com.orbelhq.orbel.Sent"

/** Reads the value as its own type: a field that is not sent keeps its default, [Sent.Nothing]. */
public class SentSerializer<T>(
    private val value: KSerializer<T>,
) : KSerializer<Sent<T>> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor(SENT_NAME, value.descriptor) { element("value", value.descriptor) }
            .let { if (value.descriptor.isNullable) it.nullable else it }

    override fun deserialize(decoder: Decoder): Sent<T> = Sent.Value(value.deserialize(decoder))

    override fun serialize(
        encoder: Encoder,
        value: Sent<T>,
    ) {
        when (value) {
            is Sent.Value -> this.value.serialize(encoder, value.value)
            Sent.Nothing -> throw SerializationException("A field that was not sent has no value to write.")
        }
    }
}
