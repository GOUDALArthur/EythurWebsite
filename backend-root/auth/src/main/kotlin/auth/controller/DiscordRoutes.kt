package com.example.auth.controller

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DiscordUserResponse(
    val username: String,
    val avatar: String? = null,
    val discriminator: String? = null
)

fun Route.discordRoutes(botToken: String) {

    val client = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    route("/api/discord") {

        get("/user/{userId}") {
            val userId = call.parameters["userId"] ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID manquant"))

            if (botToken.isBlank()) {
                return@get call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    mapOf("error" to "Service Discord non configuré sur cet environnement")
                )
            }

            try {
                val response = client.get("https://discord.com/api/v10/users/$userId") {
                    header(HttpHeaders.Authorization, "Bot ${botToken.trim()}")
                }

                if (response.status != HttpStatusCode.OK) {
                    return@get call.respond(response.status, mapOf("error" to "Erreur API Discord"))
                }

                val body = response.body<DiscordUserResponse>()
                val avatarHash = body.avatar
                val discriminator = body.discriminator

                val finalAvatarUrl = if (avatarHash != null) {
                    "https://cdn.discordapp.com/avatars/$userId/$avatarHash.png"
                } else {
                    val index = if (discriminator != null && discriminator != "0") {
                        discriminator.toInt() % 5
                    } else {
                        val uId = userId.toLongOrNull() ?: 0L
                        ((uId shr 22) % 6).toInt()
                    }
                    "https://cdn.discordapp.com/embed/avatars/$index.png"
                }

                call.respond(HttpStatusCode.OK, mapOf(
                    "id" to userId,
                    "username" to body.username,
                    "avatar_url" to finalAvatarUrl
                ))

            } catch (e: Exception) {
                call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "Erreur interne: ${e.message}"))
            }
        }
    }
}