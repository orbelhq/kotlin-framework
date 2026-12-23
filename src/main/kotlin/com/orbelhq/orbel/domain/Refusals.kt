package com.orbelhq.orbel.domain

/**
 * A business rule that says no, without naming HTTP: `throw Refusal("The user is already deactivated.")`. The API
 * answers `409`, with this message.
 *
 * A domain in layers imports nothing of Orbel: it has its own errors, which `app.problems` gives a status.
 */
public open class Refusal(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** Why a table refused. The API answers it by itself; a domain in layers never sees it past its adapter. */
public sealed class StoreError(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** No row of the table has the id: `404`. */
public class MissingRow(
    table: String,
    id: Any,
) : StoreError("Nothing in $table has the id $id.")

/** Another row holds the value of a unique field: `422`, with the field. */
public class TakenValue(
    /** The name of the field in JSON. */
    public val field: String,
) : StoreError("The $field field is already taken.")

/** A constraint of the database refused a write, such as a foreign key: `409`. */
public class WriteConflict(
    cause: Throwable,
) : StoreError("The request conflicts with what is stored, such as a value that must be unique.", cause)
