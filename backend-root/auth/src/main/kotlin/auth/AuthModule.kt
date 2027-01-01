package com.example.auth

import com.example.auth.controller.discordRoutes
import com.example.auth.controller.userRoutes
import com.example.auth.database.AuthDatabaseFactory
import com.example.auth.service.UserService
import io.ktor.server.application.*
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.ratelimit.*
import io.ktor.server.routing.*
import java.net.URI
import kotlin.time.Duration.Companion.minutes

fun Application.authModule() {
    val localOnlyRaw = environment.config.propertyOrNull("database.localOnly")?.getString()?.trim()?.lowercase()
    val localOnly = when (localOnlyRaw) {
        null, "", "false" -> false
        "true" -> true
        else -> throw IllegalArgumentException("database.localOnly doit valoir true ou false.")
    }

    val dbUrl = environment.config.propertyOrNull("database.auth.url")?.getString()?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: throw IllegalStateException("Configuration incomplète : database.auth.url (DB_AUTH_URL / LOCAL_DB_AUTH_URL) est obligatoire.")
    val dbUser = environment.config.propertyOrNull("database.auth.user")?.getString()?.trim()
        ?.takeIf { it.isNotEmpty() && it != "postgres." && !it.endsWith('.') }
        ?: throw IllegalStateException("Configuration incomplète : database.auth.user (DB_AUTH_USER / DB_AUTH_ID) est obligatoire.")
    val dbPassword = environment.config.propertyOrNull("database.auth.password")?.getString()
        ?: throw IllegalStateException("Configuration incomplète : database.auth.password (DB_AUTH_PWD) est obligatoire.")

    validateAuthJdbcUrl(dbUrl, localOnly)

    val authPool = AuthDatabaseFactory.init(url = dbUrl, user = dbUser, pass = dbPassword)
    environment.monitor.subscribe(ApplicationStopped) { authPool.close() }

    val discordToken = environment.config.propertyOrNull("discord.botToken")?.getString().orEmpty()

    install(RateLimit) {
        register(RateLimitName("public-discord-api")) {
            rateLimiter(limit = 60, refillPeriod = 1.minutes)
            requestKey { call -> call.request.local.remoteHost }
        }
    }

    val userService = UserService()

    routing {
        rateLimit(RateLimitName("public-discord-api")) {
            discordRoutes(botToken = discordToken)
        }
        authenticate("auth-jwt") {
            userRoutes(userService = userService)
        }
    }
}

private fun validateAuthJdbcUrl(url: String, localOnly: Boolean) {
    if (!url.startsWith("jdbc:postgresql://")) {
        throw IllegalArgumentException("database.auth.url doit commencer par jdbc:postgresql://")
    }
    val uri = try {
        URI(url.removePrefix("jdbc:"))
    } catch (_: Exception) {
        throw IllegalArgumentException("database.auth.url contient une URL JDBC PostgreSQL invalide.")
    }
    val host = uri.host?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IllegalArgumentException("database.auth.url ne contient pas d'hôte valide.")
    if (localOnly) {
        val normalized = host.lowercase().removePrefix("[").removeSuffix("]")
        require(normalized == "127.0.0.1" || normalized == "localhost" || normalized == "::1") {
            "Mode local isolé actif (database.localOnly=true) : database.auth.url doit cibler une adresse locale (127.0.0.1, localhost ou ::1)."
        }
    }
}