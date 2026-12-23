package com.orbelhq.orbel.gradle

import java.util.Properties

/** The versions of what the plugin adds to a project: those that the core was built and tested with. */
internal class Versions {
    private val written =
        Properties().apply {
            Versions::class.java.getResourceAsStream("versions.properties").use(::load)
        }

    val orbel: String = of("orbel")
    val detekt: String = of("detekt")
    val ktlint: String = of("ktlint")
    val slf4j: String = of("slf4j")
    val junit: String = of("junit")
    val kotlin: String = of("kotlin")

    private fun of(name: String): String = written.getProperty(name)
}
