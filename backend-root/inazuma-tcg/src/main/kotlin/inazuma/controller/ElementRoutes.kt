package com.example.inazuma.controller

import com.example.inazuma.service.ElementService
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.elementRoutes(elementService: ElementService) {

    route("/api/inazuma/elements") {

        // GET /api/inazuma/elements
        get {
            val elements = elementService.getAllElements()
            call.respond(elements)
        }
    }

}