package com.orbelhq.orbel.session

import com.orbelhq.orbel.http.Identity
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A signed-in client: what its session holds, and the token that opens it. */
public class Session<T> internal constructor(
    /** The token to give to the client, that sends it as `Authorization: Bearer <token>`. */
    public val token: String,
    /** What names the user for ever, such as an id: `sessions.endAll(session.account)` ends all of theirs. */
    override val account: String,
    public val values: T,
) : Identity {
    /** What a browser sends in `X-CSRF-Token` with the session cookie, on every request that changes something. */
    public val csrfToken: String
        get() {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(token.encodeToByteArray(), "HmacSHA256")) }
            return mac.doFinal("csrf".encodeToByteArray()).toHexString()
        }

    /** A session written in a log does not give its token away. */
    override fun toString(): String = "Session($account)"
}
