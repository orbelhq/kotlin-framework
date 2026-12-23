package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Headers
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Duration

/** A value with what HTTP says of it. Its type gives the status, so that the OpenAPI document has it too. */
public sealed interface Answer<out T> {
    public val value: T
}

/**
 * The `201` of a route that creates a resource: `Created(user)`. Its `Location` is the `id` of the value under the path
 * of the request, `/v1/users/7`, unless it is given: `Created(post, "/v1/posts/hello")`.
 */
@Serializable(with = CreatedSerializer::class)
public class Created<out T>(
    override val value: T,
    public val location: String? = null,
) : Answer<T>

/** The `202` of a route that started work which ends later: `Accepted(job, "/v1/exports/9", 5.seconds)`. */
@Serializable(with = AcceptedSerializer::class)
public class Accepted<out T>(
    override val value: T,
    /** The path that tells how the work goes. */
    public val location: String? = null,
    /** How long a client waits before it asks. */
    public val retryAfter: Duration? = null,
) : Answer<T>

/** The value of a route with headers of its own: `Reply(user, "Set-Cookie" to cookie)`. `Reply(Unit, ...)` is a `204`. */
@Serializable(with = ReplySerializer::class)
public class Reply<out T>(
    override val value: T,
    vararg headers: Pair<String, String>,
) : Answer<T> {
    public val headers: Headers = Headers(*headers)
}

/** Writes the value alone: what HTTP says of it goes in the status and in the headers. */
public abstract class AnswerSerializer<T, A : Answer<T>>(
    private val element: KSerializer<T>,
) : KSerializer<A> {
    override val descriptor: SerialDescriptor = element.descriptor

    override fun serialize(
        encoder: Encoder,
        value: A,
    ): Unit = element.serialize(encoder, value.value)

    override fun deserialize(decoder: Decoder): A = throw SerializationException("An answer is only written.")
}

public class CreatedSerializer<T>(
    element: KSerializer<T>,
) : AnswerSerializer<T, Created<T>>(element)

public class AcceptedSerializer<T>(
    element: KSerializer<T>,
) : AnswerSerializer<T, Accepted<T>>(element)

public class ReplySerializer<T>(
    element: KSerializer<T>,
) : AnswerSerializer<T, Reply<T>>(element)
