package com.example.inazuma.controller

import com.example.inazuma.service.TechniqueCardService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.techniqueCardRoutes(techniqueCardService: TechniqueCardService) {

    route("/api/inazuma/techniques/cards") {

        // GET /api/inazuma/techniques/cards?onlyAvailable=true
        get {
            val onlyAvailable = call.request.queryParameters["onlyAvailable"]?.toBooleanStrictOrNull()
            val techniques = when (onlyAvailable) {
                true -> techniqueCardService.getAvailableCards()
                false -> techniqueCardService.getUnavailableCards()
                null -> techniqueCardService.getAllCards()
            }
            call.respond(HttpStatusCode.OK, techniques)
        }

        // GET /api/inazuma/techniques/cards/users/{userId}
        get("/users/{userId}") {
            val userId = call.parameters["userId"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, "ID utilisateur manquant")
            val inventory = techniqueCardService.getCardsForUser(userId)
            call.respond(HttpStatusCode.OK, inventory)
        }

    }
}



