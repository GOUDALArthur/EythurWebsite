package com.example.inazuma.controller

import com.example.inazuma.service.TechniqueStuffService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.techniqueStuffRoutes(techniqueStuffService: TechniqueStuffService) {

    route("/api/inazuma/techniques") {

        // GET /api/inazuma/techniques/types
        get("/types") {
            val types = techniqueStuffService.getAllTypes()
            call.respond(HttpStatusCode.OK, types)
        }

        // GET /api/inazuma/techniques/masteries
        get("/masteries") {
            val masteries = techniqueStuffService.getAllMasteries()
            call.respond(HttpStatusCode.OK, masteries)
        }

    }
}