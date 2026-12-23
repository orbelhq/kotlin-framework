package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.Versioned
import com.orbelhq.orbel.validation.Email
import com.orbelhq.orbel.validation.Min
import com.orbelhq.orbel.validation.OneOf
import com.orbelhq.orbel.validation.Sent
import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class PostId(
    val value: Long,
)

@Serializable
data class PostResponse(
    val id: Long,
    val title: String,
    val note: String? = null,
)

@Serializable
data class DraftResponse(
    val id: Long,
    override val version: Long,
) : Versioned

@Serializable
data class CreatePost(
    @Min(1) val title: String,
    @Email val authorEmail: String? = null,
)

@Serializable
data class UpdatePost(
    @Min(1) val title: String? = null,
    val note: Sent<String?> = Sent.Nothing,
)

@Serializable
data class ListPosts(
    val title: String? = null,
    @OneOf("id", "-id") val sort: String = "id",
    val tag: List<String> = emptyList(),
)

val post = PostResponse(7, "Hello")
