package com.example.inazuma.controller

import com.example.inazuma.service.PlayerCardService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.playerCardRoutes(playerCardService: PlayerCardService) {

    route("/api/inazuma/players") {

        // GET /api/inazuma/players/cards?onlyAvailable=true
        get("/cards") {
            val onlyAvailable = call.request.queryParameters["onlyAvailable"]?.toBooleanStrictOrNull()
            val cards = when (onlyAvailable) {
                true -> playerCardService.getAvailableCards()
                false -> playerCardService.getUnavailableCards()
                null -> playerCardService.getAllCards()
            }
            call.respond(HttpStatusCode.OK, cards)
        }

        // GET /api/inazuma/players/{playerId}/cards
        get("/{playerId}/cards") {
            val playerId = call.parameters["playerId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, "ID du joueur manquant ou invalide")
            val cards = playerCardService.getCardsForPlayer(playerId)
            call.respond(HttpStatusCode.OK, cards)
        }

        get("/cards/users/{userId}/recent") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            call.respond(HttpStatusCode.OK, playerCardService.getRecentCardsForUser(userUuid))
        }

        // GET /api/inazuma/players/cards/users/{userId}
        get("/cards/users/{userId}") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            val inventory = playerCardService.getCardsIdsForUser(userUuid)
            call.respond(HttpStatusCode.OK, inventory)
        }

        // GET /api/inazuma/players/{playerId}/cards/users/{userId}
        get("/{playerId}/cards/users/{userId}") {
            val playerId = call.parameters["playerId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, "ID du joueur manquant ou invalide")
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            val inventory = playerCardService.getCardsIdsForUser(userUuid)
            val playerCards = playerCardService.getCardsIdsForPlayer(playerId)
            val res = inventory.filter { it in playerCards }
            call.respond(HttpStatusCode.OK, res)
        }
    }
}
