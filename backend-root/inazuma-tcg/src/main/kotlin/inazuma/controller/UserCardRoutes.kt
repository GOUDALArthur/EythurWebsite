package com.example.inazuma.controller

import com.example.inazuma.dto.UserCardFavoriteDTO
import com.example.inazuma.service.LineupService
import com.example.inazuma.service.FusionRequest
import com.example.inazuma.service.TechniqueLearningResult
import com.example.inazuma.service.UserCardService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route

fun Route.userCardRoutes(userCardService: UserCardService, lineups: LineupService) {

    route("/api/inazuma/users") {

        get("{userId}/cards/players/appearances") {
            val owner = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            call.respond(userCardService.appearances(owner))
        }

        post("{userId}/cards/players/fusion") {
            val owner = call.requireUserUuid(call.parameters["userId"]) ?: return@post
            val request = try {
                call.receive<FusionRequest>()
            } catch (_: BadRequestException) {
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Fusion invalide"))
            }
            if (!lineups.fuse(owner, request)) {
                return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "Sélection obsolète"))
            }
            call.respond(mapOf("target" to request.target))
        }

        // GET /api/inazuma/users/{userId}/players/cards/{playerCardId}
        get("{userId}/players/cards/{playerCardId}") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@get
            val playerCardId = call.parameters["playerCardId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID de carte joueur manquant ou invalide"))
            val cards = userCardService.findUserCardsByPlayerCardId(userUuid, playerCardId)
            call.respond(HttpStatusCode.OK, cards)
        }

        put("{userId}/cards/players/{userCardId}/favorite") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@put
            val userCardId = call.parameters["userCardId"]?.toLongOrNull()?.takeIf { it > 0 }
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID de carte utilisateur invalide"))
            val favorite = try {
                call.receive<UserCardFavoriteDTO>()
            } catch (_: BadRequestException) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Statut de favori invalide"))
            }
            if (!userCardService.setFavorite(userUuid, userCardId, favorite.isFavorite)) {
                return@put call.respond(HttpStatusCode.NotFound, mapOf("error" to "Exemplaire introuvable"))
            }
            call.respond(HttpStatusCode.OK, favorite)
        }

        post("{userId}/cards/players/{sourceId}/transfers/{targetId}") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@post
            val sourceId = call.parameters["sourceId"]?.toLongOrNull()
            val targetId = call.parameters["targetId"]?.toLongOrNull()
            if (sourceId == null || targetId == null || sourceId <= 0 || targetId <= 0) {
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Exemplaire invalide"))
            }
            val cards = userCardService.transferTechniques(userUuid, sourceId, targetId)
                ?: return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "Transfert impossible"))
            call.respond(cards)
        }

        // PUT /api/inazuma/users/{userId}/cards/players/{userCardId}/technique-learnings/{techniqueCardId}
        put("{userId}/cards/players/{userCardId}/technique-learnings/{techniqueCardId}") {
            val userUuid = call.requireUserUuid(call.parameters["userId"]) ?: return@put
            val userCardId = call.parameters["userCardId"]?.toLongOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID de carte utilisateur manquant ou invalide"))
            val techniqueCardId = call.parameters["techniqueCardId"]?.toLongOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "ID de carte technique manquant ou invalide"))

            val operation = call.request.queryParameters["operationId"]?.let { raw ->
                runCatching { java.util.UUID.fromString(raw) }.getOrNull()?.takeIf { it.toString() == raw }
            } ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Identifiant requis"))
            when (val result = userCardService.learnTechnique(userUuid, userCardId, techniqueCardId, operation)) {
                TechniqueLearningResult.OperationConflict -> call.respond(HttpStatusCode.Conflict,
                    mapOf("error" to "Opération incompatible"))
                is TechniqueLearningResult.Success -> call.respond(HttpStatusCode.OK, result.learning)
                TechniqueLearningResult.Rejected -> call.respond(
                    HttpStatusCode.Conflict, mapOf("error" to "Ce manuscrit ne peut pas être utilisé pour cet exemplaire.")
                )
                TechniqueLearningResult.InsufficientTokens -> call.respond(
                    HttpStatusCode.Conflict, mapOf("error" to "Jetons d’entraînement insuffisants.")
                )
            }
        }

    }

}
