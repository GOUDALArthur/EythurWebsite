package com.example.inazuma.controller

import com.example.inazuma.service.BoosterService
import io.ktor.http.*
import io.ktor.server.application.*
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

            val userUuid = call.requireUserUuid() ?: return@post
            val result = boosterService.openBooster(userUuid, boosterId)

            if (result.success) {
                call.respond(HttpStatusCode.OK, result)
            } else {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to result.message))
            }
        }

    }
}