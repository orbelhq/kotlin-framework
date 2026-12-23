package com.orbelhq.orbel.data

import com.orbelhq.orbel.codec.sha256
import java.nio.ByteBuffer

private val firstNames = "Ada Alan Amina Grace Hassan Ines Kofi Linus Mei Noor Omar Sofia".split(' ')

private val lastNames = "Diallo Hopper Kim Lovelace Martin Mensah Nguyen Silva Tanaka Turing".split(' ')

private val words =
    "alpha blue cloud delta east field green harbor island light north ocean paper river stone tower valley wind".split(' ')

/**
 * Plausible values for the seeds. They are the same in the same order each time, so that a seeded database is the same
 * on every machine.
 */
public class Fake {
    private var count = 0L

    /** A first and a last name: `Grace Hopper`. */
    public fun name(): String = "${pick(firstNames)} ${pick(lastNames)}"

    /** A word: `river`. */
    public fun word(): String = pick(words)

    /** A sentence of some words: `Blue river stone.` */
    public fun sentence(length: Int): String = List(length) { word() }.joinToString(" ", postfix = ".").replaceFirstChar(Char::uppercase)

    /** An integer of a range: `fake.number(1..100)`. */
    public fun number(range: IntRange): Int = range.first + below(range.last - range.first + 1)

    public fun boolean(): Boolean = below(2) == 1

    /** One of the values: `fake.pick(Status.entries)`. */
    public fun <T> pick(values: List<T>): T = values[below(values.size)]

    /** From the SHA-256 of a count: the same sequence each time. */
    private fun below(limit: Int): Int {
        count++
        val sum = ByteBuffer.wrap(sha256(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(count).array()))
        return Math.floorMod(sum.long, limit)
    }
}
