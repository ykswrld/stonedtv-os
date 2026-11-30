pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "CubeLauncher"
include(":app")

include(":design")
project(":design").projectDir = file("../design")
