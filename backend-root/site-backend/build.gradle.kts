plugins {
    kotlin("jvm")
    id("io.ktor.plugin")
    application
}

application {
    mainClass.set("io.ktor.server.netty.EngineMain")
}

dependencies {
    implementation("io.ktor:ktor-server-netty:2.3.13")
    implementation("io.ktor:ktor-serialization-kotlinx-json:2.3.13")
    implementation("ch.qos.logback:logback-classic:1.4.14")

    // Serialization
    implementation("io.ktor:ktor-server-content-negotiation:2.3.13")
    implementation("io.ktor:ktor-serialization-kotlinx-json:2.3.13")

    // Auth & JWT
    implementation("io.ktor:ktor-server-auth:2.3.13")
    implementation("io.ktor:ktor-server-auth-jwt:2.3.13")
    implementation("com.auth0:java-jwt:4.4.0")

    // Plugins HTTP
    implementation("io.ktor:ktor-server-cors:2.3.13")
    implementation("io.ktor:ktor-server-status-pages:2.3.13")

    // Références vers les autres modules du projet
    implementation(project(":auth"))
    implementation(project(":inazuma-tcg"))

    testImplementation(kotlin("test"))
    testImplementation("org.postgresql:postgresql:42.7.2")
}