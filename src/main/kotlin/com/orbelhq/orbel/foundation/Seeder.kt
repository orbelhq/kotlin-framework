package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.data.Fake

/** Fills the tables of a domain, for development: `suspend fun seedUsers(seeder: Seeder)`. */
public typealias Seed = suspend (Seeder) -> Unit

/** What a seed fills the tables with. */
public class Seeder internal constructor(
    public val app: OrbelApp,
) {
    private val fake = Fake()
    private val added = linkedMapOf<String, Int>()

    /** How many rows were added, by name. */
    internal val counts: Map<String, Int> = added

    /** Adds rows, numbered from 1: `seeder.add("users", 20) { fake, number -> users.create(...) }`. */
    public suspend fun add(
        name: String,
        count: Int,
        create: suspend (Fake, Int) -> Unit,
    ) {
        for (number in 1..count) create(fake, number)
        added.merge(name, count, Int::plus)
    }
}
