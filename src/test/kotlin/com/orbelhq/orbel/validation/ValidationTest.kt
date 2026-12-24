package com.orbelhq.orbel.validation

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.codec.parseJson
import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Serializable
enum class Color { RED, BLUE }

@JvmInline
@Serializable
value class Address(
    @Email val value: String,
)

@Serializable
sealed interface Shape2 {
    @Serializable
    data class Round(
        val radius: Int,
    ) : Shape2
}

@Serializable
data class Line(
    @Min(1) @Max(9) @MultipleOf(3) val quantity: Int,
    val children: List<Line> = emptyList(),
)

@Serializable
data class Everything(
    @Min(2) @Max(5) val name: String,
    val address: Address? = null,
    @Url val site: String? = null,
    @Pattern("[A-Z]{3}") val code: String? = null,
    @OneOf("a", "b") val pick: String? = null,
    val color: Color? = null,
    val small: Byte? = null,
    val big: Long? = null,
    @Max(10) val rate: Double? = null,
    val active: Boolean? = null,
    val at: Instant? = null,
    val day: LocalDate? = null,
    val key: Uuid? = null,
    @Min(1) @Max(2) val lines: List<Line> = listOf(),
    @Max(1) val labels: Map<String, String> = mapOf(),
    @JsonNames("figure") val shape: Shape2? = null,
    val note: Sent<String?> = Sent.Nothing,
)

@Serializable
data class Broken(
    @Email val age: Int,
    @MultipleOf(2) val name: String,
    @Pattern("[") val code: String,
    val inside: List<Broken>,
)

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
class ValidationTest {
    private inline fun <reified T> shapeOf() = Shape(serializer<T>().descriptor)

    private fun mistakes(json: String) = mistakesOf(shapeOf<Everything>(), requireNotNull(parseJson(json.encodeToByteArray())))

    private fun assertRefused(
        field: String,
        value: String,
        reason: String,
    ) {
        val name = field.substringBefore('.')
        val sent = if (name == "name") """{"name": $value}""" else """{"name": "Ada", "$name": $value}"""
        assertEquals(mapOf(field to listOf("The $field field $reason.")), mistakes(sent), sent)
    }

    @Test
    fun `accepts what follows every rule`() {
        val json =
            """
            {"name": "Ada", "address": "a@example.com", "site": "https://example.com/a?b", "code": "ABC", "pick": "a",
             "color": "RED", "small": -128, "big": 9223372036854775807, "rate": 1.5e0, "active": false,
             "at": "2026-12-31T20:00:00+01:00", "key": "8e03978e-40d5-43e8-bc93-6894a57f9324", "day": "2026-12-31",
             "shape": {"type": "com.orbelhq.orbel.validation.Shape2.Round", "radius": 1},
             "lines": [{"quantity": 3, "children": []}], "labels": {"a": "b"}, "note": null, "unknown": 1}
            """
        assertEquals(emptyMap(), mistakes(json))
        val read = OrbelJson.decodeFromString<Everything>(json)
        assertEquals(Sent.Value<String?>(null) to Address("a@example.com"), read.note to read.address)
        assertEquals("kept", OrbelJson.decodeFromString<Everything>("""{"name": "Ada"}""").note.or("kept"))
        assertEquals(listOf("sent", "kept"), listOf("sent", null).map { it.or("kept") })
    }

    @Test
    fun `says what is wrong with each type`() {
        assertRefused("name", "1", "must be a string")
        assertRefused("name", "null", "must not be null")
        assertRefused("name", "\"a\\u0000b\"", "must not contain the NUL character")
        assertRefused("color", "\"GREEN\"", "must be one of: RED, BLUE")
        assertRefused("small", "128", "must be at most 127")
        assertRefused("small", "-129", "must be at least -128")
        assertRefused("big", "9223372036854775808", "must be at most 9223372036854775807")
        listOf("1.0", "\"1\"", "[]").forEach { assertRefused("big", it, "must be an integer") }
        listOf("\"1\"", "1e999", "true").forEach { assertRefused("rate", it, "must be a number") }
        listOf("\"true\"", "1", "{}").forEach { assertRefused("active", it, "must be a boolean") }
        assertRefused("at", "\"2026-12-31\"", "must be a date and time such as 2026-12-31T20:00:00Z")
        assertRefused("day", "\"2026-02-30\"", "must be a date such as 2026-12-31")
        assertRefused("key", "\"8e03978e\"", "must be a UUID")
        assertRefused("lines", "{}", "must be an array")
        assertRefused("labels", "[]", "must be an object")
        assertRefused("labels.a", """{"a": 1}""", "must be a string")
    }

