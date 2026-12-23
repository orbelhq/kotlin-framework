pluginManagement {
    includeBuild("gradle-plugin")
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "orbel"

// The checks of `orbelCheck` come from this build too, instead of a published version.
includeBuild("gradle-plugin")
