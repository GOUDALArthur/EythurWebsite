package com.example.inazuma.controller

import com.example.inazuma.service.PlayerService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.playerRoutes(playerService: PlayerService) {

    route("/api/inazuma/players") {

        // GET /api/inazuma/players
        get {
            val players = playerService.getAllPlayers()
            call.respond(HttpStatusCode.OK, players)
        }

    }

}