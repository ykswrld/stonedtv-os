pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "StonedRemote"
include(":app", ":atv")

include(":design")
project(":design").projectDir = file("../design")
