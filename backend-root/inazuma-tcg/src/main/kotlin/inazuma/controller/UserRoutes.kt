package com.example.inazuma.controller

import com.example.inazuma.service.UserService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.inazumaUserRoutes(userService: UserService) {

    route("/api/inazuma/users") {

        // GET /api/inazuma/users/data
        get("/data") {
            val allData = userService.findAllData()
            call.respond(HttpStatusCode.OK, allData)
        }

        // GET /api/inazuma/users/{userId}/data
        get("/{userId}/data") {
            val userId = call.parameters["userId"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID utilisateur manquant"))

            val userData = userService.findDataById(userId)

            if (userData != null) {
                call.respond(HttpStatusCode.OK, userData)
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Données introuvables pour cet utilisateur"))
            }
        }

    }
}