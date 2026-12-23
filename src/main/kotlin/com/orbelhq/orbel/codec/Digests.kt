package com.orbelhq.orbel.codec

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private val random = SecureRandom()

private val base64Url = Base64.getUrlEncoder().withoutPadding()

/** The SHA-256 of some bytes. */
public fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** The SHA-256 of a text, in the digits that a file name and any database keep as they are. */
public fun sha256Hex(text: String): String = sha256(text.encodeToByteArray()).toHexString()

/** Bytes as a text that a URL and a header carry. */
public fun base64Url(bytes: ByteArray): String = base64Url.encodeToString(bytes)

/** A random text of this many bytes, that nobody guesses. */
public fun randomToken(bytes: Int): String = base64Url(ByteArray(bytes).also(random::nextBytes))
