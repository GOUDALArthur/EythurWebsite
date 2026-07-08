package com.example.inazuma.controller

import com.example.inazuma.service.BoosterService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.boosterRoutes(boosterService: BoosterService) {

    route("/api/inazuma/boosters") {

        get {
            val boosters = boosterService.getAllBoostersForShop()
            call.respond(HttpStatusCode.OK, boosters)
        }

        post("/{id}/open") {
            val boosterId = call.parameters["id"]?.toLongOrNull()

            if (boosterId == null) {
                call.respond(HttpStatusCode.BadRequest, mapOf<String, String>("error" to "Invalid booster ID"))
                return@post
            }

            val principal = call.principal<JWTPrincipal>()
            val userId = principal?.payload?.subject

            if (userId == null) {
                call.respond(HttpStatusCode.Unauthorized, mapOf<String, String>("error" to "Token invalide ou sans ID"))
                return@post
            }

            val result = boosterService.openBooster(userId, boosterId)

            if (result.success) {
                call.respond(HttpStatusCode.OK, result)
            } else {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to result.message))
            }
        }

    }
}