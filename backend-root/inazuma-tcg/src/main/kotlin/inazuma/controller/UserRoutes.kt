package com.example.inazuma.controller

import com.example.inazuma.service.UserService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

fun Route.inazumaUserRoutes(userService: UserService) {

    route("/api/inazuma/users") {

        // POST /api/inazuma/users/me/initialize
        post("/me/initialize") {
            call.response.header(HttpHeaders.CacheControl, "private, no-store")
            val userUuid = call.requireUserUuid() ?: return@post

            if (call.request.queryParameters.names().isNotEmpty()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("code" to "invalid_request", "error" to "Aucun paramètre n'est accepté pour l'initialisation")
                )
                return@post
            }

            val rawBody = call.receiveText().trim()
            if (rawBody.isNotEmpty()) {
                val parsed = try {
                    Json.parseToJsonElement(rawBody) as? JsonObject
                } catch (_: Exception) {
                    null
                }
                if (parsed == null || parsed.isNotEmpty()) {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("code" to "invalid_request", "error" to "Aucun champ n'est accepté pour l'initialisation")
                    )
                    return@post
                }
            }

            val initialized = withContext(Dispatchers.IO) { userService.initializeProfile(userUuid) }
            call.respond(HttpStatusCode.OK, initialized)
        }

        // GET /api/inazuma/users/{userId}/data
        get("/{userId}/data") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            val userData = userService.findDataById(userUuid)

            if (userData != null) {
                call.respond(HttpStatusCode.OK, userData)
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Données introuvables pour cet utilisateur"))
            }
        }

    }
}
