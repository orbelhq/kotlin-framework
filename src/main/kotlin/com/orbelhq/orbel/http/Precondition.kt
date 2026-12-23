package com.orbelhq.orbel.http

import java.util.concurrent.atomic.AtomicBoolean

/** The `412` of a write whose `If-Match` or `If-None-Match` does not hold (RFC 9110 §15.5.13). */
public class PreconditionFailed(
    detail: String = "If-Match does not name the current version of the resource: read it again, then retry.",
) : HttpProblem(412, detail)

/**
 * The `If-Match` and the `If-None-Match` of a write (RFC 9110 §13.1), so that no client writes over a change that it
 * has not seen. A handler that takes one compares it, and best under the lock of the row:
 * `posts.update(id, { precondition.version(it.version) }) { ... }`.
 */
public class Precondition(
    headers: Headers,
) {
    private val expected = headers["If-Match"]
    private val unexpected = headers["If-None-Match"]
    private val checked = AtomicBoolean(false)

    /** Refuses with a `412` when the current version is not the one that the client read. */
    public fun version(current: Any): Unit = tag(versionTag(current))

    /** Refuses with a `412` when the current resource, by its `ETag`, is not the one that the client read. */
    public fun tag(current: String) {
        checked.set(true)
        if (expected != null && !matchesStrongly(expected, current)) throw PreconditionFailed()
        if (unexpected != null) refuse(unexpected, current)
    }

    private fun refuse(
        unexpected: String,
        current: String,
    ) {
        if (listedTags(unexpected).isEmpty()) throw HttpProblem(400, "If-None-Match is not a list of ETags.")
        if (matchesWeakly(unexpected, current)) {
            throw PreconditionFailed("If-None-Match names the current version of the resource: it was not changed.")
        }
    }

    /**
     * The version that `If-Match` names, for a use case that compares it itself and refuses with an error of its own
     * domain. It is `null` without `If-Match`, and for `*`, which any version matches. That use case knows nothing of
     * `If-None-Match`, which is refused.
     */
    public fun expectedVersion(): Long? {
        checked.set(true)
        if (unexpected != null) throw uncheckedHeader("If-None-Match")
        val tags = listedTags(expected ?: "*")
        if (tags.size > 1) throw HttpProblem(400, "Send one ETag in If-Match: this route compares one version.")
        return if (tags.firstOrNull() == "*") null else versionOf(tags.firstOrNull().orEmpty())
    }

    /** A weak tag never matches, and `03` is no version that the API gave. */
    private fun versionOf(tag: String): Long {
        val version = tag.removeSurrounding("\"").toLongOrNull()
        return version?.takeIf { versionTag(it) == tag } ?: throw PreconditionFailed()
    }

    /** Throws when nothing compared the precondition: the client would believe that nobody changed the resource. */
    public fun requireChecked() {
        check(checked.get()) { "The route takes a precondition, but its handler never compared it." }
    }
}

/** What a write without a [Precondition] refuses: `If-None-Match: *` too asks not to write over a resource. */
public fun refuseUnchecked(headers: Headers) {
    val sent = listOf("If-Match", "If-None-Match").firstOrNull { it in headers } ?: return
    throw uncheckedHeader(sent)
}

private fun uncheckedHeader(name: String) = PreconditionFailed("This route does not check $name: send the request without it.")

/** The `428` of a write without the `If-Match` that its route requires (RFC 6585 §3). */
public fun requireIfMatch(headers: Headers) {
    if ("If-Match" !in headers) {
        throw HttpProblem(428, "Send If-Match with the ETag that a GET of the resource gives.")
    }
}
