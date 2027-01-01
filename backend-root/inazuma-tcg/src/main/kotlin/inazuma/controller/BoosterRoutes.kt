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

            val expected = call.request.queryParameters.getAll("expectedUserId")?.singleOrNull()
                ?: return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Compte attendu requis"))
            val userUuid = call.requireUserUuid(expected) ?: return@post
            val operation = call.request.queryParameters["operationId"]?.let { raw ->
                runCatching { java.util.UUID.fromString(raw) }.getOrNull()?.takeIf { it.toString() == raw }
            } ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Identifiant requis"))
            val result = boosterService.openBooster(userUuid, boosterId, operation)

            if (result.success) {
                call.respond(HttpStatusCode.OK, result)
            } else {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to result.message))
            }
        }

    }
}