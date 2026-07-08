pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "backend-root"

include(":site-backend")
include(":auth")
include(":inazuma-tcg")