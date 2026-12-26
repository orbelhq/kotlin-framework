package com.orbelhq.orbel.check

/** What opens a table: Orbel, JDBC, the drivers and the libraries over them. */
internal val storage =
    listOf(
        "com.orbelhq.orbel.database",
        "com.orbelhq.orbel.data.Table",
        "com.orbelhq.orbel.data.Selection",
        "java.sql",
        "javax.sql",
        "javax.persistence",
    ) +
        listOf("jakarta.persistence", "org.postgresql", "com.mysql", "org.mariadb", "org.sqlite", "com.zaxxer.hikari", "io.r2dbc") +
        listOf("org.jetbrains.exposed", "org.jooq", "org.hibernate", "org.ktorm", "org.jdbi", "app.cash.sqldelight")

/** An application gives any table to who holds it. */
internal const val APPLICATION: String = "com.orbelhq.orbel.foundation"

/** The class of Orbel that takes the database of an application, and keeps it for itself. */
internal const val SESSIONS: String = "com.orbelhq.orbel.session.DatabaseSessions"

private val http = listOf("com.orbelhq.orbel.http", "com.orbelhq.orbel.routing", "io.ktor.server")

/** A response says which version of the row it shows. */
private const val VERSIONED = "com.orbelhq.orbel.http.Versioned"

internal fun Source.knowsHttp(): Boolean = references.any { isIn(it.name, http) }

/** The storage and the HTTP that a file outside the layers uses against its role. */
internal fun concernsOf(
    source: Source,
    domains: Domains,
): List<Finding> {
    val isStart = source.place.first() == "bootstrap"
    val role = if (isStart) Role.MODULE else domains.role(source)
    val used = source.references.mapNotNull { use -> concern(role, use.name)?.let { source.refusal(use, it) } }
    val opened = if (role.reach == Reach.HANDS_OVER) openedBy(source, domains).map { source.finding(it, OPENED) } else emptyList()
    val shown = if (isStart) emptyList() else shownBy(source, domains)
    return used + (opened + shown).distinctBy { it.line }
}

/** Why a name is refused in a file. */
internal fun Source.refusal(
    use: Reference,
    reason: String,
): Finding = finding(use.element, "${use.name} is refused here: $reason")

private fun concern(
    role: Role,
    name: String,
): String? =
    when {
        isIn(name, storageRefusedTo(role.reach)) -> STORED
        !role.knowsHttp && isIn(name, http) && !isVersion(role, name) -> ASKED
        else -> null
    }

private fun storageRefusedTo(reach: Reach): List<String> =
    when (reach) {
        Reach.OPENS -> emptyList()
        Reach.HANDS_OVER -> storage
        Reach.NOTHING -> storage + APPLICATION
    }

private fun isVersion(
    role: Role,
    name: String,
) = role == Role.RESPONSE && name == VERSIONED

private const val STORED = "only the service, or the infrastructure of a domain in layers, knows the storage."

private const val ASKED = "only the routes, the controller and the module know HTTP."

private const val OPENED = "the tables are opened here: give the application to a service, or to an adapter, that opens them."
