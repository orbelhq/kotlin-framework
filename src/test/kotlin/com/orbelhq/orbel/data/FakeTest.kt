package com.orbelhq.orbel.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeTest {
    private fun valuesOf(fake: Fake): List<Any> {
        val texts = listOf(fake.name(), fake.word(), fake.sentence(3))
        return texts + fake.number(1..9) + fake.boolean() + fake.pick(listOf("a"))
    }

    @Test
    fun `gives the same values each time`() {
        val fake = Fake()
        val values = valuesOf(fake)
        assertEquals(values, valuesOf(Fake()))
        assertTrue(Regex("[A-Z][a-z]+ [A-Z][a-z]+").matches("${values[0]}"), "$values")
        assertTrue(Regex("[A-Z][a-z]+( [a-z]+){2}\\.").matches("${values[2]}"), "$values")
        assertEquals(setOf(1, 2, 3), List(50) { fake.number(1..3) }.toSet())
        assertEquals(setOf(true, false), List(50) { fake.boolean() }.toSet())
    }
}
