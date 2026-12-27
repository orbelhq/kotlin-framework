plugins {
    id("com.orbelhq.orbel.check")
    alias(libs.plugins.kover)
    `maven-publish`
}

group = "com.orbelhq"

orbelCheck {
    root = "com.orbelhq.orbel"
    // The rules hold the code that writes them.
    others =
        listOf("gradle-plugin", "gradle-plugin/check").flatMap { listOf("$it/src/main/kotlin", "$it/src/test/kotlin") }
}

kotlin {
    explicitApi()
    compilerOptions.optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
}

dependencies {
    api(libs.serialization.json)
    api(libs.coroutines)
    implementation(libs.netty.http)
    implementation(libs.hikari)
    implementation(libs.sqlite)
    // The project adds the driver. Its sockets have a type of their own.
    compileOnly(libs.mysql)

    testImplementation(libs.datetime)
    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(libs.postgres)
    testImplementation(libs.mysql)
    testRuntimeOnly(libs.slf4j.nop)
}

// `orbel about` shows the version that the build gives.
val released = tasks.register<WriteProperties>("released") {
    destinationFile = layout.buildDirectory.file("released/com/orbelhq/orbel/console/orbel.properties")
    property("version", version)
}

sourceSets.main {
    resources.srcDir(released.map { layout.buildDirectory.dir("released") })
}

// What the tests of `exposed/` share with these.
val fixtures = configurations.consumable("fixtures")

val fixturesJar = tasks.register<Jar>("fixturesJar") {
    archiveClassifier = "fixtures"
    from(sourceSets.test.map { it.output }) { include("com/orbelhq/orbel/testing/**", "META-INF/*.kotlin_module") }
}

artifacts.add(fixtures.name, fixturesJar)

kover {
    reports {
        verify {
            rule {
                minBound(100)
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.named("koverVerify"))
    // The plugin and the rules of `orbelCheck` are a build of their own.
    dependsOn(listOf(":test", ":orbel-check:test").map(gradle.includedBuild("gradle-plugin")::task))
}

publishing {
    publications {
        create<MavenPublication>("orbel") {
            from(components["java"])
        }
    }
}

apply(from = "gradle/publishing.gradle.kts")
