package com.orbelhq.orbel.http

import com.orbelhq.orbel.codec.base64Url
import com.orbelhq.orbel.codec.sha256

private const val TAG_BYTES = 16

/** A tag, weak or not. What is between quotes may hold a comma. */
private const val TAG = """(W/)?"[\x21\x23-\x7E\u0080-\u00FF]*""""

private val oneTag = Regex(TAG)

private val gzipEnd = Regex("-gzip\"$")

private val listEnd = Regex("""\s*(,\s*|$)""")

private val versionText = Regex("""[\x21\x23-\x7E]+""")

/** A resource that has a version of its own, which its `ETag` names: `"3"`, instead of the hash of its JSON. */
public interface Versioned {
    public val version: Long
}

/** The strong `ETag` of a body: the first 128 bits of its SHA-256. */
public fun entityTag(body: ByteArray): String = "\"${base64Url(sha256(body).copyOf(TAG_BYTES))}\""

/** The strong `ETag` of a version: `3` is `"3"`. */
public fun versionTag(version: Any): String {
    val text = version.toString()
    require(versionText.matches(text) && !text.endsWith("-gzip")) {
        "A version is printable ASCII, without a space nor a quote, and does not end with -gzip."
    }
    return "\"$text\""
}

/** The `ETag` of a body once compressed: two encodings of a resource are never the same bytes. */
internal fun gzipTag(tag: String): String = tag.removeSuffix("\"") + "-gzip\""

/**
 * The tags of `If-Match` or `If-None-Match`: `"abc", W/"d,e"`, or `*` alone. The one of a compressed body names its
 * resource. A header that is no list of tags names none, not even the one that seems to be inside.
 */
internal fun listedTags(header: String?): List<String> =
    when {
        header == null || header.trim() == "*" -> listOfNotNull(header?.trim())
        else -> tagsOf(header.trim()).orEmpty().map { it.replace(gzipEnd, "\"") }
    }

/** One tag after the other, in a loop: a regular expression of the whole list goes down the stack for each tag. */
private fun tagsOf(list: String): List<String>? {
    val tags = mutableListOf<String>()
    var at = 0
    var isOpen = true
    while (isOpen) {
        val tag = oneTag.matchAt(list, at) ?: return null
        val end = listEnd.matchAt(list, tag.range.last + 1) ?: return null
        tags += tag.value
        at = end.range.last + 1
        isOpen = ',' in end.value
    }
    return tags
}

/** The comparison of `If-None-Match` is weak (RFC 9110 §13.1.2): `W/` counts on neither side. */
internal fun matchesWeakly(
    header: String?,
    tag: String,
): Boolean = listedTags(header).any { it == "*" || it.removePrefix("W/") == tag.removePrefix("W/") }

/** The comparison of `If-Match` is strong (RFC 9110 §13.1.1): a weak tag never matches. */
internal fun matchesStrongly(
    header: String,
    tag: String,
): Boolean = listedTags(header).any { it == "*" || (it == tag && !it.startsWith("W/")) }
