package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.foundation.OrbelApp
import org.jetbrains.exposed.v1.core.Table

internal object Marks : Table("marks") {
    val id = long("id").autoIncrement()
    val name = varchar("name", 40)
    val hits = integer("hits").default(0)
    val madeAt = moment("made_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

internal suspend fun OrbelApp.withMarks(): Exposed {
    val dialect = database.dialect
    val columns = "name VARCHAR(40) NOT NULL UNIQUE, hits INTEGER NOT NULL DEFAULT 0"
    database.execute("CREATE TABLE marks (id ${dialect.idType()}, $columns, made_at ${dialect.timeType()})")
    return Exposed(this)
}
