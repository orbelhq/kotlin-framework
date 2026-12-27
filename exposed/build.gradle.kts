plugins {
    id("com.orbelhq.orbel.check")
    alias(libs.plugins.kover)
    `maven-publish`
}

group = "com.orbelhq"

orbelCheck {
    root = "com.orbelhq.orbel"
}

kotlin {
    explicitApi()
}

dependencies {
    api(project(":"))
    api(libs.exposed.core)
    api(libs.exposed.jdbc)

    testImplementation(project(":", configuration = "fixtures"))
    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(libs.postgres)
    testRuntimeOnly(libs.mysql)
    testRuntimeOnly(libs.slf4j.nop)
}

// Far from UTC, where a moment that takes the hour of the machine shows.
tasks.test {
    systemProperty("user.timezone", "Asia/Tokyo")
    // Both empty the databases of `TEST_DATABASES`.
    mustRunAfter(":test")
}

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
}

publishing {
    publications {
        create<MavenPublication>("exposed") {
            from(components["java"])
        }
    }
}

apply(from = "../gradle/publishing.gradle.kts")
