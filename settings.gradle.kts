pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}

rootProject.name = "veha"

dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}

include(":core", ":sim", ":android")
