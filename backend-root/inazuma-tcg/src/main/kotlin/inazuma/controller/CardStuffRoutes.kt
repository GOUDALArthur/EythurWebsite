package com.example.inazuma.controller

import com.example.inazuma.service.CardStuffService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.cardStuffRoutes(cardStuffService: CardStuffService) {

    route("/api/inazuma/cards") {

        // GET /api/inazuma/cards/rarities
        get("/rarities") {
            val cardRarities = cardStuffService.getAllCardRarities()
            call.respond(HttpStatusCode.OK, cardRarities)
        }

    }

}
