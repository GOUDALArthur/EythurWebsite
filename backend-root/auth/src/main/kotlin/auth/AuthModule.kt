package com.example.auth

import com.example.auth.controller.discordRoutes
import com.example.auth.controller.userRoutes
import com.example.auth.database.AuthDatabaseFactory
import com.example.auth.service.UserService
import io.ktor.server.application.*
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.ratelimit.*
import io.ktor.server.routing.*
import kotlin.time.Duration.Companion.minutes

fun Application.authModule() {
    val dbUrl = environment.config.property("database.auth.url").getString()
    val dbUser = environment.config.property("database.auth.user").getString()
    val dbPassword = environment.config.property("database.auth.password").getString()
    AuthDatabaseFactory.init(url = dbUrl, user = dbUser, pass = dbPassword)

    val discordToken = environment.config.property("discord.botToken").getString()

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