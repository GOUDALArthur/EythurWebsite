plugins {
    kotlin("jvm") version "1.9.23" apply false
    kotlin("plugin.serialization") version "1.9.23" apply false
    id("io.ktor.plugin") version "2.3.13" apply false
}

// Configuration commune à tous les sous-modules
subprojects {
    repositories {
        mavenCentral()
    }
}