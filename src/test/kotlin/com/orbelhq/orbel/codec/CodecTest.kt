package com.orbelhq.orbel.codec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class CodecTest {
    private fun parse(text: String) = parseJson(text.encodeToByteArray())

    @Test
    fun `reads the JSON of RFC 8259 alone`() {
        assertEquals("""{"a":[1,-0.5,1e3,true,null,"\"["]}""", parse("""{"a": [1, -0.5, 1e3, true, null, "\"["]}""").toString())
        assertNull(parse(" \n"))
        listOf("{a: 1}", "{", "[01]", "[+1]", "[.5]", "[NaN]", "nope", """["\ud800"]""", """{"\ud800": 1}""", "[1,]").forEach {
            assertFailsWith<MalformedJson>(it) { parse(it) }
        }
        assertFailsWith<MalformedJson> { parseJson(byteArrayOf(0x22, 0xff.toByte(), 0x22)) }
    }

    @Test
    fun `refuses what nests too deeply, but not brackets in a text`() {
        assertEquals("[".repeat(32) + "]".repeat(32), parse("[".repeat(32) + "]".repeat(32)).toString())
        assertFailsWith<MalformedJson> { parse("[".repeat(33) + "]".repeat(33)) }
        assertEquals("\"${"[".repeat(99)}\"", parse("\"${"[".repeat(99)}\"").toString())
    }

    @Test
    fun `reads the moments that the databases write`() {
        val expected = Instant.parse("2026-12-31T20:00:00Z")
        listOf("2026-12-31 20:00:00", "2026-12-31 22:00:00+02", "2026-12-31T20:00:00Z", "2026-12-31 20:00:00.000+00:00").forEach {
            assertEquals(expected, instantOf(it), it)
        }
        assertEquals("Thu, 31 Dec 2026 20:00:00 GMT", httpDateOf(expected))
        assertEquals("2026-12-31T20:00:00.123Z", Instant.parse("2026-12-31T20:00:00.123456Z").toMilliseconds().toString())
    }

    @Test
    fun `makes digests and tokens that a name and a URL carry`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc"))
        assertEquals(43, randomToken(32).length)
        assertNotEquals(randomToken(32), randomToken(32))
    }
}
