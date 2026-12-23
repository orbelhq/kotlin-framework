package com.orbelhq.orbel.validation

import kotlinx.serialization.SerialInfo

/** The text is an email address, whose domain has a dot. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class Email

/** The text is an `http` or `https` URL. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class Url

/** The least characters of a text, elements of a list, or value of a number. `@Min(1)` requires a text. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class Min(
    val value: Long,
)

/** The most characters of a text, elements of a list, or value of a number. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class Max(
    val value: Long,
)

/** The whole text follows a regular expression: `@Pattern("[A-Z]{3}")`. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class Pattern(
    val regex: String,
)

/** The text is one of these: `@OneOf("id", "-id") val sort: String = "id"`. An `enum class` says it by its type. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class OneOf(
    vararg val values: String,
)

/** The number is a multiple of this one. */
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class MultipleOf(
    val value: Long,
)
