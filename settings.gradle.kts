pluginManagement {
    includeBuild("gradle-plugin")
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "orbel"

include("exposed")
project(":exposed").name = "orbel-exposed"

// The checks of `orbelCheck` come from this build too, instead of a published version.
includeBuild("gradle-plugin")