    @Test
    fun `says what is wrong with each rule, an empty text included`() {
        assertRefused("name", "\"\"", "must be at least 2 characters")
        assertRefused("name", "\"Ada Lovelace\"", "must be at most 5 characters")
        assertEquals(emptyMap(), mistakes("""{"name": "😀😀😀😀😀"}"""))
        val long = "\"a@${"a.".repeat(5_000)}com\""
        listOf("\"\"", "\"a@b\"", "\"a b@example.com\"", long).forEach { assertRefused("address", it, "must be a valid email address") }
        listOf("\"\"", "\"javascript:alert(1)\"").forEach { assertRefused("site", it, "must be a valid URL") }
        assertRefused("code", "\"ABCD\"", "does not have the expected format")
        assertRefused("pick", "\"\"", "must be one of: a, b")
        assertRefused("rate", "10.5", "must be at most 10")
        assertRefused("lines", "[]", "must be at least 1 items")
        assertRefused("labels", """{"a": "b", "c": "d"}""", "must be at most 1 items")
        assertRefused("lines.0.quantity", """[{"quantity": 4}]""", "must be a multiple of 3")
        assertRefused("lines.0.quantity", "[{}]", "is required")
    }

    @Test
    fun `requires a text of one character`() {
        val line = mistakesOf(shapeOf<Filled>(), requireNotNull(parseJson("""{"name": ""}""".encodeToByteArray())))
        assertEquals(mapOf("name" to listOf("The name field is required.")), line)
    }

    @Test
    fun `reads a query as the types of its fields`() {
        val sent =
            mapOf(
                "name" to listOf("x", "Ada"),
                "big" to listOf("7"),
                "active" to listOf("true"),
                "rate" to listOf("01"),
                "code" to listOf(""),
            )
        assertEquals(
            """{"name":"Ada","big":7,"rate":"01","active":true}""",
            queryOf(shapeOf<Everything>()) { sent[it].orEmpty() }.toString(),
        )
        assertEquals("""{"ranks":[1,2]}""", queryOf(shapeOf<Ranks>()) { listOf("1", "2") }.toString())
    }

    @Test
    fun `finds the rules that a field cannot follow, before any request`() {
        assertEquals(
            listOf(
                "age: @Email does not check a field of this type",
                "name: @MultipleOf does not check a field of this type",
                "code: @Pattern is no regular expression: Unclosed character class",
            ),
            misusedRules(shapeOf<Broken>()),
        )
        assertEquals(emptyList(), misusedRules(shapeOf<Everything>()))
    }

    private val written =
        listOf(
            """"name":{"type":"string","minLength":2,"maxLength":5}""",
            """"address":{"type":["string","null"],"format":"email"}""",
            """"site":{"type":["string","null"],"format":"uri"}""",
            """"code":{"type":["string","null"],"pattern":"^(?:[A-Z]{3})$"}""",
            """"pick":{"type":["string","null"],"enum":["a","b"]}""",
            """"color":{"type":["string","null"],"enum":["RED","BLUE",null]}""",
            """"big":{"type":["integer","null"],"format":"int64"}""",
            """"active":{"type":["boolean","null"]}""",
            """"at":{"type":["string","null"],"format":"date-time"}""",
            """"minItems":1,"maxItems":2""",
            """"labels":{"type":"object","additionalProperties":{"type":"string"},"maxProperties":1}""",
            """"shape":{}""",
            """"note":{"type":["string","null"]}""",
        )

    @Test
    fun `describes a type as a JSON Schema`() {
        assertEquals(
            """{"type":"object","properties":{"quantity":{"type":"integer","minimum":1,"maximum":9,"multipleOf":3},""" +
                """"children":{"type":"array","items":{"type":"object"}}},"required":["quantity"]}""",
            jsonSchemaOf(shapeOf<Line>()).toString(),
        )
    }

    @Test
    fun `describes each rule in the words of JSON Schema`() {
        val fields = jsonSchemaOf(shapeOf<Everything>()).getValue("properties").toString()
        written.forEach { assertEquals(true, it in fields, "$it in $fields") }
    }

    @Test
    fun `writes a value that was sent alone`() {
        val note: KSerializer<Sent<String>> = serializer()
        assertEquals("\"a\"", OrbelJson.encodeToString(note, Sent.Value("a")))
        assertFailsWith<SerializationException> { OrbelJson.encodeToString(note, Sent.Nothing) }
    }
}

@Serializable
data class Filled(
    @Min(1) val name: String,
)

@Serializable
data class Ranks(
    val ranks: List<Int>,
)
