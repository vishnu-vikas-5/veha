pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}

rootProject.name = "veha"

dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}

include(":core", ":jvm", ":lan", ":sim", ":android", ":desktop")
