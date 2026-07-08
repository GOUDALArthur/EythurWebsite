package com.example.auth.controller

import com.example.auth.service.UserService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.userRoutes(userService: UserService) {

    route("/api/users") {

        get("/me") {
            val principal = call.principal<JWTPrincipal>()
            val supabaseId = principal?.payload?.subject ?: return@get call.respond(
                HttpStatusCode.Unauthorized,
                mapOf("error" to "Token invalide ou sans ID")
            )

            val user = userService.getUserById(supabaseId)
                ?: return@get call.respond(
                    HttpStatusCode.NotFound,
                    mapOf("error" to "Profil utilisateur introuvable en base")
                )

            call.respond(HttpStatusCode.OK, user)
        }

        put("/me/username") {
            val principal = call.principal<JWTPrincipal>()
            val supabaseId = principal?.payload?.subject ?: return@put call.respond(
                HttpStatusCode.Unauthorized
            )

            val request = call.receive<Map<String, String>>()
            val newUsername = request["username"]

            if (newUsername.isNullOrBlank())
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Le pseudo ne peut pas être vide"))

            val updatedUser = userService.updateUsername(supabaseId, newUsername)

            if (updatedUser != null)
                call.respond(
                    HttpStatusCode.OK,
                    mapOf("message" to "Profil mis à jour !")
                )
            else
                call.respond(
                    HttpStatusCode.NotFound,
                    mapOf("error" to "Utilisateur introuvable")
                )
        }
    }
}