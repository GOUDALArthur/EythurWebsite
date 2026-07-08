package com.example.inazuma.controller

import com.example.inazuma.dto.PlayerCardDTO
import com.example.inazuma.service.PlayerCardService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.playerCardRoutes(playerCardService: PlayerCardService) {

    route("/api/inazuma/players/cards") {

        // GET /api/inazuma/players/cards?onlyAvailable=true
        get {
            val onlyAvailable = call.request.queryParameters["onlyAvailable"]?.toBooleanStrictOrNull()
            val cards = when (onlyAvailable) {
                true -> playerCardService.getAvailableCards()
                false -> playerCardService.getUnavailableCards()
                null -> playerCardService.getAllCards()
            }
            call.respond(HttpStatusCode.OK, cards)
        }

        // GET /api/inazuma/players/cards/users/{userId}
        get("/users/{userId}") {
            val userId = call.parameters["userId"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, "ID utilisateur manquant")
            val inventory = playerCardService.getCardsForUser(userId)
            call.respond(HttpStatusCode.OK, inventory)
        }
    }
}