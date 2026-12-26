package com.example.inazuma.controller

import com.example.inazuma.service.TechniqueCardService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.techniqueCardRoutes(techniqueCardService: TechniqueCardService) {

    route("/api/inazuma/techniques") {

        // GET /api/inazuma/techniques/cards?onlyAvailable={}&userId={}
        get ("/cards") {
            val onlyAvailable = call.request.queryParameters["onlyAvailable"]?.toBoolean()
            val userId = call.request.queryParameters["userId"]
            val userUuid = if (userId != null) call.requireUserUuid(userId) ?: return@get else null
            val techniques = techniqueCardService.getCards(onlyAvailable, userUuid)
            call.respond(HttpStatusCode.OK, techniques)
        }

        // GET /api/inazuma/techniques/{techniqueId}/cards?onlyAvailable={}&userId={}
        get ("/{techniqueId}/cards") {
            val onlyAvailable = call.request.queryParameters["onlyAvailable"]?.toBoolean()
            val userId = call.request.queryParameters["userId"]
            val userUuid = if (userId != null) call.requireUserUuid(userId) ?: return@get else null
            val techniqueId = call.parameters["techniqueId"]?.toLongOrNull()
            if (techniqueId == null) {
                call.respond(HttpStatusCode.BadRequest, "Invalid techniqueId")
                return@get
            }
            val cards = techniqueCardService.getCardsForTechnique(techniqueId, onlyAvailable, userUuid)
            call.respond(HttpStatusCode.OK, cards)
        }

    }
}



