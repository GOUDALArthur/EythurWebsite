package com.example.inazuma.controller

import com.example.inazuma.service.PositionService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.positionRoutes(positionService: PositionService) {

    route("/api/inazuma/positions") {

        // GET /api/inazuma/positions
        get {
            val positions = positionService.getAllPositions()
            call.respond(HttpStatusCode.OK, positions)
        }

    }

}