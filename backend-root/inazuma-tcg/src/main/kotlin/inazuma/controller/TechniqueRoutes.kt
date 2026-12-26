package com.example.inazuma.controller

import com.example.inazuma.service.TechniqueService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.techniqueRoutes(techniqueService: TechniqueService) {

    route("/api/inazuma/techniques") {

        // GET /api/inazuma/techniques
        get {
            val techniques = techniqueService.getAllTechniques()
            call.respond(HttpStatusCode.OK, techniques)
        }

    }

}