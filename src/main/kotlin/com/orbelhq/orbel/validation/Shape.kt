package com.orbelhq.orbel.validation

import com.orbelhq.orbel.codec.wireName
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind

/** What JSON holds for a type, without what Kotlin wraps it in. */
public enum class Form {
    TEXT,
    INTEGER,
    NUMBER,
    BOOLEAN,
    CHOICE,
    LIST,
    MAP,
    FIELDS,

    /** A sealed interface or a type of its own: its serializer alone reads it. */
    OTHER,
}

/** The texts that have a format of their own, by the name of the type without what ends it. */
public enum class Format(
    /** The name of the format in a JSON Schema. */
    public val schema: String,
    internal val type: String,
    internal val sentence: String,
) {
    UUID("uuid", "kotlin.uuid.Uuid", "must be a UUID"),
    MOMENT("date-time", "kotlin.time.Instant", "must be a date and time such as 2026-12-31T20:00:00Z"),
    DATE("date", "kotlinx.datetime.LocalDate", "must be a date such as 2026-12-31"),
}

/** A type as JSON writes it, with the rules of the property that holds it and of the value classes around it. */
public class Shape(
    outer: SerialDescriptor,
    annotations: List<Annotation> = emptyList(),
) {
    private val wrappers = generateSequence(outer) { if (isWrapper(it)) it.getElementDescriptor(0) else null }.toList()

    /** The type itself. */
    public val descriptor: SerialDescriptor = wrappers.last()

    public val rules: List<Annotation> =
        annotations + wrappers.filter(::isWrapper).flatMap { it.getElementAnnotations(0) }

    /** The regular expressions of its rules, compiled once: [misusedRules] refuses a route whose one is broken. */
    internal val patterns: List<Regex> by lazy { rules.filterIsInstance<Pattern>().map { Regex(it.regex) } }

    public val isNullable: Boolean = wrappers.any { it.isNullable }

    public val form: Form = formOf(descriptor.kind)

    public val format: Format? = Format.entries.find { nameOf(descriptor).startsWith(it.type) }

    /** The fields of an object, by their names in JSON. */
    public val fields: Map<String, Field> by lazy {
        val count = if (form == Form.FIELDS) descriptor.elementsCount else 0
        (0 until count).associate { descriptor.wireName(it) to Field(descriptor, it) }
    }

    /** The elements of a list, or the values of a map. */
    public val elements: Shape by lazy { Shape(descriptor.getElementDescriptor(descriptor.elementsCount - 1)) }

    /** The names that an `enum class` has in JSON. */
    public val choices: List<String> by lazy { (0 until descriptor.elementsCount).map(descriptor::getElementName) }
}

/** A field of an object. */
public class Field(
    owner: SerialDescriptor,
    index: Int,
) {
    public val shape: Shape = Shape(owner.getElementDescriptor(index), owner.getElementAnnotations(index))

    /** Whether its class gives it a default value. */
    public val isOptional: Boolean = owner.isElementOptional(index)
}

private val forms =
    mapOf(
        PrimitiveKind.STRING to Form.TEXT,
        PrimitiveKind.CHAR to Form.TEXT,
        PrimitiveKind.BOOLEAN to Form.BOOLEAN,
        PrimitiveKind.BYTE to Form.INTEGER,
        PrimitiveKind.SHORT to Form.INTEGER,
        PrimitiveKind.INT to Form.INTEGER,
        PrimitiveKind.LONG to Form.INTEGER,
        PrimitiveKind.FLOAT to Form.NUMBER,
        PrimitiveKind.DOUBLE to Form.NUMBER,
        SerialKind.ENUM to Form.CHOICE,
        StructureKind.LIST to Form.LIST,
        StructureKind.MAP to Form.MAP,
        StructureKind.CLASS to Form.FIELDS,
        StructureKind.OBJECT to Form.FIELDS,
    )

private fun formOf(kind: SerialKind): Form = if (kind is PolymorphicKind) Form.OTHER else forms[kind] ?: Form.OTHER

/** What tells a type that holds itself: a list of lists has one name for two types. */
internal fun nameOf(shape: Shape): String? = shape.descriptor.serialName.takeIf { shape.form == Form.FIELDS }

private fun nameOf(descriptor: SerialDescriptor): String = descriptor.serialName.removeSuffix("?")

private fun isWrapper(descriptor: SerialDescriptor): Boolean = descriptor.isInline || nameOf(descriptor) == SENT_NAME
